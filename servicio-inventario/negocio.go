package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"log"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

// App agrupa las dependencias compartidas por gRPC, HTTP, consumidores y outbox.
type App struct {
	cfg Config
	db  *pgxpool.Pool
}

type pedidoCreadoDatos struct {
	PedidoID   string `json:"pedidoId"`
	ClienteID  string `json:"clienteId"`
	ProductoID int64  `json:"productoId"`
	Cantidad   int    `json:"cantidad"`
	Total      string `json:"total"`
	MedioPago  string `json:"medioPago"`
}

type pagoRechazadoDatos struct {
	PedidoID string `json:"pedidoId"`
	Motivo   string `json:"motivo"`
}

// conIdempotencia ejecuta el efecto de negocio en UNA transaccion junto con el registro del eventId.
// Si el eventId ya fue procesado, NO se repite ningun efecto (entrega duplicada). Si el efecto falla, se revierte
// todo (incluido el registro del eventId) y el mensaje se reintenta.
func (a *App) conIdempotencia(ctx context.Context, s Sobre, cuerpo []byte, efecto func(tx pgx.Tx) error) error {
	tx, err := a.db.Begin(ctx)
	if err != nil {
		return fmt.Errorf("begin: %w", err)
	}
	defer tx.Rollback(ctx) //nolint:errcheck

	tag, err := tx.Exec(ctx, `INSERT INTO mensajes_procesados (event_id, tipo, correlation_id, payload)
		VALUES ($1::text::uuid, $2, $3::text::uuid, $4::text::jsonb) ON CONFLICT (event_id) DO NOTHING`,
		s.EventID, s.Tipo, s.CorrelationID, string(cuerpo))
	if err != nil {
		return fmt.Errorf("registrar mensaje procesado: %w", err)
	}
	if tag.RowsAffected() == 0 {
		log.Printf("[IDEMPOTENCIA] duplicado ignorado eventId=%s tipo=%s correlationId=%s", s.EventID, s.Tipo, s.CorrelationID)
		return nil
	}
	if err := efecto(tx); err != nil {
		return err
	}
	if err := tx.Commit(ctx); err != nil {
		return fmt.Errorf("commit: %w", err)
	}
	return nil
}

// encolar guarda el evento de salida en el outbox (misma transaccion que el efecto de negocio).
func encolar(ctx context.Context, tx pgx.Tx, tipo, routingKey, correlationID string, datos any) error {
	s, err := nuevoSobre(tipo, correlationID, datos)
	if err != nil {
		return err
	}
	cuerpo, err := json.Marshal(s)
	if err != nil {
		return err
	}
	_, err = tx.Exec(ctx, `INSERT INTO outbox (id, tipo, routing_key, correlation_id, payload)
		VALUES ($1::text::uuid, $2, $3, $4::text::uuid, $5::text::jsonb)`,
		s.EventID, tipo, routingKey, correlationID, string(cuerpo))
	if err != nil {
		return fmt.Errorf("guardar en outbox: %w", err)
	}
	log.Printf("[OUTBOX] %s guardado eventId=%s correlationId=%s", tipo, s.EventID, correlationID)
	return nil
}

// manejarPedidoCreado: PASO 2 de la Saga. Reserva el stock y publica InventarioReservado o InventarioInsuficiente.
func (a *App) manejarPedidoCreado(ctx context.Context, cuerpo []byte) error {
	s, err := decodificar(cuerpo, "PedidoCreado")
	if err != nil {
		return err
	}
	var d pedidoCreadoDatos
	if err := json.Unmarshal(s.Datos, &d); err != nil {
		return permanente("datos invalidos: %v", err)
	}
	if _, err := uuid.Parse(d.PedidoID); err != nil || d.ProductoID <= 0 || d.Cantidad <= 0 {
		return permanente("datos invalidos: pedidoId, productoId y cantidad son obligatorios")
	}

	return a.conIdempotencia(ctx, s, cuerpo, func(tx pgx.Tx) error {
		// Segunda barrera: un mismo pedido nunca reserva dos veces (aunque llegue con otro eventId)
		var yaReservado bool
		if err := tx.QueryRow(ctx, `SELECT EXISTS (SELECT 1 FROM reservas WHERE pedido_id = $1::text::uuid)`,
			d.PedidoID).Scan(&yaReservado); err != nil {
			return fmt.Errorf("consultar reserva: %w", err)
		}
		if yaReservado {
			log.Printf("[RESERVA] pedidoId=%s ya tenia una reserva; no se repite el efecto", d.PedidoID)
			return nil
		}

		// Descuento atomico: solo si hay stock suficiente
		tag, err := tx.Exec(ctx, `UPDATE productos SET stock = stock - $1 WHERE id = $2 AND stock >= $1`,
			d.Cantidad, d.ProductoID)
		if err != nil {
			return fmt.Errorf("reservar stock: %w", err)
		}
		if tag.RowsAffected() == 0 {
			log.Printf("[RESERVA] pedidoId=%s INSUFICIENTE (producto=%d cantidad=%d)", d.PedidoID, d.ProductoID, d.Cantidad)
			return encolar(ctx, tx, "InventarioInsuficiente", "inventario.insuficiente", d.PedidoID, map[string]any{
				"pedidoId": d.PedidoID, "productoId": d.ProductoID, "cantidad": d.Cantidad, "motivo": "stock insuficiente",
			})
		}
		if _, err := tx.Exec(ctx, `INSERT INTO reservas (pedido_id, producto_id, cantidad, estado)
			VALUES ($1::text::uuid, $2, $3, 'RESERVADA')`, d.PedidoID, d.ProductoID, d.Cantidad); err != nil {
			return fmt.Errorf("guardar reserva: %w", err)
		}
		log.Printf("[RESERVA] pedidoId=%s RESERVADA producto=%d cantidad=%d", d.PedidoID, d.ProductoID, d.Cantidad)
		return encolar(ctx, tx, "InventarioReservado", "inventario.reservado", d.PedidoID, map[string]any{
			"pedidoId": d.PedidoID, "clienteId": d.ClienteID, "productoId": d.ProductoID,
			"cantidad": d.Cantidad, "total": d.Total, "medioPago": d.MedioPago,
		})
	})
}

// manejarPagoRechazado: COMPENSACION de la Saga. Libera la reserva (cambia su estado y devuelve el stock) y
// publica InventarioLiberado. Es un cambio de negocio REAL y persistente, no un mensaje de consola.
func (a *App) manejarPagoRechazado(ctx context.Context, cuerpo []byte) error {
	s, err := decodificar(cuerpo, "PagoRechazado")
	if err != nil {
		return err
	}
	var d pagoRechazadoDatos
	if err := json.Unmarshal(s.Datos, &d); err != nil {
		return permanente("datos invalidos: %v", err)
	}
	if _, err := uuid.Parse(d.PedidoID); err != nil {
		return permanente("datos invalidos: pedidoId no es un UUID")
	}

	return a.conIdempotencia(ctx, s, cuerpo, func(tx pgx.Tx) error {
		var productoID int64
		var cantidad int
		err := tx.QueryRow(ctx, `UPDATE reservas SET estado = 'LIBERADA', actualizado_en = now()
			WHERE pedido_id = $1::text::uuid AND estado = 'RESERVADA' RETURNING producto_id, cantidad`,
			d.PedidoID).Scan(&productoID, &cantidad)
		if errors.Is(err, pgx.ErrNoRows) {
			log.Printf("[COMPENSACION] pedidoId=%s sin reserva activa que liberar (ya liberada o inexistente)", d.PedidoID)
			return nil
		}
		if err != nil {
			return fmt.Errorf("liberar reserva: %w", err)
		}
		if _, err := tx.Exec(ctx, `UPDATE productos SET stock = stock + $1 WHERE id = $2`, cantidad, productoID); err != nil {
			return fmt.Errorf("devolver stock: %w", err)
		}
		log.Printf("[COMPENSACION] pedidoId=%s reserva LIBERADA: +%d unidades al producto %d (motivo del pago: %s)",
			d.PedidoID, cantidad, productoID, d.Motivo)
		return encolar(ctx, tx, "InventarioLiberado", "inventario.liberado", d.PedidoID, map[string]any{
			"pedidoId": d.PedidoID, "productoId": productoID, "cantidad": cantidad,
		})
	})
}

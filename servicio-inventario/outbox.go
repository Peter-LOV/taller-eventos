package main

import (
	"context"
	"errors"
	"fmt"
	"log"
	"time"

	amqp "github.com/rabbitmq/amqp091-go"
)

const exchangeEventos = "tienda.eventos"

type pendiente struct {
	id, routingKey, correlacion, payload string
}

// despacharOutbox publica los eventos pendientes con confirmacion del broker. Si RabbitMQ cae, los eventos quedan
// PENDIENTES en la tabla outbox y se envian al volver. Garantia AL MENOS UNA VEZ: si se publica pero el proceso
// cae antes del UPDATE, se reenvia al reiniciar; los consumidores lo descartan por eventId (idempotencia).
func (a *App) despacharOutbox(ctx context.Context) {
	for ctx.Err() == nil {
		if err := a.sesionOutbox(ctx); err != nil {
			log.Printf("[OUTBOX] no se pudo despachar: %v; reintentando en 3 s", err)
		}
		select {
		case <-ctx.Done():
			return
		case <-time.After(3 * time.Second):
		}
	}
}

func (a *App) sesionOutbox(ctx context.Context) error {
	conn, err := a.dialRabbit()
	if err != nil {
		return err
	}
	defer conn.Close()
	ch, err := conn.Channel()
	if err != nil {
		return err
	}
	if err := ch.Confirm(false); err != nil {
		return err
	}
	confirmaciones := ch.NotifyPublish(make(chan amqp.Confirmation, 1))
	devueltos := ch.NotifyReturn(make(chan amqp.Return, 1))
	cerrada := conn.NotifyClose(make(chan *amqp.Error, 1))
	log.Println("[OUTBOX] despachador conectado a RabbitMQ")
	for ctx.Err() == nil {
		n, err := a.enviarPendientes(ctx, ch, confirmaciones, devueltos)
		if err != nil {
			return err
		}
		if n == 0 {
			select {
			case <-ctx.Done():
				return nil
			case e := <-cerrada:
				return fmt.Errorf("conexion cerrada: %v", e)
			case <-time.After(time.Second):
			}
		}
	}
	return nil
}

func (a *App) enviarPendientes(ctx context.Context, ch *amqp.Channel, confirmaciones <-chan amqp.Confirmation,
	devueltos <-chan amqp.Return) (int, error) {
	tx, err := a.db.Begin(ctx)
	if err != nil {
		return 0, fmt.Errorf("begin: %w", err)
	}
	defer tx.Rollback(ctx) //nolint:errcheck

	filas, err := tx.Query(ctx, `SELECT id::text, routing_key, correlation_id::text, payload::text
		FROM outbox WHERE enviado_en IS NULL ORDER BY creado_en LIMIT 20 FOR UPDATE SKIP LOCKED`)
	if err != nil {
		return 0, fmt.Errorf("leer outbox: %w", err)
	}
	var lote []pendiente
	for filas.Next() {
		var p pendiente
		if err := filas.Scan(&p.id, &p.routingKey, &p.correlacion, &p.payload); err != nil {
			filas.Close()
			return 0, fmt.Errorf("leer fila del outbox: %w", err)
		}
		lote = append(lote, p)
	}
	filas.Close()
	if err := filas.Err(); err != nil {
		return 0, fmt.Errorf("leer outbox: %w", err)
	}

	for _, p := range lote {
		if err := publicarConfirmado(ctx, ch, confirmaciones, devueltos, p); err != nil {
			return 0, err
		}
		if _, err := tx.Exec(ctx, `UPDATE outbox SET enviado_en = now(), intentos = intentos + 1
			WHERE id = $1::text::uuid`, p.id); err != nil {
			return 0, fmt.Errorf("marcar enviado: %w", err)
		}
		log.Printf("[OUTBOX] publicado y confirmado eventId=%s rk=%s correlationId=%s", p.id, p.routingKey, p.correlacion)
	}
	if err := tx.Commit(ctx); err != nil {
		return 0, fmt.Errorf("commit: %w", err)
	}
	return len(lote), nil
}

func publicarConfirmado(ctx context.Context, ch *amqp.Channel, confirmaciones <-chan amqp.Confirmation,
	devueltos <-chan amqp.Return, p pendiente) error {
	err := ch.PublishWithContext(ctx, exchangeEventos, p.routingKey, true, false, amqp.Publishing{
		ContentType:   "application/json",
		DeliveryMode:  amqp.Persistent,
		MessageId:     p.id,
		CorrelationId: p.correlacion,
		Timestamp:     time.Now(),
		Body:          []byte(p.payload),
	})
	if err != nil {
		return fmt.Errorf("publicar: %w", err)
	}
	select {
	case c, ok := <-confirmaciones:
		if !ok {
			return errors.New("canal de confirmaciones cerrado")
		}
		if !c.Ack {
			return errors.New("el broker rechazo (nack) la publicacion")
		}
		return nil
	case r := <-devueltos:
		return fmt.Errorf("mensaje sin ruta (codigo %d: %s)", r.ReplyCode, r.ReplyText)
	case <-time.After(5 * time.Second):
		return errors.New("timeout esperando la confirmacion del broker")
	case <-ctx.Done():
		return ctx.Err()
	}
}

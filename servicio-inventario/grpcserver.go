package main

import (
	"context"
	"errors"
	"log"
	"time"

	"github.com/jackc/pgx/v5"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
	"inventario/gen/inventariopb"
)

// servidorGrpc implementa el contrato proto/inventario.proto (codigo del servidor generado por protoc).
type servidorGrpc struct {
	inventariopb.UnimplementedInventarioServer
	app *App
}

// VerificarDisponibilidad (unary): existencia, disponibilidad y precio. NO modifica el estado.
func (s *servidorGrpc) VerificarDisponibilidad(ctx context.Context, req *inventariopb.VerificarRequest) (*inventariopb.VerificarResponse, error) {
	t0 := time.Now()
	if req.GetProductoId() <= 0 || req.GetCantidad() <= 0 {
		return nil, status.Error(codes.InvalidArgument, "producto_id y cantidad deben ser positivos")
	}
	var nombre, precio string
	var stock int32
	err := s.app.db.QueryRow(ctx, `SELECT nombre, precio::text, stock FROM productos WHERE id = $1`,
		req.GetProductoId()).Scan(&nombre, &precio, &stock)
	if errors.Is(err, pgx.ErrNoRows) {
		log.Printf("[gRPC] VerificarDisponibilidad producto=%d -> inexistente (%v)", req.GetProductoId(), time.Since(t0))
		return &inventariopb.VerificarResponse{Existe: false, Mensaje: "producto inexistente"}, nil
	}
	if err != nil {
		log.Printf("[gRPC] error de base de datos: %v", err)
		return nil, status.Error(codes.Unavailable, "base de datos no disponible")
	}
	disponible := stock >= req.GetCantidad()
	mensaje := "disponible"
	if !disponible {
		mensaje = "stock insuficiente"
	}
	log.Printf("[gRPC] VerificarDisponibilidad producto=%d cantidad=%d -> disponible=%t stock=%d (%v)",
		req.GetProductoId(), req.GetCantidad(), disponible, stock, time.Since(t0))
	return &inventariopb.VerificarResponse{
		Existe:         true,
		Disponible:     disponible,
		StockActual:    stock,
		PrecioUnitario: precio,
		Nombre:         nombre,
		Mensaje:        mensaje,
	}, nil
}

package main

import (
	"context"
	"fmt"
	"log"
	"time"

	"github.com/jackc/pgx/v5/pgxpool"
)

// DDL idempotente del esquema "inventario" (propiedad exclusiva de este servicio).
var ddl = []string{
	`CREATE TABLE IF NOT EXISTS productos (
		id     BIGINT PRIMARY KEY,
		nombre VARCHAR(120)  NOT NULL,
		precio NUMERIC(12,2) NOT NULL CHECK (precio > 0),
		stock  INTEGER       NOT NULL CHECK (stock >= 0)
	)`,
	// Reserva de stock por pedido: es lo que la COMPENSACION libera
	`CREATE TABLE IF NOT EXISTS reservas (
		pedido_id      UUID PRIMARY KEY,
		producto_id    BIGINT      NOT NULL REFERENCES productos(id),
		cantidad       INTEGER     NOT NULL CHECK (cantidad > 0),
		estado         VARCHAR(20) NOT NULL,
		creado_en      TIMESTAMPTZ NOT NULL DEFAULT now(),
		actualizado_en TIMESTAMPTZ NOT NULL DEFAULT now()
	)`,
	`CREATE TABLE IF NOT EXISTS outbox (
		id             UUID PRIMARY KEY,
		tipo           VARCHAR(60) NOT NULL,
		routing_key    VARCHAR(80) NOT NULL,
		correlation_id UUID        NOT NULL,
		payload        JSONB       NOT NULL,
		creado_en      TIMESTAMPTZ NOT NULL DEFAULT now(),
		enviado_en     TIMESTAMPTZ,
		intentos       INTEGER     NOT NULL DEFAULT 0,
		ultimo_error   TEXT
	)`,
	`CREATE INDEX IF NOT EXISTS idx_outbox_pendientes ON outbox (creado_en) WHERE enviado_en IS NULL`,
	`CREATE TABLE IF NOT EXISTS mensajes_procesados (
		event_id       UUID PRIMARY KEY,
		tipo           VARCHAR(60) NOT NULL,
		correlation_id UUID,
		payload        JSONB,
		procesado_en   TIMESTAMPTZ NOT NULL DEFAULT now()
	)`,
	`INSERT INTO productos (id, nombre, precio, stock) VALUES
		(1, 'Laptop 14"',        899.90,  25),
		(2, 'Mouse inalambrico',  19.50, 200),
		(3, 'Teclado mecanico',   59.00,  80),
		(4, 'Monitor 24"',       149.99,  40),
		(5, 'Auriculares USB',    29.90, 120)
	 ON CONFLICT (id) DO NOTHING`,
}

// abrirDB espera a que PostgreSQL acepte conexiones (hasta ~60 s).
func abrirDB(ctx context.Context, dsn string) (*pgxpool.Pool, error) {
	var ultimo error
	for intento := 1; intento <= 30; intento++ {
		pool, err := pgxpool.New(ctx, dsn)
		if err == nil {
			pingCtx, cancelar := context.WithTimeout(ctx, 3*time.Second)
			err = pool.Ping(pingCtx)
			cancelar()
			if err == nil {
				return pool, nil
			}
			pool.Close()
		}
		ultimo = err
		log.Printf("[DB] PostgreSQL no disponible (intento %d/30): %v", intento, err)
		select {
		case <-ctx.Done():
			return nil, ctx.Err()
		case <-time.After(2 * time.Second):
		}
	}
	return nil, fmt.Errorf("no fue posible conectar con PostgreSQL: %w", ultimo)
}

func inicializarSchema(ctx context.Context, pool *pgxpool.Pool) error {
	for _, sentencia := range ddl {
		if _, err := pool.Exec(ctx, sentencia); err != nil {
			return fmt.Errorf("ddl: %w", err)
		}
	}
	log.Println("[DB] esquema 'inventario' listo")
	return nil
}

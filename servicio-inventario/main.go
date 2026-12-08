// servicio-inventario (Go): gRPC unary + consumidor de PedidoCreado/PagoRechazado + outbox transaccional.
package main

import (
	"context"
	"log"
	"net"
	"net/http"
	"os"
	"os/signal"
	"syscall"
	"time"

	"google.golang.org/grpc"
	"google.golang.org/grpc/reflection"
	"inventario/gen/inventariopb"
)

func main() {
	log.SetFlags(log.LstdFlags | log.Lmicroseconds)
	cfg := cargarConfig()
	ctx, parar := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer parar()

	pool, err := abrirDB(ctx, cfg.DBURL)
	if err != nil {
		log.Fatalf("[DB] %v", err)
	}
	defer pool.Close()
	if err := inicializarSchema(ctx, pool); err != nil {
		log.Fatalf("[DB] %v", err)
	}

	app := &App{cfg: cfg, db: pool}

	// Mensajeria: dos consumidores (reserva y compensacion) y el despachador del outbox
	go app.consumir(ctx, "inventario.pedido-creado", app.manejarPedidoCreado)
	go app.consumir(ctx, "inventario.pago-rechazado", app.manejarPagoRechazado)
	go app.despacharOutbox(ctx)

	// gRPC (con reflexion para poder inspeccionarlo con grpcurl)
	lis, err := net.Listen("tcp", cfg.GRPCAddr)
	if err != nil {
		log.Fatalf("[gRPC] no se pudo escuchar en %s: %v", cfg.GRPCAddr, err)
	}
	servidor := grpc.NewServer()
	inventariopb.RegisterInventarioServer(servidor, &servidorGrpc{app: app})
	reflection.Register(servidor)
	go func() {
		log.Printf("[gRPC] servidor escuchando en %s", cfg.GRPCAddr)
		if err := servidor.Serve(lis); err != nil {
			log.Printf("[gRPC] servidor detenido: %v", err)
		}
	}()

	// HTTP de consulta
	web := &http.Server{Addr: cfg.HTTPAddr, Handler: app.rutas(), ReadHeaderTimeout: 5 * time.Second}
	go func() {
		log.Printf("[HTTP] escuchando en %s", cfg.HTTPAddr)
		if err := web.ListenAndServe(); err != nil && err != http.ErrServerClosed {
			log.Printf("[HTTP] servidor detenido: %v", err)
		}
	}()

	<-ctx.Done()
	log.Println("apagando servicio-inventario...")
	servidor.GracefulStop()
	cerrar, cancelar := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancelar()
	_ = web.Shutdown(cerrar)
}

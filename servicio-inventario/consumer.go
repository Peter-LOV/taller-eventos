package main

import (
	"context"
	"errors"
	"fmt"
	"log"
	"time"

	amqp "github.com/rabbitmq/amqp091-go"
)

type manejador func(ctx context.Context, cuerpo []byte) error

func (a *App) dialRabbit() (*amqp.Connection, error) {
	return amqp.DialConfig(a.cfg.RabbitURL, amqp.Config{
		Heartbeat: 30 * time.Second,
		Dial:      amqp.DefaultDial(3 * time.Second),
	})
}

// consumir mantiene el consumo de una cola; si RabbitMQ cae, reconecta solo.
// Un mensaje sin ACK vuelve a la cola al caer la conexion (entrega al-menos-una-vez).
func (a *App) consumir(ctx context.Context, cola string, manejar manejador) {
	for ctx.Err() == nil {
		if err := a.sesionConsumo(ctx, cola, manejar); err != nil {
			log.Printf("[MQ] conexion con RabbitMQ perdida cola=%s: %v; reintentando en 3 s", cola, err)
		}
		select {
		case <-ctx.Done():
			return
		case <-time.After(3 * time.Second):
		}
	}
}

func (a *App) sesionConsumo(ctx context.Context, cola string, manejar manejador) error {
	conn, err := a.dialRabbit()
	if err != nil {
		return err
	}
	defer conn.Close()
	ch, err := conn.Channel()
	if err != nil {
		return err
	}
	if err := ch.Qos(1, 0, false); err != nil {
		return err
	}
	entregas, err := ch.Consume(cola, "", false, false, false, false, nil)
	if err != nil {
		return err
	}
	cerrada := conn.NotifyClose(make(chan *amqp.Error, 1))
	log.Printf("[MQ] consumiendo cola=%s", cola)
	for {
		select {
		case <-ctx.Done():
			return nil
		case e := <-cerrada:
			return fmt.Errorf("conexion cerrada: %v", e)
		case d, ok := <-entregas:
			if !ok {
				return errors.New("canal de consumo cerrado")
			}
			a.procesar(ctx, d, cola, manejar)
		}
	}
}

// procesar aplica la politica de reintentos (igual que Java y Python):
//   - error permanente  -> NACK sin reencolar (DLQ)
//   - error transitorio -> hasta MaxIntentos con espera exponencial; agotados -> DLQ
//   - exito             -> ACK (el efecto ya esta confirmado en la base de datos)
func (a *App) procesar(ctx context.Context, d amqp.Delivery, cola string, manejar manejador) {
	for intento := 1; intento <= a.cfg.MaxIntentos; intento++ {
		err := manejar(ctx, d.Body)
		if err == nil {
			if e := d.Ack(false); e != nil {
				log.Printf("[MQ] no se pudo hacer ACK cola=%s: %v", cola, e)
			}
			return
		}
		if esPermanente(err) {
			log.Printf("[MQ] error permanente cola=%s: %v -> DLQ", cola, err)
			_ = d.Nack(false, false)
			return
		}
		if intento >= a.cfg.MaxIntentos {
			log.Printf("[MQ] reintentos agotados (%d) cola=%s: %v -> DLQ", a.cfg.MaxIntentos, cola, err)
			_ = d.Nack(false, false)
			return
		}
		espera := a.cfg.Backoff * time.Duration(1<<(intento-1))
		log.Printf("[MQ] error transitorio intento %d/%d cola=%s: %v; reintento en %v",
			intento, a.cfg.MaxIntentos, cola, err, espera)
		select {
		case <-ctx.Done():
			return
		case <-time.After(espera):
		}
	}
}

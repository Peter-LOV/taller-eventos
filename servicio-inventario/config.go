package main

import (
	"fmt"
	"net/url"
	"os"
	"strconv"
	"time"
)

// Config agrupa la configuracion leida de variables de entorno (ver docker-compose.yml).
type Config struct {
	DBURL       string
	RabbitURL   string
	HTTPAddr    string
	GRPCAddr    string
	MaxIntentos int
	Backoff     time.Duration
}

func getenv(clave, defecto string) string {
	if v := os.Getenv(clave); v != "" {
		return v
	}
	return defecto
}

func cargarConfig() Config {
	maxIntentos, err := strconv.Atoi(getenv("MAX_INTENTOS", "3"))
	if err != nil || maxIntentos < 1 {
		maxIntentos = 3
	}
	backoffS, err := strconv.ParseFloat(getenv("BACKOFF_S", "1"), 64)
	if err != nil || backoffS <= 0 {
		backoffS = 1
	}
	dbURL := fmt.Sprintf("postgres://%s:%s@%s:%s/%s?search_path=inventario&connect_timeout=3",
		url.QueryEscape(getenv("DB_USER", "inventario_user")), url.QueryEscape(getenv("DB_PASSWORD", "")),
		getenv("DB_HOST", "localhost"), getenv("DB_PORT", "5440"), getenv("DB_NAME", "eventos"))
	rabbitURL := fmt.Sprintf("amqp://%s:%s@%s:%s/%s",
		url.QueryEscape(getenv("RABBITMQ_USER", "guest")), url.QueryEscape(getenv("RABBITMQ_PASS", "guest")),
		getenv("RABBITMQ_HOST", "localhost"), getenv("RABBITMQ_PORT", "5672"),
		url.PathEscape(getenv("RABBITMQ_VHOST", "eventos")))
	return Config{
		DBURL:       dbURL,
		RabbitURL:   rabbitURL,
		HTTPAddr:    getenv("HTTP_ADDR", ":8081"),
		GRPCAddr:    getenv("GRPC_ADDR", ":9090"),
		MaxIntentos: maxIntentos,
		Backoff:     time.Duration(backoffS * float64(time.Second)),
	}
}

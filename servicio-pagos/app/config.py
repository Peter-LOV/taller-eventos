"""Configuracion del servicio de pagos (todo por variables de entorno; ver docker-compose.yml)."""
import os
from decimal import Decimal

DB = {
    "host": os.getenv("DB_HOST", "localhost"),
    "port": int(os.getenv("DB_PORT", "5440")),
    "dbname": os.getenv("DB_NAME", "eventos"),
    "user": os.getenv("DB_USER", "pagos_user"),
    "password": os.getenv("DB_PASSWORD", ""),
}

RABBIT = {
    "host": os.getenv("RABBITMQ_HOST", "localhost"),
    "port": int(os.getenv("RABBITMQ_PORT", "5672")),
    "user": os.getenv("RABBITMQ_USER", "guest"),
    "password": os.getenv("RABBITMQ_PASS", "guest"),
    "vhost": os.getenv("RABBITMQ_VHOST", "eventos"),
}

EXCHANGE = "tienda.eventos"
COLA_INVENTARIO_RESERVADO = "pagos.inventario-reservado"
ORIGEN = "servicio-pagos"

# Politica de reintentos del consumidor (identica en Java, Python y Go)
MAX_INTENTOS = int(os.getenv("MAX_INTENTOS", "3"))
BACKOFF_S = float(os.getenv("BACKOFF_S", "1"))

# Reglas de negocio
LIMITE_RIESGO = Decimal(os.getenv("LIMITE_RIESGO", "5000"))  # sincrono: antes de crear el pedido
LIMITE_PAGO = Decimal(os.getenv("LIMITE_PAGO", "2000"))      # asincrono: al procesar el pago

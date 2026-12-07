"""Persistencia (esquema 'pagos', propiedad exclusiva de este servicio)."""
import logging
import time
from contextlib import contextmanager

import psycopg2

from . import config

log = logging.getLogger("pagos.db")

DDL = """
CREATE TABLE IF NOT EXISTS pagos (
  id        UUID PRIMARY KEY,
  pedido_id UUID NOT NULL UNIQUE,           -- un pedido no puede pagarse dos veces
  monto     NUMERIC(12,2) NOT NULL,
  estado    VARCHAR(20) NOT NULL,           -- APROBADO | RECHAZADO
  motivo    TEXT,
  creado_en TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Transactional Outbox: PagoAprobado / PagoRechazado se guardan junto con el pago
CREATE TABLE IF NOT EXISTS outbox (
  id             UUID PRIMARY KEY,
  tipo           VARCHAR(60) NOT NULL,
  routing_key    VARCHAR(80) NOT NULL,
  correlation_id UUID        NOT NULL,
  payload        JSONB       NOT NULL,
  creado_en      TIMESTAMPTZ NOT NULL DEFAULT now(),
  enviado_en     TIMESTAMPTZ,
  intentos       INTEGER     NOT NULL DEFAULT 0,
  ultimo_error   TEXT
);
CREATE INDEX IF NOT EXISTS idx_outbox_pendientes ON outbox (creado_en) WHERE enviado_en IS NULL;

-- Idempotencia del consumidor
CREATE TABLE IF NOT EXISTS mensajes_procesados (
  event_id       UUID PRIMARY KEY,
  tipo           VARCHAR(60) NOT NULL,
  correlation_id UUID,
  payload        JSONB,
  procesado_en   TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Inyeccion de fallos para las pruebas P05 (transitorio) y P06 (permanente)
CREATE TABLE IF NOT EXISTS fallos (
  tipo      VARCHAR(20) PRIMARY KEY,
  restantes INTEGER NOT NULL DEFAULT 0
);
INSERT INTO fallos (tipo, restantes) VALUES ('transitorio', 0), ('permanente', 0) ON CONFLICT (tipo) DO NOTHING;
"""


def conectar(autocommit: bool = False):
    conn = psycopg2.connect(options="-c search_path=pagos", connect_timeout=3, **config.DB)
    conn.autocommit = autocommit
    return conn


@contextmanager
def transaccion():
    """Transaccion local: commit si todo sale bien, rollback si hay cualquier excepcion."""
    conn = conectar()
    try:
        yield conn
        conn.commit()
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()


def inicializar(reintentos: int = 30) -> None:
    """Crea las tablas (idempotente). El bloqueo consultivo evita carreras entre la API y el worker."""
    for intento in range(1, reintentos + 1):
        try:
            with transaccion() as conn:
                cur = conn.cursor()
                cur.execute("SELECT pg_advisory_xact_lock(7001)")
                cur.execute(DDL)
            log.info("[DB] esquema 'pagos' listo")
            return
        except psycopg2.OperationalError as e:
            log.warning("[DB] PostgreSQL no disponible (intento %d/%d): %s", intento, reintentos, str(e).strip())
            time.sleep(2)
    raise RuntimeError("no fue posible conectar con PostgreSQL")

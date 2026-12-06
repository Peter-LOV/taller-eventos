-- Esquema "pedidos" (propiedad exclusiva de servicio-pedidos). DDL idempotente: se ejecuta en cada arranque.
CREATE TABLE IF NOT EXISTS pedidos (
  id              UUID PRIMARY KEY,
  cliente_id      VARCHAR(60)   NOT NULL,
  producto_id     BIGINT        NOT NULL,
  cantidad        INTEGER       NOT NULL CHECK (cantidad > 0),
  precio_unitario NUMERIC(12,2) NOT NULL,
  total           NUMERIC(12,2) NOT NULL,
  medio_pago      VARCHAR(30)   NOT NULL,
  estado          VARCHAR(30)   NOT NULL,
  creado_en       TIMESTAMPTZ   NOT NULL DEFAULT now(),
  actualizado_en  TIMESTAMPTZ   NOT NULL DEFAULT now()
);

-- Historial de la Saga: estados intermedios, exito y compensacion
CREATE TABLE IF NOT EXISTS saga_historial (
  id        BIGSERIAL PRIMARY KEY,
  pedido_id UUID        NOT NULL REFERENCES pedidos(id),
  estado    VARCHAR(30) NOT NULL,
  evento_id UUID,
  detalle   TEXT,
  fecha     TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Transactional Outbox: el evento se guarda en la MISMA transaccion que el cambio de negocio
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

-- Idempotencia del consumidor: cada eventId se procesa una sola vez
CREATE TABLE IF NOT EXISTS mensajes_procesados (
  event_id       UUID PRIMARY KEY,
  tipo           VARCHAR(60) NOT NULL,
  correlation_id UUID,
  payload        JSONB,
  procesado_en   TIMESTAMPTZ NOT NULL DEFAULT now()
);

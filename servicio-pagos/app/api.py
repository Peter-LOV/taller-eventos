"""API REST del servicio de pagos (Python / FastAPI). Ejecutar: uvicorn app.api:app"""
import logging
import uuid
from contextlib import asynccontextmanager
from decimal import Decimal, InvalidOperation

from fastapi import FastAPI, HTTPException
from psycopg2.extras import RealDictCursor
from pydantic import BaseModel, Field

from . import db, negocio

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s [%(name)s] %(message)s")
log = logging.getLogger("pagos.api")


@asynccontextmanager
async def lifespan(_app: FastAPI):
    db.inicializar()
    yield


app = FastAPI(title="servicio-pagos", lifespan=lifespan)


class RiesgoRequest(BaseModel):
    clienteId: str = Field(min_length=1)
    monto: str


class FalloRequest(BaseModel):
    tipo: str                      # "transitorio" | "permanente"
    restantes: int = Field(ge=0, le=100)


def _uuid_o_422(valor: str) -> str:
    try:
        return str(uuid.UUID(valor))
    except ValueError:
        raise HTTPException(status_code=422, detail="el identificador debe ser un UUID")


@app.get("/health")
def health():
    return {"status": "UP", "servicio": "servicio-pagos"}


@app.post("/riesgo/evaluar")
def evaluar_riesgo(req: RiesgoRequest):
    """Operacion REST SINCRONA que usa servicio-pedidos (Java) antes de crear un pedido."""
    try:
        monto = Decimal(req.monto)
    except InvalidOperation:
        raise HTTPException(status_code=422, detail="monto invalido")
    aprobado, motivo, puntaje = negocio.evaluar_riesgo(req.clienteId, monto)
    log.info("[RIESGO] clienteId=%s monto=%s -> aprobado=%s puntaje=%s motivo=%s",
             req.clienteId, monto, aprobado, puntaje, motivo)
    return {"aprobado": aprobado, "motivo": motivo, "puntaje": puntaje}


@app.get("/pagos/{pedido_id}")
def pagos_del_pedido(pedido_id: str):
    pedido_id = _uuid_o_422(pedido_id)
    with db.transaccion() as conn:
        cur = conn.cursor(cursor_factory=RealDictCursor)
        cur.execute("SELECT id::text AS id, pedido_id::text AS pedido_id, monto::text AS monto, estado, motivo, creado_en "
                    "FROM pagos WHERE pedido_id = %s::uuid", (pedido_id,))
        filas = cur.fetchall()
    return {"pedidoId": pedido_id, "cantidad": len(filas), "pagos": filas}


@app.get("/pagos")
def ultimos_pagos():
    with db.transaccion() as conn:
        cur = conn.cursor(cursor_factory=RealDictCursor)
        cur.execute("SELECT id::text AS id, pedido_id::text AS pedido_id, monto::text AS monto, estado, motivo, creado_en "
                    "FROM pagos ORDER BY creado_en DESC LIMIT 20")
        return {"pagos": cur.fetchall()}


@app.get("/admin/eventos-procesados")
def eventos_procesados(tipo: str | None = None, limite: int = 10):
    """Evidencia de idempotencia (P04): eventos ya procesados por el worker, con su payload completo."""
    with db.transaccion() as conn:
        cur = conn.cursor(cursor_factory=RealDictCursor)
        cur.execute("SELECT event_id::text AS event_id, tipo, correlation_id::text AS correlation_id, payload, "
                    "procesado_en FROM mensajes_procesados WHERE (%s::text IS NULL OR tipo = %s::text) "
                    "ORDER BY procesado_en DESC LIMIT %s", (tipo, tipo, min(max(limite, 1), 100)))
        return {"eventos": cur.fetchall()}


@app.get("/admin/fallo")
def ver_fallos():
    with db.transaccion() as conn:
        cur = conn.cursor(cursor_factory=RealDictCursor)
        cur.execute("SELECT tipo, restantes FROM fallos ORDER BY tipo")
        return {"fallos": cur.fetchall()}


@app.post("/admin/fallo")
def configurar_fallo(req: FalloRequest):
    """Inyecta N fallos controlados en el worker (P05: transitorio; P06: permanente)."""
    if req.tipo not in ("transitorio", "permanente"):
        raise HTTPException(status_code=422, detail="tipo debe ser 'transitorio' o 'permanente'")
    with db.transaccion() as conn:
        cur = conn.cursor()
        cur.execute("UPDATE fallos SET restantes = %s WHERE tipo = %s", (req.restantes, req.tipo))
    log.warning("[FALLO] configurado: tipo=%s restantes=%d", req.tipo, req.restantes)
    return {"tipo": req.tipo, "restantes": req.restantes}

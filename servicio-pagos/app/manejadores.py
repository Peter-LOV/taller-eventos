"""Consumidor de InventarioReservado: idempotente, con efecto + evento de salida en UNA transaccion (outbox)."""
import json
import logging
import uuid
from datetime import datetime, timezone
from decimal import Decimal, InvalidOperation

from psycopg2.extras import Json

from . import config, db, negocio
from .mensajeria import ErrorPermanente, ErrorTransitorio

log = logging.getLogger("pagos.worker")


def _decodificar(cuerpo: bytes, tipo_esperado: str) -> dict:
    """Valida el sobre del evento. Cualquier defecto es PERMANENTE (reintentar no lo arregla)."""
    try:
        env = json.loads(cuerpo)
        uuid.UUID(env["eventId"])
        uuid.UUID(env["correlationId"])
        tipo = env["tipo"]
        if not isinstance(env["datos"], dict):
            raise TypeError("'datos' debe ser un objeto")
    except (ValueError, KeyError, TypeError) as e:
        raise ErrorPermanente(f"mensaje invalido: {e!r}") from e
    if tipo != tipo_esperado:
        raise ErrorPermanente(f"tipo inesperado {tipo!r} (se esperaba {tipo_esperado!r})")
    return env


def inyectar_fallo() -> None:
    """Fallos controlados para las pruebas: cada llamada consume 1 de 'restantes' (se configura en POST /admin/fallo)."""
    conn = db.conectar(autocommit=True)
    try:
        cur = conn.cursor()
        for tipo, excepcion in (("permanente", ErrorPermanente), ("transitorio", ErrorTransitorio)):
            cur.execute("UPDATE fallos SET restantes = restantes - 1 WHERE tipo = %s AND restantes > 0 "
                        "RETURNING restantes", (tipo,))
            if cur.fetchone():
                raise excepcion(f"fallo {tipo} inyectado para la prueba")
    finally:
        conn.close()


def _sobre(tipo: str, correlation_id: str, datos: dict) -> tuple[str, dict]:
    evento_id = str(uuid.uuid4())
    return evento_id, {
        "eventId": evento_id,
        "tipo": tipo,
        "correlationId": correlation_id,
        "ocurridoEn": datetime.now(timezone.utc).isoformat(),
        "origen": config.ORIGEN,
        "datos": datos,
    }


def manejar_inventario_reservado(cuerpo: bytes) -> None:
    env = _decodificar(cuerpo, "InventarioReservado")
    datos = env["datos"]
    try:
        pedido_id = str(uuid.UUID(datos["pedidoId"]))
        producto_id = int(datos["productoId"])
        cantidad = int(datos["cantidad"])
        monto = Decimal(str(datos["total"]))
        medio_pago = str(datos.get("medioPago", ""))
    except (KeyError, ValueError, TypeError, InvalidOperation) as e:
        raise ErrorPermanente(f"datos invalidos: {e!r}") from e

    inyectar_fallo()

    event_id, correlation_id = env["eventId"], env["correlationId"]
    with db.transaccion() as conn:
        cur = conn.cursor()
        # 1) Idempotencia: si el eventId ya fue procesado no se repite NINGUN efecto
        cur.execute(
            "INSERT INTO mensajes_procesados (event_id, tipo, correlation_id, payload) VALUES (%s, %s, %s, %s) "
            "ON CONFLICT (event_id) DO NOTHING", (event_id, env["tipo"], correlation_id, Json(env)))
        if cur.rowcount == 0:
            log.info("[IDEMPOTENCIA] duplicado ignorado eventId=%s pedidoId=%s", event_id, pedido_id)
            return

        # 2) Efecto de negocio: registrar el pago (aprobado o rechazado)
        estado, motivo = negocio.decidir_pago(monto, medio_pago)
        pago_id = str(uuid.uuid4())
        cur.execute("INSERT INTO pagos (id, pedido_id, monto, estado, motivo) VALUES (%s, %s, %s, %s, %s) "
                    "ON CONFLICT (pedido_id) DO NOTHING", (pago_id, pedido_id, monto, estado, motivo))

        # 3) Evento de salida en el outbox (misma transaccion): lo publica el despachador
        if estado == "APROBADO":
            tipo_ev, rk = "PagoAprobado", "pago.aprobado"
            datos_ev = {"pedidoId": pedido_id, "pagoId": pago_id, "monto": f"{monto:.2f}"}
        else:
            tipo_ev, rk = "PagoRechazado", "pago.rechazado"
            datos_ev = {"pedidoId": pedido_id, "productoId": producto_id, "cantidad": cantidad,
                        "monto": f"{monto:.2f}", "motivo": motivo}
        evento_id, sobre = _sobre(tipo_ev, correlation_id, datos_ev)
        cur.execute("INSERT INTO outbox (id, tipo, routing_key, correlation_id, payload) VALUES (%s, %s, %s, %s, %s)",
                    (evento_id, tipo_ev, rk, correlation_id, Json(sobre)))
        log.info("[PAGO] pedidoId=%s monto=%s -> %s (%s); %s guardado en outbox eventId=%s",
                 pedido_id, monto, estado, motivo, tipo_ev, evento_id)

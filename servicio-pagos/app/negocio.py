"""Reglas de negocio del servicio de pagos (sin dependencias de infraestructura)."""
from decimal import Decimal

from . import config


def evaluar_riesgo(cliente_id: str, monto: Decimal) -> tuple[bool, str, int]:
    """Evaluacion SINCRONA (la llama Java por REST antes de crear el pedido). Devuelve (aprobado, motivo, puntaje)."""
    if cliente_id.lower().startswith("bloqueado"):
        return False, "cliente bloqueado", 100
    if monto > config.LIMITE_RIESGO:
        return False, f"monto {monto} excede el limite de riesgo {config.LIMITE_RIESGO}", 90
    puntaje = min(int(monto / 100), 80)
    return True, "ok", puntaje


def decidir_pago(monto: Decimal, medio_pago: str) -> tuple[str, str]:
    """Decision ASINCRONA del cobro (simulado). Devuelve (estado, motivo)."""
    if medio_pago.upper() == "TARJETA_RECHAZADA":
        return "RECHAZADO", "tarjeta rechazada por el emisor"
    if monto > config.LIMITE_PAGO:
        return "RECHAZADO", f"fondos insuficientes (monto {monto} > limite {config.LIMITE_PAGO})"
    return "APROBADO", "ok"

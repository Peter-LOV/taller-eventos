"""RabbitMQ con pika: consumidor con reintentos limitados + DLQ, y despachador del outbox con confirmacion."""
import logging
import time

import pika

from . import config, db

log = logging.getLogger("pagos.mq")


class ErrorPermanente(Exception):
    """No tiene sentido reintentar (mensaje invalido, regla violada): va directo a la DLQ."""


class ErrorTransitorio(Exception):
    """Puede resolverse solo (BD ocupada, red): se reintenta de forma limitada."""


def _parametros() -> pika.ConnectionParameters:
    return pika.ConnectionParameters(
        host=config.RABBIT["host"],
        port=config.RABBIT["port"],
        virtual_host=config.RABBIT["vhost"],
        credentials=pika.PlainCredentials(config.RABBIT["user"], config.RABBIT["password"]),
        heartbeat=30,
        blocked_connection_timeout=30,
        connection_attempts=1,
        socket_timeout=3,
    )


def conectar_mq() -> pika.BlockingConnection:
    return pika.BlockingConnection(_parametros())


def _cerrar(conn) -> None:
    try:
        if conn is not None and conn.is_open:
            conn.close()
    except Exception:  # noqa: BLE001 - cerrar nunca debe romper el bucle de reconexion
        pass


# ---------------------------------------------------------------- consumidor
def _procesar(canal, metodo, cuerpo: bytes, manejador, cola: str) -> None:
    """Reintentos limitados con espera exponencial. ACK solo tras confirmar el efecto; si no, NACK sin reencolar (DLQ)."""
    resultado, motivo = "ok", ""
    for intento in range(1, config.MAX_INTENTOS + 1):
        try:
            manejador(cuerpo)
            resultado = "ok"
            break
        except ErrorPermanente as e:
            resultado, motivo = "permanente", str(e)
            log.error("[MQ] error permanente cola=%s: %s -> DLQ", cola, motivo)
            break
        except Exception as e:  # noqa: BLE001 - cualquier otro error se trata como transitorio
            if intento >= config.MAX_INTENTOS:
                resultado, motivo = "agotado", str(e)
                log.error("[MQ] reintentos agotados (%d) cola=%s: %s -> DLQ", config.MAX_INTENTOS, cola, motivo)
                break
            espera = config.BACKOFF_S * (2 ** (intento - 1))
            log.warning("[MQ] error transitorio intento %d/%d cola=%s: %s; reintento en %.1f s",
                        intento, config.MAX_INTENTOS, cola, e, espera)
            time.sleep(espera)
    if resultado == "ok":
        canal.basic_ack(delivery_tag=metodo.delivery_tag)
    else:
        canal.basic_nack(delivery_tag=metodo.delivery_tag, requeue=False)  # el DLX lo envia a <cola>.dlq


def consumir(cola: str, manejador) -> None:
    """Consume indefinidamente; si RabbitMQ cae, reconecta solo. Un mensaje sin ACK vuelve a la cola (al-menos-una-vez)."""
    while True:
        conn = None
        try:
            conn = conectar_mq()
            canal = conn.channel()
            canal.basic_qos(prefetch_count=1)

            def al_recibir(ch, metodo, propiedades, cuerpo):
                _procesar(ch, metodo, cuerpo, manejador, cola)

            canal.basic_consume(queue=cola, on_message_callback=al_recibir, auto_ack=False)
            log.info("[MQ] consumiendo cola=%s", cola)
            canal.start_consuming()
        except (pika.exceptions.AMQPError, OSError) as e:
            log.warning("[MQ] conexion con RabbitMQ perdida (%s); reintentando en 3 s", e)
        finally:
            _cerrar(conn)
        time.sleep(3)


# ---------------------------------------------------------------- outbox
def _enviar_pendientes(canal) -> int:
    """Publica con confirmacion y marca como enviado DESPUES. Si se publica pero el proceso cae antes del UPDATE,
    el evento se reenvia al reiniciar (al-menos-una-vez): los consumidores lo descartan por eventId."""
    with db.transaccion() as conn:
        cur = conn.cursor()
        cur.execute(
            "SELECT id::text, routing_key, correlation_id::text, payload::text FROM outbox "
            "WHERE enviado_en IS NULL ORDER BY creado_en LIMIT 20 FOR UPDATE SKIP LOCKED")
        filas = cur.fetchall()
        for evento_id, routing_key, correlacion, payload in filas:
            canal.basic_publish(
                exchange=config.EXCHANGE,
                routing_key=routing_key,
                body=payload.encode("utf-8"),
                properties=pika.BasicProperties(content_type="application/json", delivery_mode=2,
                                                message_id=evento_id, correlation_id=correlacion),
                mandatory=True,  # con confirm_delivery(): lanza excepcion si el broker no confirma o no hay ruta
            )
            cur.execute("UPDATE outbox SET enviado_en = now(), intentos = intentos + 1 WHERE id = %s::uuid",
                        (evento_id,))
            log.info("[OUTBOX] publicado y confirmado eventId=%s rk=%s correlationId=%s",
                     evento_id, routing_key, correlacion)
    return len(filas)


def despachar_outbox() -> None:
    """Hilo despachador: si RabbitMQ cae, los eventos quedan PENDIENTES en la tabla y se envian al volver."""
    while True:
        conn = None
        try:
            conn = conectar_mq()
            canal = conn.channel()
            canal.confirm_delivery()
            log.info("[OUTBOX] despachador conectado a RabbitMQ")
            while True:
                if _enviar_pendientes(canal) == 0:
                    conn.process_data_events(time_limit=1)  # espera 1 s atendiendo los heartbeats
        except Exception as e:  # noqa: BLE001
            log.warning("[OUTBOX] no se pudo despachar (%s); reintentando en 3 s", e)
        finally:
            _cerrar(conn)
        time.sleep(3)

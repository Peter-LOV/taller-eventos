package com.taller.pedidos;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;

/**
 * Politica de reintentos del consumidor (la misma en Java, Python y Go):
 *  - error TRANSITORIO: hasta N intentos con espera exponencial (1 s, 2 s, ...).
 *  - error PERMANENTE o intentos agotados: se rechaza SIN reencolar -> el broker lo envia a la DLQ (sin bucles).
 *  - exito: el contenedor de Spring AMQP hace ACK al terminar el metodo (el efecto ya esta confirmado en BD).
 */
public final class Reintentos {

    public static class ErrorPermanente extends RuntimeException {
        public ErrorPermanente(String mensaje) {
            super(mensaje);
        }

        public ErrorPermanente(String mensaje, Throwable causa) {
            super(mensaje, causa);
        }
    }

    private static final Logger log = LoggerFactory.getLogger(Reintentos.class);

    private Reintentos() {}

    public static void ejecutar(String cola, int maxIntentos, long backoffMs, Runnable tarea) {
        for (int intento = 1; ; intento++) {
            try {
                tarea.run();
                return;
            } catch (ErrorPermanente e) {
                log.error("[MQ] error permanente cola={}: {} -> DLQ", cola, e.getMessage());
                throw new AmqpRejectAndDontRequeueException(e.getMessage(), e);
            } catch (Exception e) {
                if (intento >= maxIntentos) {
                    log.error("[MQ] reintentos agotados ({}) cola={}: {} -> DLQ", maxIntentos, cola, e.getMessage());
                    throw new AmqpRejectAndDontRequeueException("reintentos agotados: " + e.getMessage(), e);
                }
                long espera = backoffMs * (1L << (intento - 1));
                log.warn("[MQ] error transitorio intento {}/{} cola={}: {}; reintento en {} ms",
                        intento, maxIntentos, cola, e.getMessage(), espera);
                try {
                    Thread.sleep(espera);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new AmqpRejectAndDontRequeueException("interrumpido", ie);
                }
            }
        }
    }
}

package com.taller.pedidos;

import com.taller.pedidos.OutboxRepository.OutboxEvento;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Despachador del Transactional Outbox. Cada segundo publica los eventos pendientes y los marca como enviados SOLO
 * despues de recibir la confirmacion del broker.
 *
 * Garantia: AL MENOS UNA VEZ. Si se publica pero el proceso cae antes de marcar el evento, al reiniciar se
 * volvera a publicar (duplicado con el mismo eventId); los consumidores lo descartan por idempotencia.
 */
@Component
public class OutboxDispatcher {

    private static final Logger log = LoggerFactory.getLogger(OutboxDispatcher.class);

    private final OutboxRepository outbox;
    private final RabbitPublisher publisher;
    private final TransactionTemplate tx;

    public OutboxDispatcher(OutboxRepository outbox, RabbitPublisher publisher, PlatformTransactionManager tm) {
        this.outbox = outbox;
        this.publisher = publisher;
        this.tx = new TransactionTemplate(tm);
    }

    @Scheduled(fixedDelayString = "${app.outbox.intervalo-ms:1000}")
    public void despachar() {
        try {
            tx.executeWithoutResult(status -> {
                for (OutboxEvento e : outbox.pendientes(20)) {
                    try {
                        publisher.publicarConfirmado(e.routingKey(), e.payload(), e.id(), e.correlationId());
                    } catch (Exception ex) {
                        outbox.registrarFallo(e.id(), String.valueOf(ex.getMessage()));
                        log.warn("[OUTBOX] no se pudo publicar eventId={} rk={} ({}); queda PENDIENTE y se reintenta",
                                e.id(), e.routingKey(), ex.getMessage());
                        return; // se conserva el orden: no se publican los siguientes
                    }
                    outbox.marcarEnviado(e.id());
                    log.info("[OUTBOX] publicado y confirmado eventId={} rk={} correlationId={}",
                            e.id(), e.routingKey(), e.correlationId());
                }
            });
        } catch (Exception ex) {
            log.warn("[OUTBOX] error al despachar: {}", ex.getMessage());
        }
    }
}

package com.taller.pedidos;

import java.nio.charset.StandardCharsets;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Consumidor Java: cola "pedidos.saga" (eventos de inventario y pago). */
@Component
public class SagaListener {

    private final SagaService saga;
    private final int maxIntentos;
    private final long backoffMs;

    public SagaListener(SagaService saga,
                        @Value("${app.mensajeria.max-intentos:3}") int maxIntentos,
                        @Value("${app.mensajeria.backoff-ms:1000}") long backoffMs) {
        this.saga = saga;
        this.maxIntentos = maxIntentos;
        this.backoffMs = backoffMs;
    }

    @RabbitListener(queues = Eventos.COLA_SAGA)
    public void recibir(Message mensaje) {
        String cuerpo = new String(mensaje.getBody(), StandardCharsets.UTF_8);
        Reintentos.ejecutar(Eventos.COLA_SAGA, maxIntentos, backoffMs, () -> saga.aplicar(cuerpo));
    }
}

package com.taller.pedidos;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/** Publica mensajes PERSISTENTES y espera la confirmacion del broker; si no llega, lanza excepcion. */
@Component
public class RabbitPublisher {

    private final RabbitTemplate rabbit;

    public RabbitPublisher(RabbitTemplate rabbit) {
        this.rabbit = rabbit;
    }

    public void publicarConfirmado(String routingKey, String json, UUID eventId, UUID correlationId) {
        MessageProperties props = new MessageProperties();
        props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        props.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        props.setMessageId(eventId.toString());
        props.setCorrelationId(correlationId.toString());
        Message mensaje = new Message(json.getBytes(StandardCharsets.UTF_8), props);
        rabbit.invoke(ops -> {
            ops.send(Eventos.EXCHANGE, routingKey, mensaje);
            ops.waitForConfirmsOrDie(5000);
            return Boolean.TRUE;
        });
    }
}

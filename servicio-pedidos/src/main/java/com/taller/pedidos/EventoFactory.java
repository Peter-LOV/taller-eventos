package com.taller.pedidos;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Construye el sobre JSON estandar de los eventos: eventId, tipo, correlationId, ocurridoEn, origen y datos. */
@Component
public class EventoFactory {

    public record Evento(UUID id, String tipo, String routingKey, UUID correlationId, String json) {}

    private final ObjectMapper mapper;

    public EventoFactory(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public Evento pedidoCreado(Pedido p) {
        ObjectNode datos = mapper.createObjectNode();
        datos.put("pedidoId", p.id().toString());
        datos.put("clienteId", p.clienteId());
        datos.put("productoId", p.productoId());
        datos.put("cantidad", p.cantidad());
        datos.put("total", p.total().setScale(2, RoundingMode.HALF_UP).toPlainString());
        datos.put("medioPago", p.medioPago());
        return sobre(Eventos.TIPO_PEDIDO_CREADO, Eventos.RK_PEDIDO_CREADO, p.id(), datos);
    }

    private Evento sobre(String tipo, String routingKey, UUID correlationId, ObjectNode datos) {
        UUID id = UUID.randomUUID();
        ObjectNode s = mapper.createObjectNode();
        s.put("eventId", id.toString());
        s.put("tipo", tipo);
        s.put("correlationId", correlationId.toString());
        s.put("ocurridoEn", Instant.now().toString());
        s.put("origen", "servicio-pedidos");
        s.set("datos", datos);
        return new Evento(id, tipo, routingKey, correlationId, s.toString());
    }
}

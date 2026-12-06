package com.taller.pedidos;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.taller.pedidos.Reintentos.ErrorPermanente;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Aplica un evento de la Saga sobre el pedido. TODO ocurre en UNA transaccion local:
 *   1) registrar el eventId (idempotencia)  2) bloquear el pedido  3) cambiar el estado  4) anotar el historial.
 * Si algo falla, la transaccion se revierte (incluido el registro del eventId) y el mensaje se reintenta.
 */
@Service
public class SagaService {

    private static final Logger log = LoggerFactory.getLogger(SagaService.class);

    private final PedidoRepository pedidos;
    private final ProcesadosRepository procesados;
    private final ObjectMapper mapper;

    public SagaService(PedidoRepository pedidos, ProcesadosRepository procesados, ObjectMapper mapper) {
        this.pedidos = pedidos;
        this.procesados = procesados;
        this.mapper = mapper;
    }

    @Transactional
    public void aplicar(String cuerpoJson) {
        UUID eventId;
        UUID pedidoId;
        String tipo;
        JsonNode datos;
        try {
            JsonNode sobre = mapper.readTree(cuerpoJson);
            eventId = UUID.fromString(sobre.path("eventId").asText());
            pedidoId = UUID.fromString(sobre.path("correlationId").asText());
            tipo = sobre.path("tipo").asText();
            datos = sobre.path("datos");
            if (tipo.isBlank() || datos.isMissingNode() || datos.isNull()) {
                throw new IllegalArgumentException("sobre incompleto");
            }
        } catch (Exception e) {
            throw new ErrorPermanente("mensaje invalido: " + e.getMessage(), e);
        }

        if (!procesados.registrar(eventId, tipo, pedidoId, cuerpoJson)) {
            log.info("[IDEMPOTENCIA] duplicado ignorado eventId={} tipo={} pedidoId={}", eventId, tipo, pedidoId);
            return;
        }

        Pedido pedido = pedidos.buscarParaActualizar(pedidoId)
                .orElseThrow(() -> new ErrorPermanente("pedido inexistente: " + pedidoId));

        Optional<String> nuevo = Transiciones.siguiente(pedido.estado(), tipo);
        if (nuevo.isEmpty()) {
            log.info("[SAGA] pedidoId={} transicion ignorada: {} no aplica en estado {} (eventId={})",
                    pedidoId, tipo, pedido.estado(), eventId);
            return;
        }

        String motivo = datos.path("motivo").asText("");
        String detalle = "evento " + tipo + (motivo.isBlank() ? "" : " (" + motivo + ")");
        pedidos.actualizarEstado(pedidoId, nuevo.get());
        pedidos.agregarHistorial(pedidoId, nuevo.get(), eventId, detalle);
        log.info("[SAGA] pedidoId={} {} -> {} por {} eventId={}", pedidoId, pedido.estado(), nuevo.get(), tipo, eventId);
    }
}

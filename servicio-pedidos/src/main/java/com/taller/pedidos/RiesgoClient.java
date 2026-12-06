package com.taller.pedidos;

import java.math.BigDecimal;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

/** Cliente REST del servicio Python. Finalidad: evaluar el RIESGO del cliente y del monto antes de crear el pedido. */
@Component
public class RiesgoClient {

    public record Resultado(boolean aprobado, String motivo, int puntaje) {}

    public static class NoDisponible extends RuntimeException {
        public NoDisponible(String mensaje, Throwable causa) {
            super(mensaje, causa);
        }
    }

    private static final Logger log = LoggerFactory.getLogger(RiesgoClient.class);

    private final RestTemplate rest;
    private final String baseUrl;

    public RiesgoClient(RestTemplate rest, @Value("${app.pagos.base-url}") String baseUrl) {
        this.rest = rest;
        this.baseUrl = baseUrl;
    }

    public Resultado evaluar(String clienteId, BigDecimal monto) {
        try {
            Resultado r = rest.postForObject(baseUrl + "/riesgo/evaluar",
                    Map.of("clienteId", clienteId, "monto", monto.toPlainString()), Resultado.class);
            if (r == null) {
                throw new NoDisponible("servicio-pagos devolvio una respuesta vacia", null);
            }
            log.info("[REST] POST /riesgo/evaluar cliente={} monto={} -> aprobado={} puntaje={} motivo={}",
                    clienteId, monto, r.aprobado(), r.puntaje(), r.motivo());
            return r;
        } catch (ResourceAccessException | HttpServerErrorException e) {
            log.warn("[REST] servicio-pagos no disponible: {}", e.getMessage());
            throw new NoDisponible("servicio-pagos no disponible", e);
        }
    }
}

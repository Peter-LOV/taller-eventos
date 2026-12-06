package com.taller.pedidos;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Control de mensajes procesados: base de la idempotencia del consumidor. */
@Repository
public class ProcesadosRepository {

    private final JdbcClient jdbc;

    public ProcesadosRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** @return true si es la PRIMERA vez que se ve el eventId; false si ya estaba registrado (duplicado). */
    public boolean registrar(UUID eventId, String tipo, UUID correlationId, String payloadJson) {
        int filas = jdbc.sql("INSERT INTO mensajes_procesados (event_id, tipo, correlation_id, payload) "
                        + "VALUES (:id, :t, :c, CAST(:p AS jsonb)) ON CONFLICT (event_id) DO NOTHING")
                .param("id", eventId).param("t", tipo).param("c", correlationId).param("p", payloadJson)
                .update();
        return filas == 1;
    }
}

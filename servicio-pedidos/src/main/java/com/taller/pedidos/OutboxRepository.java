package com.taller.pedidos;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class OutboxRepository {

    public record OutboxEvento(UUID id, String routingKey, UUID correlationId, String payload) {}

    private final JdbcClient jdbc;

    public OutboxRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Debe llamarse DENTRO de la misma transaccion que el cambio de negocio. */
    public void insertar(UUID id, String tipo, String routingKey, UUID correlationId, String payloadJson) {
        jdbc.sql("INSERT INTO outbox (id, tipo, routing_key, correlation_id, payload) "
                        + "VALUES (:id, :t, :rk, :c, CAST(:p AS jsonb))")
                .param("id", id).param("t", tipo).param("rk", routingKey).param("c", correlationId)
                .param("p", payloadJson).update();
    }

    /** Pendientes con bloqueo (SKIP LOCKED): varios despachadores no se pisan. */
    public List<OutboxEvento> pendientes(int limite) {
        return jdbc.sql("SELECT id, routing_key, correlation_id, CAST(payload AS text) AS payload "
                        + "FROM outbox WHERE enviado_en IS NULL ORDER BY creado_en LIMIT :n FOR UPDATE SKIP LOCKED")
                .param("n", limite)
                .query((rs, i) -> new OutboxEvento(rs.getObject("id", UUID.class), rs.getString("routing_key"),
                        rs.getObject("correlation_id", UUID.class), rs.getString("payload")))
                .list();
    }

    public void marcarEnviado(UUID id) {
        jdbc.sql("UPDATE outbox SET enviado_en = now(), intentos = intentos + 1, ultimo_error = NULL WHERE id = :id")
                .param("id", id).update();
    }

    public void registrarFallo(UUID id, String error) {
        jdbc.sql("UPDATE outbox SET intentos = intentos + 1, ultimo_error = :e WHERE id = :id")
                .param("e", error).param("id", id).update();
    }

    public List<Map<String, Object>> listar(boolean soloPendientes) {
        String filtro = soloPendientes ? "WHERE enviado_en IS NULL " : "";
        return jdbc.sql("SELECT id, tipo, routing_key, correlation_id, creado_en, enviado_en, intentos, ultimo_error "
                        + "FROM outbox " + filtro + "ORDER BY creado_en DESC LIMIT 50")
                .query().listOfRows();
    }
}

package com.taller.pedidos;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class PedidoRepository {

    private static final String COLUMNAS =
            "id, cliente_id, producto_id, cantidad, precio_unitario, total, medio_pago, estado, creado_en, actualizado_en";

    private static final RowMapper<Pedido> MAPPER = (rs, i) -> new Pedido(
            rs.getObject("id", UUID.class), rs.getString("cliente_id"), rs.getLong("producto_id"),
            rs.getInt("cantidad"), rs.getBigDecimal("precio_unitario"), rs.getBigDecimal("total"),
            rs.getString("medio_pago"), rs.getString("estado"),
            rs.getObject("creado_en", java.time.OffsetDateTime.class),
            rs.getObject("actualizado_en", java.time.OffsetDateTime.class));

    private static final RowMapper<Historial> HISTORIAL = (rs, i) -> new Historial(
            rs.getString("estado"), rs.getObject("evento_id", UUID.class), rs.getString("detalle"),
            rs.getObject("fecha", java.time.OffsetDateTime.class));

    private final JdbcClient jdbc;

    public PedidoRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insertar(Pedido p) {
        jdbc.sql("INSERT INTO pedidos (id, cliente_id, producto_id, cantidad, precio_unitario, total, medio_pago, estado) "
                        + "VALUES (:id, :cli, :prod, :cant, :pu, :tot, :mp, :est)")
                .param("id", p.id()).param("cli", p.clienteId()).param("prod", p.productoId())
                .param("cant", p.cantidad()).param("pu", p.precioUnitario()).param("tot", p.total())
                .param("mp", p.medioPago()).param("est", p.estado())
                .update();
    }

    public Optional<Pedido> buscar(UUID id) {
        return jdbc.sql("SELECT " + COLUMNAS + " FROM pedidos WHERE id = :id").param("id", id).query(MAPPER).optional();
    }

    /** Bloquea la fila durante la transaccion de la Saga (evita transiciones concurrentes sobre el mismo pedido). */
    public Optional<Pedido> buscarParaActualizar(UUID id) {
        return jdbc.sql("SELECT " + COLUMNAS + " FROM pedidos WHERE id = :id FOR UPDATE").param("id", id)
                .query(MAPPER).optional();
    }

    public List<Pedido> ultimos(int limite) {
        return jdbc.sql("SELECT " + COLUMNAS + " FROM pedidos ORDER BY creado_en DESC LIMIT :n")
                .param("n", limite).query(MAPPER).list();
    }

    public long contar() {
        return jdbc.sql("SELECT count(*) FROM pedidos").query(Long.class).single();
    }

    public void actualizarEstado(UUID id, String estado) {
        jdbc.sql("UPDATE pedidos SET estado = :e, actualizado_en = now() WHERE id = :id")
                .param("e", estado).param("id", id).update();
    }

    public void agregarHistorial(UUID pedidoId, String estado, UUID eventoId, String detalle) {
        jdbc.sql("INSERT INTO saga_historial (pedido_id, estado, evento_id, detalle) VALUES (:p, :e, :ev, :d)")
                .param("p", pedidoId).param("e", estado).param("ev", eventoId).param("d", detalle).update();
    }

    public List<Historial> historial(UUID pedidoId) {
        return jdbc.sql("SELECT estado, evento_id, detalle, fecha FROM saga_historial WHERE pedido_id = :p ORDER BY id")
                .param("p", pedidoId).query(HISTORIAL).list();
    }
}

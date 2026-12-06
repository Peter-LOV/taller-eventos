package com.taller.pedidos;

/** Constantes del contrato de eventos (ver docs/CONTRATOS.md). */
public final class Eventos {
    private Eventos() {}

    public static final String EXCHANGE = "tienda.eventos";
    public static final String COLA_SAGA = "pedidos.saga";

    public static final String TIPO_PEDIDO_CREADO = "PedidoCreado";
    public static final String RK_PEDIDO_CREADO = "pedido.creado";
}

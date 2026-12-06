package com.taller.pedidos;

import java.util.Set;

/** Estados de la Saga del pedido. Finales: CONFIRMADO (exito), RECHAZADO (fallo) y CANCELADO (compensado). */
public final class Estados {
    private Estados() {}

    public static final String CREADO = "CREADO";
    public static final String INVENTARIO_RESERVADO = "INVENTARIO_RESERVADO";
    public static final String PAGO_RECHAZADO = "PAGO_RECHAZADO";   // intermedio: compensacion en curso
    public static final String CONFIRMADO = "CONFIRMADO";
    public static final String RECHAZADO = "RECHAZADO";
    public static final String CANCELADO = "CANCELADO";

    public static final Set<String> FINALES = Set.of(CONFIRMADO, RECHAZADO, CANCELADO);
}

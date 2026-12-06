package com.taller.pedidos;

import java.util.Optional;
import java.util.Set;

/**
 * Maquina de estados de la Saga (coreografia). Una transicion no permitida se IGNORA (no es un error):
 * protege el estado frente a eventos tardios o fuera de orden.
 *
 *   CREADO --InventarioReservado--> INVENTARIO_RESERVADO --PagoAprobado--> CONFIRMADO            (exito)
 *   CREADO --InventarioInsuficiente--> RECHAZADO                                                  (fallo)
 *   (CREADO|INVENTARIO_RESERVADO) --PagoRechazado--> PAGO_RECHAZADO --InventarioLiberado--> CANCELADO (compensacion)
 */
public final class Transiciones {

    private Transiciones() {}

    public static Optional<String> siguiente(String estado, String tipoEvento) {
        return switch (tipoEvento) {
            case "InventarioReservado" -> si(estado, Set.of(Estados.CREADO), Estados.INVENTARIO_RESERVADO);
            case "InventarioInsuficiente" -> si(estado, Set.of(Estados.CREADO), Estados.RECHAZADO);
            case "PagoAprobado" -> si(estado, Set.of(Estados.CREADO, Estados.INVENTARIO_RESERVADO), Estados.CONFIRMADO);
            case "PagoRechazado" -> si(estado, Set.of(Estados.CREADO, Estados.INVENTARIO_RESERVADO), Estados.PAGO_RECHAZADO);
            case "InventarioLiberado" -> si(estado,
                    Set.of(Estados.CREADO, Estados.INVENTARIO_RESERVADO, Estados.PAGO_RECHAZADO), Estados.CANCELADO);
            default -> Optional.empty();
        };
    }

    private static Optional<String> si(String estado, Set<String> permitidos, String destino) {
        return permitidos.contains(estado) ? Optional.of(destino) : Optional.empty();
    }
}

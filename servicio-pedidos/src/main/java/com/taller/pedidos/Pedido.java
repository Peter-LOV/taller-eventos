package com.taller.pedidos;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

public record Pedido(UUID id, String clienteId, Long productoId, Integer cantidad, BigDecimal precioUnitario,
                     BigDecimal total, String medioPago, String estado,
                     OffsetDateTime creadoEn, OffsetDateTime actualizadoEn) {}

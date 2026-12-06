package com.taller.pedidos;

import java.time.OffsetDateTime;
import java.util.UUID;

public record Historial(String estado, UUID eventoId, String detalle, OffsetDateTime fecha) {}

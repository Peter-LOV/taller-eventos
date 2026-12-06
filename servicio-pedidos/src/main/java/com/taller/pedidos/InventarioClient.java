package com.taller.pedidos;

import com.taller.pedidos.grpc.InventarioGrpc;
import com.taller.pedidos.grpc.VerificarRequest;
import com.taller.pedidos.grpc.VerificarResponse;
import io.grpc.ManagedChannel;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Cliente gRPC (unary) del servicio Go. Finalidad: VALIDAR existencia, disponibilidad y precio antes de crear el pedido.
 * Cada llamada lleva un DEADLINE; si Go no responde se lanza NoDisponible (nunca se devuelve un exito falso).
 */
@Component
public class InventarioClient {

    public static class NoDisponible extends RuntimeException {
        public NoDisponible(String mensaje, Throwable causa) {
            super(mensaje, causa);
        }
    }

    private static final Logger log = LoggerFactory.getLogger(InventarioClient.class);

    private final ManagedChannel channel;
    private final InventarioGrpc.InventarioBlockingStub stub;
    private final long deadlineMs;

    public InventarioClient(ManagedChannel channel, @Value("${app.grpc.deadline-ms:2000}") long deadlineMs) {
        this.channel = channel;
        this.stub = InventarioGrpc.newBlockingStub(channel);
        this.deadlineMs = deadlineMs;
    }

    public VerificarResponse verificar(long productoId, int cantidad) {
        long t0 = System.nanoTime();
        try {
            VerificarResponse r = stub.withDeadlineAfter(deadlineMs, TimeUnit.MILLISECONDS)
                    .verificarDisponibilidad(VerificarRequest.newBuilder()
                            .setProductoId(productoId).setCantidad(cantidad).build());
            log.info("[gRPC] VerificarDisponibilidad producto={} cantidad={} -> existe={} disponible={} stock={} precio={} ({} ms)",
                    productoId, cantidad, r.getExiste(), r.getDisponible(), r.getStockActual(),
                    r.getPrecioUnitario(), (System.nanoTime() - t0) / 1_000_000);
            return r;
        } catch (StatusRuntimeException e) {
            long ms = (System.nanoTime() - t0) / 1_000_000;
            Status.Code codigo = e.getStatus().getCode();
            if (codigo == Status.Code.UNAVAILABLE || codigo == Status.Code.DEADLINE_EXCEEDED) {
                channel.resetConnectBackoff(); // el siguiente intento reconecta de inmediato cuando Go vuelva
                log.warn("[gRPC] servicio-inventario no disponible ({}) tras {} ms", codigo, ms);
                throw new NoDisponible("servicio-inventario no disponible (" + codigo + ")", e);
            }
            throw new IllegalStateException("error gRPC: " + e.getStatus(), e);
        }
    }
}

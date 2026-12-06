package com.taller.pedidos;

import com.taller.pedidos.EventoFactory.Evento;
import com.taller.pedidos.grpc.VerificarResponse;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Inicio de la Saga. Pasos SINCRONOS (fallan rapido, sin dejar estado): gRPC a Go y REST a Python.
 * Despues, UNA transaccion local guarda el pedido, su historial y el evento PedidoCreado en el outbox.
 */
@Service
public class PedidoService {

    public static class ProductoInexistente extends RuntimeException {
        public ProductoInexistente(long id) {
            super("El producto " + id + " no existe");
        }
    }

    public static class StockInsuficiente extends RuntimeException {
        public StockInsuficiente(long id, int stock, int pedido) {
            super("Stock insuficiente para el producto " + id + " (disponible " + stock + ", solicitado " + pedido + ")");
        }
    }

    public static class RiesgoRechazado extends RuntimeException {
        public RiesgoRechazado(String motivo) {
            super("Pedido rechazado por riesgo: " + motivo);
        }
    }

    public static class PedidoNoEncontrado extends RuntimeException {
        public PedidoNoEncontrado(UUID id) {
            super("El pedido " + id + " no existe");
        }
    }

    public record Creado(Pedido pedido, VerificarResponse verificacion) {}

    private static final Logger log = LoggerFactory.getLogger(PedidoService.class);

    private final InventarioClient inventario;
    private final RiesgoClient riesgo;
    private final PedidoRepository pedidos;
    private final OutboxRepository outbox;
    private final EventoFactory eventos;
    private final TransactionTemplate tx;

    public PedidoService(InventarioClient inventario, RiesgoClient riesgo, PedidoRepository pedidos,
                         OutboxRepository outbox, EventoFactory eventos, PlatformTransactionManager tm) {
        this.inventario = inventario;
        this.riesgo = riesgo;
        this.pedidos = pedidos;
        this.outbox = outbox;
        this.eventos = eventos;
        this.tx = new TransactionTemplate(tm);
    }

    public Creado crear(String clienteId, long productoId, int cantidad, String medioPago) {
        // Paso sincrono 1 (gRPC -> Go): existencia, disponibilidad y precio
        VerificarResponse v = inventario.verificar(productoId, cantidad);
        if (!v.getExiste()) {
            throw new ProductoInexistente(productoId);
        }
        if (!v.getDisponible()) {
            throw new StockInsuficiente(productoId, v.getStockActual(), cantidad);
        }
        BigDecimal precio = new BigDecimal(v.getPrecioUnitario());
        BigDecimal total = precio.multiply(BigDecimal.valueOf(cantidad)).setScale(2, RoundingMode.HALF_UP);

        // Paso sincrono 2 (REST -> Python): evaluacion de riesgo
        RiesgoClient.Resultado evaluacion = riesgo.evaluar(clienteId, total);
        if (!evaluacion.aprobado()) {
            throw new RiesgoRechazado(evaluacion.motivo());
        }

        // Transaccion local: pedido + historial + evento en el outbox (atomico)
        Pedido nuevo = new Pedido(UUID.randomUUID(), clienteId, productoId, cantidad, precio, total, medioPago,
                Estados.CREADO, null, null);
        Evento evento = eventos.pedidoCreado(nuevo);
        tx.executeWithoutResult(status -> {
            pedidos.insertar(nuevo);
            pedidos.agregarHistorial(nuevo.id(), Estados.CREADO, null, "pedido creado; PedidoCreado guardado en el outbox");
            outbox.insertar(evento.id(), evento.tipo(), evento.routingKey(), evento.correlationId(), evento.json());
        });
        log.info("[PEDIDO] creado pedidoId={} estado=CREADO total={} outbox eventId={}", nuevo.id(), total, evento.id());
        return new Creado(pedidos.buscar(nuevo.id()).orElseThrow(), v);
    }

    public Pedido obtener(UUID id) {
        return pedidos.buscar(id).orElseThrow(() -> new PedidoNoEncontrado(id));
    }
}

package com.taller.pedidos;

import com.taller.pedidos.PedidoService.Creado;
import com.taller.pedidos.grpc.VerificarResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/pedidos")
public class PedidoController {

    public record CrearPedidoRequest(@NotBlank String clienteId, @Positive long productoId, @Positive int cantidad,
                                     @NotBlank String medioPago) {}

    public record VerificacionGrpc(boolean disponible, int stockActual, String precioUnitario, String nombre) {}

    public record RespuestaCreado(UUID pedidoId, String estado, BigDecimal total, VerificacionGrpc verificacionGrpc,
                                  String mensaje) {}

    private final PedidoService servicio;
    private final PedidoRepository pedidos;
    private final OutboxRepository outbox;
    private final String instancia;

    public PedidoController(PedidoService servicio, PedidoRepository pedidos, OutboxRepository outbox,
                            @Value("${app.instance-id:local}") String instancia) {
        this.servicio = servicio;
        this.pedidos = pedidos;
        this.outbox = outbox;
        this.instancia = instancia;
    }

    @GetMapping("/info")
    public Map<String, String> info() {
        return Map.of("servicio", "servicio-pedidos", "instancia", instancia);
    }

    /** Inicia la Saga. Responde 201 con estado CREADO: la confirmacion ocurre de forma asincrona. */
    @PostMapping
    public ResponseEntity<RespuestaCreado> crear(@Valid @RequestBody CrearPedidoRequest req) {
        Creado c = servicio.crear(req.clienteId(), req.productoId(), req.cantidad(), req.medioPago());
        VerificarResponse v = c.verificacion();
        RespuestaCreado cuerpo = new RespuestaCreado(c.pedido().id(), c.pedido().estado(), c.pedido().total(),
                new VerificacionGrpc(v.getDisponible(), v.getStockActual(), v.getPrecioUnitario(), v.getNombre()),
                "Pedido creado; la Saga continua de forma asincrona. Consulte /pedidos/" + c.pedido().id() + "/saga");
        return ResponseEntity.status(HttpStatus.CREATED).body(cuerpo);
    }

    @GetMapping("/{id}")
    public Pedido obtener(@PathVariable UUID id) {
        return servicio.obtener(id);
    }

    /** Estado actual y recorrido completo de la Saga (estados intermedios, exito, fallo o compensacion). */
    @GetMapping("/{id}/saga")
    public Map<String, Object> saga(@PathVariable UUID id) {
        Pedido p = servicio.obtener(id);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("pedidoId", p.id());
        r.put("estadoActual", p.estado());
        r.put("estadoFinal", Estados.FINALES.contains(p.estado()));
        r.put("historial", pedidos.historial(id));
        return r;
    }

    @GetMapping
    public Map<String, Object> listar() {
        List<Pedido> ultimos = pedidos.ultimos(50);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("total", pedidos.contar());
        r.put("ultimos", ultimos);
        return r;
    }

    /** Evidencia de la prueba de caida del broker (P08): eventos pendientes y enviados del outbox. */
    @GetMapping("/admin/outbox")
    public Map<String, Object> outbox(@RequestParam(defaultValue = "false") boolean soloPendientes) {
        List<Map<String, Object>> filas = outbox.listar(soloPendientes);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("cantidad", filas.size());
        r.put("eventos", filas);
        return r;
    }
}

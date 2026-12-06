package com.taller.pedidos;

import com.taller.pedidos.PedidoService.PedidoNoEncontrado;
import com.taller.pedidos.PedidoService.ProductoInexistente;
import com.taller.pedidos.PedidoService.RiesgoRechazado;
import com.taller.pedidos.PedidoService.StockInsuficiente;
import java.util.Map;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ManejadorErrores {

    private static ResponseEntity<Map<String, String>> responder(HttpStatus estado, String error) {
        return ResponseEntity.status(estado).body(Map.of("error", error));
    }

    @ExceptionHandler({ProductoInexistente.class, PedidoNoEncontrado.class})
    public ResponseEntity<Map<String, String>> noEncontrado(RuntimeException e) {
        return responder(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(StockInsuficiente.class)
    public ResponseEntity<Map<String, String>> sinStock(StockInsuficiente e) {
        return responder(HttpStatus.CONFLICT, e.getMessage());
    }

    @ExceptionHandler(RiesgoRechazado.class)
    public ResponseEntity<Map<String, String>> riesgo(RiesgoRechazado e) {
        return responder(HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage());
    }

    /** Go o Python caidos: no se crea el pedido ni queda estado a medias. */
    @ExceptionHandler({InventarioClient.NoDisponible.class, RiesgoClient.NoDisponible.class})
    public ResponseEntity<Map<String, String>> dependenciaCaida(RuntimeException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of(
                "error", e.getMessage(), "accion", "El pedido NO fue creado; reintente cuando el servicio se recupere"));
    }

    @ExceptionHandler(DataAccessResourceFailureException.class)
    public ResponseEntity<Map<String, String>> bdCaida(DataAccessResourceFailureException e) {
        return responder(HttpStatus.SERVICE_UNAVAILABLE, "Base de datos no disponible");
    }
}

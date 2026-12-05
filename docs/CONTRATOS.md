# Contratos del sistema

Este documento es la **fuente de verdad** de las comunicaciones. Los tres servicios (Java, Python y Go) se implementan contra él.
El contrato gRPC vive en [`proto/inventario.proto`](../proto/inventario.proto).

## 1. Qué es síncrono y qué es asíncrono (y por qué)

| Comunicación | Protocolo | Tipo | Justificación |
|---|---|---|---|
| Cliente → Gateway → Java | REST | Síncrona | El cliente necesita una respuesta inmediata (aceptado/rechazado) |
| Java → Go: verificar disponibilidad y precio | **gRPC** (unary, deadline 2 s) | Síncrona | Es una *consulta* que decide si se crea el pedido; necesita respuesta ya y es de baja latencia |
| Java → Python: evaluar riesgo | **REST** | Síncrona | Decisión previa a crear el pedido; falla rápido sin dejar estado |
| Reservar stock, cobrar, compensar, confirmar | **RabbitMQ** (eventos) | Asíncrona | Pasos de la Saga que pueden tardar o fallar; deben sobrevivir a caídas y desacoplar a los servicios |

> No todo es evento: validar antes de crear es síncrono; ejecutar y compensar el proceso es asíncrono.

## 2. Propiedad de los datos

| Servicio | Lenguaje | Esquema PostgreSQL | Es autoridad de |
|---|---|---|---|
| `servicio-pedidos` | Java | `pedidos` | Pedido, estado de la Saga, historial; coordina el proceso |
| `servicio-pagos` | Python | `pagos` | Pagos y evaluación de riesgo |
| `servicio-inventario` | Go | `inventario` | Productos, stock y reservas |

Cada servicio usa **su propio rol** (`pedidos_user`, `pagos_user`, `inventario_user`) sin permisos sobre el esquema ajeno. Cada uno
tiene además sus tablas `outbox` y `mensajes_procesados`.

## 3. Contratos REST

### servicio-pedidos (Java) — vía Gateway: `/api/pedidos/...`
| Método y ruta | Descripción | Respuestas |
|---|---|---|
| `POST /pedidos` `{clienteId, productoId, cantidad, medioPago}` | Inicia la Saga | `201` creado (estado `CREADO`) · `404` producto inexistente · `409` sin stock · `422` rechazado por riesgo · `503` Go o Python no disponibles |
| `GET /pedidos/{id}` | Pedido y estado actual | `200` · `404` |
| `GET /pedidos/{id}/saga` | Estado actual y **historial** de la Saga | `200` · `404` |
| `GET /pedidos` | Últimos 50 pedidos y total | `200` |
| `GET /pedidos/admin/outbox?soloPendientes=true` | Estado del outbox (evidencia P08) | `200` |

`medioPago`: `TARJETA_OK` (se aprueba) o `TARJETA_RECHAZADA` (se rechaza; sirve para forzar la compensación).

### servicio-pagos (Python) — vía Gateway: `/api/pagos/...` y `/api/riesgo/...`
| Método y ruta | Descripción |
|---|---|
| `POST /riesgo/evaluar` `{clienteId, monto:"1799.80"}` → `{aprobado, motivo, puntaje}` | **La usa Java** antes de crear el pedido. Rechaza clientes `bloqueado*` y montos > 5000 |
| `GET /pagos/{pedidoId}` | Pagos del pedido (`cantidad` debe ser 0 o 1) |
| `GET /pagos` | Últimos pagos |
| `GET /admin/eventos-procesados?tipo=...&limite=n` | Eventos ya procesados (evidencia de idempotencia) |
| `GET/POST /admin/fallo` `{tipo:"transitorio"\|"permanente", restantes:n}` | Inyección de fallos del consumidor (P05) — solo en el puerto directo, no por el Gateway |

### servicio-inventario (Go) — vía Gateway: `/api/inventario/...` (solo consulta)
`GET /inventario/productos` · `GET /inventario/stock/{id}` · `GET /inventario/reservas/{pedidoId}` · `GET /health`

## 4. Contrato gRPC

Archivo `proto/inventario.proto`, paquete `inventario.v1`:

```proto
service Inventario {
  rpc VerificarDisponibilidad (VerificarRequest) returns (VerificarResponse);   // unary
}
```
`VerificarRequest{producto_id, cantidad}` → `VerificarResponse{existe, disponible, stock_actual, precio_unitario, nombre, mensaje}`.
No modifica estado. Cliente Java: *deadline* de 2 s; ante `UNAVAILABLE`/`DEADLINE_EXCEEDED` el pedido **no** se crea (HTTP 503).

## 5. Eventos (RabbitMQ)

### Sobre estándar (todos los eventos, JSON)
```json
{
  "eventId": "uuid (identifica el evento; base de la idempotencia)",
  "tipo": "PedidoCreado",
  "correlationId": "uuid del pedido (identifica el proceso de punta a punta)",
  "ocurridoEn": "2026-12-01T15:04:05Z",
  "origen": "servicio-pedidos",
  "datos": { }
}
```
Los importes viajan como **texto** con 2 decimales (`"1799.80"`). Los mensajes son **persistentes** y `content_type=application/json`.

### Catálogo de eventos
| Tipo | Routing key | Productor | Consumidores | `datos` |
|---|---|---|---|---|
| `PedidoCreado` | `pedido.creado` | Java | Go | `pedidoId, clienteId, productoId, cantidad, total, medioPago` |
| `InventarioReservado` | `inventario.reservado` | Go | Python, Java | `pedidoId, clienteId, productoId, cantidad, total, medioPago` |
| `InventarioInsuficiente` | `inventario.insuficiente` | Go | Java | `pedidoId, productoId, cantidad, motivo` |
| `PagoAprobado` | `pago.aprobado` | Python | Java | `pedidoId, pagoId, monto` |
| `PagoRechazado` | `pago.rechazado` | Python | Go, Java | `pedidoId, productoId, cantidad, monto, motivo` |
| `InventarioLiberado` | `inventario.liberado` | Go | Java | `pedidoId, productoId, cantidad` |

### Topología (vhost `eventos`, creada por el contenedor `rabbit-init`)
- Exchange `tienda.eventos` (**topic**, durable) y exchange `tienda.dlx` (**direct**, durable) para mensajes muertos.
- Cada cola es durable y tiene una DLQ `<cola>.dlq` (dead-letter hacia `tienda.dlx` con routing key `<cola>.dlq`).

| Cola | Consumidor | Bindings (routing keys) | Finalidad |
|---|---|---|---|
| `inventario.pedido-creado` | Go | `pedido.creado` | Reservar stock |
| `inventario.pago-rechazado` | Go | `pago.rechazado` | **Compensar**: liberar la reserva |
| `pagos.inventario-reservado` | Python | `inventario.reservado` | Procesar el pago |
| `pedidos.saga` | Java | `inventario.reservado`, `inventario.insuficiente`, `inventario.liberado`, `pago.aprobado`, `pago.rechazado` | Avanzar el estado de la Saga |

## 6. Saga (coreografía)

```
CREADO ──InventarioReservado──▶ INVENTARIO_RESERVADO ──PagoAprobado──▶ CONFIRMADO            (éxito)
CREADO ──InventarioInsuficiente──▶ RECHAZADO                                                  (fallo)
(CREADO | INVENTARIO_RESERVADO) ──PagoRechazado──▶ PAGO_RECHAZADO ──InventarioLiberado──▶ CANCELADO   (compensación)
```
Pasos: **(1)** Java crea el pedido · **(2)** Go reserva el stock · **(3)** Python procesa el pago. **Compensación:** si el pago falla, Go
libera la reserva (cambia `reservas.estado` a `LIBERADA` y devuelve el stock). Una transición no permitida se ignora (protege frente a eventos tardíos).

## 7. Semántica de mensajería (igual en los tres servicios)

| Aspecto | Regla |
|---|---|
| Entrega | **Al menos una vez** (puede haber duplicados) |
| Idempotencia | Cada consumidor registra el `eventId` en `mensajes_procesados` **en la misma transacción** que el efecto; un duplicado se descarta |
| ACK | Solo **después** de confirmar el efecto en la base de datos |
| Reintentos | Error transitorio: hasta **3 intentos**, espera exponencial (1 s, 2 s) |
| DLQ | Error permanente (mensaje inválido) o intentos agotados → `NACK` **sin reencolar** → `<cola>.dlq` (sin bucles infinitos) |
| Outbox | El evento se guarda en la tabla `outbox` en la **misma transacción** que el cambio; un despachador publica con **confirmación del broker** y marca `enviado_en` después |
| Caída entre publicar y marcar | El evento se reenvía al reiniciar (duplicado con el mismo `eventId`); los consumidores lo descartan |

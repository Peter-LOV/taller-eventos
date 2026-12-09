# Sistema distribuido orientado a eventos: Java + Python + Go

Evolución del proyecto anterior (tienda en línea). Un **pedido** es un proceso distribuido de tres pasos (crear pedido → reservar
inventario → procesar pago) coordinado como una **Saga por coreografía** sobre **RabbitMQ**, con **Transactional Outbox**,
**idempotencia**, reintentos limitados, **DLQ**, comunicación **REST** (Java → Python) y **gRPC** (Java → Go).

- **Equipo:** <!-- Peter Leonardo Orrala Villon, Skay Gisell Alvarado Rodriguez, Amy Damaris Tomala Silvestre, Ismael Jarek Anchundia Catuto -->
- **Video demostrativo:** <!-- https://drive.google.com/file/d/14RnaFz4_G2Vq8RIHbXopuGU7HTkBeci1/view?usp=sharing -->

## 1. Arquitectura

```mermaid
flowchart LR
    C[Cliente HTTP] -->|":8090 REST"| GW["API Gateway<br/>Spring Cloud Gateway"]
    GW <-.->|descubrimiento| EU[(Eureka)]
    GW -->|"lb://servicio-pedidos"| JV["servicio-pedidos<br/>Java · Spring Boot<br/>Saga + Outbox"]
    GW -->|"DNS Compose"| PYAPI["pagos-api<br/>Python · FastAPI"]
    GW -->|"DNS Compose"| GO["servicio-inventario<br/>Go"]
    JV -->|"REST: evaluar riesgo"| PYAPI
    JV ==>|"gRPC: verificar disponibilidad"| GO
    JV -->|"outbox: PedidoCreado"| MQ{{"RabbitMQ<br/>tienda.eventos (topic)"}}
    MQ -->|"pedido.creado · pago.rechazado"| GO
    GO -->|"outbox: inventario.*"| MQ
    MQ -->|"inventario.reservado"| PYW["pagos-worker<br/>Python"]
    PYW -->|"outbox: pago.*"| MQ
    MQ -->|"inventario.* · pago.*"| JV
    MQ -. "mensajes fallidos" .-> DLQ[("DLQ por cola")]
    JV --- DBJ[("schema pedidos")]
    PYAPI --- DBP[("schema pagos")]
    PYW --- DBP
    GO --- DBI[("schema inventario")]
```

| Componente | Contenedor | Puerto host | Responsabilidad |
|---|---|---|---|
| API Gateway | `gateway` | 8090 | Único punto de entrada HTTP. Java por Eureka (`lb://`); Python y Go por nombre de servicio de Compose |
| Eureka | `eureka` | 8762 | Descubrimiento de los servicios Java |
| **Servicio A · Java** | `pedidos` | 8093 | Pedido, estado de la Saga, outbox; cliente gRPC (Go) y REST (Python) |
| **Servicio B · Python** | `pagos-api`, `pagos-worker` | 8100 | API REST de riesgo y pagos; consumidor de `InventarioReservado`; outbox |
| **Servicio C · Go** | `inventario` | 8101 (HTTP) · 9090 (gRPC) | Stock y reservas; servidor gRPC; consumidor (reserva y **compensación**); outbox |
| RabbitMQ | `rabbitmq` | 5672 · 15672 (consola) | Broker; vhost `eventos` |
| PostgreSQL | `postgres` | 5440 | Un esquema y un rol por servicio |

Detalle completo de endpoints, eventos, colas y Saga en [`docs/CONTRATOS.md`](docs/CONTRATOS.md).

## 2. El proceso de negocio y su Saga

1. **Java** valida de forma síncrona: gRPC a Go (existencia, stock, precio) y REST a Python (riesgo). Si algo falla responde 404/409/422/503 **sin dejar estado**.
2. En **una transacción local** guarda el pedido (`CREADO`), su historial y el evento `PedidoCreado` en el **outbox**.
3. **Go** consume `PedidoCreado`, reserva el stock y publica `InventarioReservado` (o `InventarioInsuficiente` → pedido `RECHAZADO`).
4. **Python** consume `InventarioReservado`, decide el cobro (simulado) y publica `PagoAprobado` (→ `CONFIRMADO`) o `PagoRechazado`.
5. **Compensación:** ante `PagoRechazado`, **Go libera la reserva** (cambio persistente en `reservas` y devuelve el stock) y publica `InventarioLiberado` → pedido `CANCELADO`.

**¿Por qué coreografía y no orquestación?** Son solo tres pasos lineales con una única compensación; cada servicio reacciona a eventos sin
un coordinador central que sea punto único de fallo ni deba conocer a todos. Java *observa* la Saga (consume todos los eventos) y mantiene
el estado consultable en `GET /pedidos/{id}/saga`. El costo: el flujo está repartido entre servicios; por eso se documenta en `CONTRATOS.md` y se traza todo con el `correlationId`.

## 3. Garantías y límites (honestidad técnica)

| Mecanismo | Qué garantiza | Qué NO garantiza |
|---|---|---|
| Outbox + confirmaciones | Un cambio de negocio **nunca pierde** su evento, aunque el broker o el proceso caigan | No es "exactamente una vez": si se publica y el proceso cae antes de marcar `enviado_en`, el evento se **reenvía** (duplicado) |
| Idempotencia por `eventId` | Un duplicado **no repite el efecto** (pago, reserva, transición) | Requiere que el `eventId` se conserve; un evento *distinto* para el mismo pedido se controla con una barrera adicional (reserva única por pedido, pago único por pedido) |
| ACK tras el efecto | Un mensaje no se pierde si el consumidor cae a mitad | Puede reprocesarse (por eso la idempotencia) |
| Reintentos + DLQ | 3 intentos con espera exponencial; luego DLQ sin bucles | La DLQ **no se reprocesa sola**: requiere intervención (ver sección 6) |
| Deadline gRPC (2 s) | Si Go cae no se devuelve un éxito falso (HTTP 503) | Hay una ventana de latencia de hasta 2 s |
| Consistencia eventual | Los estados convergen cuando los servicios vuelven | Entre pasos, el estado es intermedio (`CREADO`, `INVENTARIO_RESERVADO`...) |
| Concurrencia de stock | La reserva es un `UPDATE` atómico condicional | La verificación gRPC y la reserva son momentos distintos: un pedido verificado puede terminar `RECHAZADO` si otro consumió el stock (la Saga lo maneja) |

## 4. Requisitos y ejecución

Docker Desktop (Compose v2) con **≥ 6 GB de RAM**, puertos libres (ver `.env.example`) y PowerShell 5.1+ para los scripts. Java, Maven, Go y Python **no** son necesarios: todo se compila en Docker.

```powershell
copy .env.example .env          # Linux/macOS: cp .env.example .env  (cambie las contraseñas)
docker compose up -d --build    # la primera vez tarda 10-25 min (Maven, Go y pip)
docker compose ps               # todos "healthy"/"running"; rabbit-init termina en "Exited (0)"
```

Verificación rápida:
```powershell
Invoke-RestMethod -Method Post -Uri http://localhost:8090/api/pedidos -ContentType application/json -Body '{"clienteId":"cli-001","productoId":1,"cantidad":2,"medioPago":"TARJETA_OK"}'
# copie el pedidoId y consulte:  http://localhost:8090/api/pedidos/<pedidoId>/saga   (debe terminar en CONFIRMADO)
```
Consolas: Eureka <http://localhost:8762> · RabbitMQ <http://localhost:15672> (usuario y contraseña de `.env`, vhost `eventos`).

### Operación
| Acción | Comando |
|---|---|
| Iniciar / detener | `docker compose up -d` / `docker compose down` (conserva datos) |
| Reinicio total (borra datos y colas) | `docker compose down -v` |
| Logs de un servicio | `docker compose logs -f pagos-worker` |
| Colas y mensajes | consola RabbitMQ → *Queues*, o `docker compose exec rabbitmq rabbitmqctl list_queues -p eventos name messages_ready consumers` |
| Inspeccionar gRPC | ver sección 5 (`grpcurl` por Docker) |

## 5. Pruebas experimentales P01–P10

Con el sistema levantado, desde la raíz del repositorio:

| Prueba | Script | Qué demuestra |
|---|---|---|
| P01 | `.\scripts\p01-flujo-exitoso.ps1` | Flujo completo: REST Java→Python, gRPC Java→Go, eventos, efectos persistidos, `CONFIRMADO` |
| P02 | `.\scripts\p02-consumidor-detenido.ps1` | Consumidor Python detenido: mensajes pendientes en su cola |
| P03 | `.\scripts\p03-recuperacion-consistencia.ps1` | Reinicio del consumidor: se procesan los pendientes y el estado converge |
| P04 | `.\scripts\p04-entrega-duplicada.ps1` | Mismo `eventId` ×3: el efecto no se duplica |
| P05 | `.\scripts\p05-error-transitorio.ps1` | 2 fallos transitorios: reintentos limitados y recuperación |
| P06 | `.\scripts\p06-mensaje-no-procesable.ps1` | JSON inválido → DLQ sin bloquear el flujo |
| P07 | `.\scripts\p07-saga-compensacion.ps1` | Pago rechazado tras reservar: compensación persistida → `CANCELADO` |
| P08 | `.\scripts\p08-caida-broker-outbox.ps1` | Broker caído: outbox pendiente; al volver, despacho sin duplicar efectos |
| P09 | `.\scripts\p09-grpc-java-go.ps1` | Contrato `.proto`, servidor Go, cliente Java en un flujo real |
| P10 | `.\scripts\p10-caida-go.ps1` | Go caído: deadline tratado (503), sin estado a medias; recuperación |

`.\scripts\run-all.ps1` ejecuta las diez. Cada script guarda su salida en `evidencias/`. Resultados y análisis: [`docs/INFORME_PRUEBAS.md`](docs/INFORME_PRUEBAS.md).
Solicitudes de ejemplo: [`requests.http`](requests.http). Si PowerShell bloquea los scripts: `Set-ExecutionPolicy -Scope Process Bypass`.

gRPC con `grpcurl` (sin instalarlo):
```powershell
docker run --rm --network eventos_default fullstorydev/grpcurl -plaintext inventario:9090 list
'{"producto_id":1,"cantidad":2}' | docker run -i --rm --network eventos_default fullstorydev/grpcurl -plaintext -d '@' inventario:9090 inventario.v1.Inventario/VerificarDisponibilidad
```

## 6. Recuperación

- **Un servicio caído:** `docker compose start <servicio>`. Los consumidores reconectan solos a RabbitMQ y a PostgreSQL.
- **Mensajes en una DLQ:** inspeccionar en la consola de RabbitMQ (*Queues → `<cola>.dlq` → Get messages*), corregir la causa y volver a publicar el mensaje con *Move messages* o reenviándolo al exchange `tienda.eventos`.
- **Broker caído:** los servicios siguen aceptando pedidos; los eventos quedan en la tabla `outbox` (`GET /api/pedidos/admin/outbox?soloPendientes=true`) y se despachan al volver.

## 7. Estructura del repositorio

```
proto/                 contrato gRPC (de aqui se generan Java y Go)      docs/   contratos, informe de pruebas
servicio-pedidos/      Java · Spring Boot (Saga, outbox, clientes gRPC/REST)   scripts/   pruebas P01-P10 (PowerShell)
servicio-pagos/        Python · FastAPI + worker (pika)                    rabbitmq/  topologia (exchanges, colas, DLQ)
servicio-inventario/   Go (gRPC, consumidores, outbox)                     docker/    init de PostgreSQL
eureka-server/ api-gateway/   infraestructura Spring Cloud                docker-compose.yml · Dockerfile · .env.example
```

## 8. Limitaciones conocidas

- Una sola instancia de cada servicio y un solo nodo de PostgreSQL y de RabbitMQ (no se pidió alta disponibilidad de la infraestructura).
- La DLQ no se reprocesa automáticamente; los pagos y las reservas son simulados.
- La reserva de stock solo contempla un producto por pedido.
- Los reintentos bloquean al consumidor durante la espera (aceptable con `prefetch=1` y 3 intentos; no escalaría a alto volumen).
- `/admin/*` de pagos no tiene autenticación (solo laboratorio; no se expone por el Gateway).

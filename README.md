# Sistema distribuido orientado a eventos: Java + Python + Go

Evolución de la tienda en línea: un pedido es un **proceso distribuido** (crear pedido → reservar inventario → procesar pago) coordinado
como una **Saga** sobre **RabbitMQ**, con Transactional Outbox, idempotencia, reintentos, DLQ, **REST** (Java → Python) y **gRPC** (Java → Go).

> El README técnico completo (arquitectura, ejecución, pruebas y recuperación) llegará con la parte A. Los contratos están en [`docs/CONTRATOS.md`](docs/CONTRATOS.md).

## Equipo

| Integrante | Rol | Carpeta / archivos |
|---|---|---|
| <!-- completar nombre --> | A · Infraestructura, RabbitMQ, Eureka, Gateway y documentación | `docker/`, `rabbitmq/`, `Dockerfile`, `docker-compose.yml`, `eureka-server/`, `api-gateway/`, `docs/INFORME_PRUEBAS.md` |
| <!-- completar nombre --> | B · Servicio Java (Saga, Outbox, gRPC, REST) | `servicio-pedidos/` |
| <!-- completar nombre --> | C · Servicio Python y pruebas P01-P10 | `servicio-pagos/`, `scripts/` |
| <!-- completar nombre --> | D · Servicio Go (gRPC, consumidores, compensación) | `servicio-inventario/` |

## Estado

- [x] Estructura base y contratos
- [ ] A · Infraestructura y documentación
- [ ] B · Java (pedidos)
- [ ] C · Python (pagos) y pruebas
- [ ] D · Go (inventario)

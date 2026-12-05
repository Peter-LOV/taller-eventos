# Informe de pruebas P01–P10

> Ejecute cada script con el sistema integrado, pegue la salida relevante en **Resultado obtenido**, enlace la evidencia (`evidencias/`) y redacte el **Análisis** con sus propias palabras: debe explicar errores transitorios, tiempos observados y limitaciones. Si algo no funciona, documéntelo con honestidad.

**Entorno:** Docker Compose · Java 21 / Spring Boot 3.5.8 · Python 3.12 / FastAPI · Go 1.22 · RabbitMQ 3.13 · PostgreSQL 17 · fecha de ejecución: <!-- completar -->

## P01 · Flujo distribuido exitoso

**Objetivo.** Ejecutar un proceso completo y demostrar la llamada REST Java → Python, la llamada gRPC Java → Go, las transiciones, los eventos, el efecto persistido y el estado final.

**Procedimiento.** `.\scripts\p01-flujo-exitoso.ps1`

**Resultado esperado.** Pedido `201` en `CREADO`; la Saga termina en `CONFIRMADO` con historial `CREADO → INVENTARIO_RESERVADO → CONFIRMADO`; 1 pago aprobado; stock −2; outbox enviado; trazas con el mismo `correlationId` en los tres servicios.

**Resultado obtenido.**

```text
(pegar aquí la salida del script)
```

**Evidencia.** `evidencias/p01-*.txt` <!-- completar: capturas de RabbitMQ / logs -->

**Análisis.** <!-- completar: ¿coincide con lo esperado? ¿tiempos? ¿errores transitorios? ¿limitaciones? -->

## P02 · Consumidor fuera de servicio

**Objetivo.** Detener un consumidor antes de publicar y observar mensajes pendientes en su cola.

**Procedimiento.** `.\scripts\p02-consumidor-detenido.ps1` (detiene `pagos-worker`)

**Resultado esperado.** El pedido queda en `INVENTARIO_RESERVADO`; la cola `pagos.inventario-reservado` muestra ≥ 1 mensaje listo y 0 consumidores; las demás colas siguen siendo atendidas.

**Resultado obtenido.**

```text
(pegar aquí la salida del script)
```

**Evidencia.** `evidencias/p02-*.txt` <!-- completar: capturas de RabbitMQ / logs -->

**Análisis.** <!-- completar: ¿coincide con lo esperado? ¿tiempos? ¿errores transitorios? ¿limitaciones? -->

## P03 · Recuperación y consistencia eventual

**Objetivo.** Reiniciar el consumidor y verificar que los pendientes se procesan y los estados convergen.

**Procedimiento.** `.\scripts\p03-recuperacion-consistencia.ps1`

**Resultado esperado.** Al iniciar `pagos-worker` el pedido pasa a `CONFIRMADO`; la cola queda en 0 con 1 consumidor; exactamente 1 pago.

**Resultado obtenido.**

```text
(pegar aquí la salida del script)
```

**Evidencia.** `evidencias/p03-*.txt` <!-- completar: capturas de RabbitMQ / logs -->

**Análisis.** <!-- completar: ¿coincide con lo esperado? ¿tiempos? ¿errores transitorios? ¿limitaciones? -->

## P04 · Entrega duplicada

**Objetivo.** Reenviar el mismo evento con el mismo `eventId` y comprobar que el efecto no se ejecuta dos veces.

**Procedimiento.** `.\scripts\p04-entrega-duplicada.ps1`

**Resultado esperado.** Tras 3 reenvíos: mismo número de pagos, mismo stock y mismo estado; logs `[IDEMPOTENCIA] duplicado ignorado` en Python y Java.

**Resultado obtenido.**

```text
(pegar aquí la salida del script)
```

**Evidencia.** `evidencias/p04-*.txt` <!-- completar: capturas de RabbitMQ / logs -->

**Análisis.** <!-- completar: ¿coincide con lo esperado? ¿tiempos? ¿errores transitorios? ¿limitaciones? -->

## P05 · Error transitorio durante el consumo

**Objetivo.** Provocar un fallo controlado y mostrar reintentos limitados y recuperación cuando desaparece.

**Procedimiento.** `.\scripts\p05-error-transitorio.ps1` (2 fallos inyectados)

**Resultado esperado.** Logs de 2 reintentos (esperas de 1 s y 2 s) y éxito en el 3.er intento; pedido `CONFIRMADO`; DLQ sin mensajes nuevos.

**Resultado obtenido.**

```text
(pegar aquí la salida del script)
```

**Evidencia.** `evidencias/p05-*.txt` <!-- completar: capturas de RabbitMQ / logs -->

**Análisis.** <!-- completar: ¿coincide con lo esperado? ¿tiempos? ¿errores transitorios? ¿limitaciones? -->

## P06 · Mensaje no procesable

**Objetivo.** Provocar un fallo permanente y verificar que el mensaje llega a la DLQ sin bloquear el resto del flujo.

**Procedimiento.** `.\scripts\p06-mensaje-no-procesable.ps1`

**Resultado esperado.** Log de error permanente sin reintentos; `pagos.inventario-reservado.dlq` con 1 mensaje más; un pedido posterior sigue llegando a `CONFIRMADO`.

**Resultado obtenido.**

```text
(pegar aquí la salida del script)
```

**Evidencia.** `evidencias/p06-*.txt` <!-- completar: capturas de RabbitMQ / logs -->

**Análisis.** <!-- completar: ¿coincide con lo esperado? ¿tiempos? ¿errores transitorios? ¿limitaciones? -->

## P07 · Saga y compensación

**Objetivo.** Forzar el fallo de un paso después de confirmar otro; comprobar la compensación persistida y el estado final coherente.

**Procedimiento.** `.\scripts\p07-saga-compensacion.ps1`

**Resultado esperado.** Historial `CREADO → INVENTARIO_RESERVADO → PAGO_RECHAZADO → CANCELADO`; reserva `LIBERADA`; pago `RECHAZADO`; stock final igual al inicial.

**Resultado obtenido.**

```text
(pegar aquí la salida del script)
```

**Evidencia.** `evidencias/p07-*.txt` <!-- completar: capturas de RabbitMQ / logs -->

**Análisis.** <!-- completar: ¿coincide con lo esperado? ¿tiempos? ¿errores transitorios? ¿limitaciones? -->

## P08 · Caída del broker / Outbox

**Objetivo.** Detener RabbitMQ antes de la transición que genera el evento; mostrar cambio local y outbox pendiente; reiniciar y comprobar despacho sin efectos duplicados.

**Procedimiento.** `.\scripts\p08-caida-broker-outbox.ps1`

**Resultado esperado.** Con el broker caído el pedido se crea (`CREADO`) y el outbox muestra el evento pendiente con su error; al volver el broker, la Saga converge a `CONFIRMADO`; 1 pago; stock descontado una sola vez.

**Resultado obtenido.**

```text
(pegar aquí la salida del script)
```

**Evidencia.** `evidencias/p08-*.txt` <!-- completar: capturas de RabbitMQ / logs -->

**Análisis.** <!-- completar: ¿coincide con lo esperado? ¿tiempos? ¿errores transitorios? ¿limitaciones? -->

## P09 · Java → Go mediante gRPC

**Objetivo.** Ejecutar una operación real desde Java y demostrar el contrato `.proto`, la respuesta del servidor Go y el uso del resultado.

**Procedimiento.** `.\scripts\p09-grpc-java-go.ps1`

**Resultado esperado.** `grpcurl` lista `inventario.v1.Inventario`; la llamada directa devuelve disponibilidad y precio; el pedido usa ese precio para calcular el total; logs `[gRPC]` en Java y Go.

**Resultado obtenido.**

```text
(pegar aquí la salida del script)
```

**Evidencia.** `evidencias/p09-*.txt` <!-- completar: capturas de RabbitMQ / logs -->

**Análisis.** <!-- completar: ¿coincide con lo esperado? ¿tiempos? ¿errores transitorios? ¿limitaciones? -->

## P10 · Fallo del servicio Go

**Objetivo.** Detener Go y provocar la llamada gRPC; verificar deadline/error tratado, estado coherente y recuperación tras reiniciar.

**Procedimiento.** `.\scripts\p10-caida-go.ps1`

**Resultado esperado.** `POST /pedidos` responde `503` en ≈ 2 s (deadline); no se crea ningún pedido; al reiniciar Go el mismo `POST` devuelve `201` y la Saga converge.

**Resultado obtenido.**

```text
(pegar aquí la salida del script)
```

**Evidencia.** `evidencias/p10-*.txt` <!-- completar: capturas de RabbitMQ / logs -->

**Análisis.** <!-- completar: ¿coincide con lo esperado? ¿tiempos? ¿errores transitorios? ¿limitaciones? -->

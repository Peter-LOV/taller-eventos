#!/bin/sh
# Declara exchanges, colas durables, DLQ y bindings ANTES de arrancar los servicios.
# Es idempotente: se puede ejecutar varias veces. Ejecuta el contenedor "rabbit-init".
set -eu
API="http://${RABBITMQ_HOST:-rabbitmq}:15672/api"
AUTH="${RABBITMQ_USER}:${RABBITMQ_PASS}"
V="${RABBITMQ_VHOST:-eventos}"   # vhost del laboratorio

until curl -fsS -u "$AUTH" "$API/overview" >/dev/null 2>&1; do echo "esperando API de RabbitMQ..."; sleep 2; done

put()  { curl -fsS -u "$AUTH" -H "content-type: application/json" -X PUT  "$API/$1" -d "$2" >/dev/null && echo "OK  PUT  $1"; }
post() { curl -fsS -u "$AUTH" -H "content-type: application/json" -X POST "$API/$1" -d "$2" >/dev/null && echo "OK  POST $1"; }

# Exchange de eventos de negocio (topic) y exchange de mensajes muertos (direct)
put "exchanges/$V/tienda.eventos" '{"type":"topic","durable":true}'
put "exchanges/$V/tienda.dlx"     '{"type":"direct","durable":true}'

# cola NOMBRE: crea la DLQ "NOMBRE.dlq" (ligada al DLX) y la cola principal con dead-letter hacia ella
cola() {
  put  "queues/$V/$1.dlq" '{"durable":true}'
  post "bindings/$V/e/tienda.dlx/q/$1.dlq" "{\"routing_key\":\"$1.dlq\"}"
  put  "queues/$V/$1" "{\"durable\":true,\"arguments\":{\"x-dead-letter-exchange\":\"tienda.dlx\",\"x-dead-letter-routing-key\":\"$1.dlq\"}}"
}
# bind COLA ROUTING_KEY
bind() { post "bindings/$V/e/tienda.eventos/q/$1" "{\"routing_key\":\"$2\"}"; }

# Consumidor Go (inventario): reserva stock y compensa
cola inventario.pedido-creado;      bind inventario.pedido-creado      pedido.creado
cola inventario.pago-rechazado;     bind inventario.pago-rechazado     pago.rechazado
# Consumidor Python (pagos): procesa el pago cuando hay inventario reservado
cola pagos.inventario-reservado;    bind pagos.inventario-reservado    inventario.reservado
# Consumidor Java (pedidos): avanza el estado de la Saga
cola pedidos.saga
bind pedidos.saga inventario.reservado
bind pedidos.saga inventario.insuficiente
bind pedidos.saga inventario.liberado
bind pedidos.saga pago.aprobado
bind pedidos.saga pago.rechazado
echo "Topologia lista."

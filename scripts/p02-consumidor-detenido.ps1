# P02 - Consumidor fuera de servicio: se detiene el worker Python ANTES de publicar y se observan los mensajes pendientes
. "$PSScriptRoot\common.ps1"
Start-Transcript -Path (Join-Path $Ev 'p02-consumidor-detenido.txt') -Force | Out-Null

'--- Deteniendo el CONSUMIDOR Python (pagos-worker). La API REST de pagos sigue activa.'
docker compose stop pagos-worker | Out-Null
'--- Creando un pedido mientras el consumidor esta caido'
$r = Nuevo-Pedido -Cliente 'cli-001' -Producto 1 -Cantidad 1 -Medio 'TARJETA_OK'
"HTTP $($r.Status) | pedidoId=$($r.Body.pedidoId) | estado=$($r.Body.estado)"
$id = $r.Body.pedidoId
Set-Content -Path (Join-Path $Ev 'p02-pedido-id.txt') -Value $id

$e = Esperar-Estado $id @('INVENTARIO_RESERVADO') 30
"Estado del pedido: $($e.Estado)  (Go ya reservo el stock; falta el pago porque el consumidor Python esta detenido)"
'(esperando 7 s a que RabbitMQ refresque sus estadisticas...)'
Start-Sleep -Seconds 7
'--- Mensajes pendientes en la cola del consumidor detenido'
Mostrar-Cola 'pagos.inventario-reservado'
'--- Las demas colas siguen siendo atendidas'
Mostrar-Cola 'inventario.pedido-creado'
Mostrar-Cola 'pedidos.saga'
"Siguiente paso: .\scripts\p03-recuperacion-consistencia.ps1  (pedido $id)"
Stop-Transcript | Out-Null

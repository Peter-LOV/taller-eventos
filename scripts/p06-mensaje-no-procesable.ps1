# P06 - Mensaje no procesable: fallo permanente -> DLQ, sin bloquear el resto del flujo
. "$PSScriptRoot\common.ps1"
Start-Transcript -Path (Join-Path $Ev 'p06-mensaje-no-procesable.txt') -Force | Out-Null

$q0 = Get-Cola 'pagos.inventario-reservado.dlq'
"Mensajes en la DLQ antes: $($q0.messages_ready)"

'--- Publicando un mensaje con JSON ROTO directamente en la cola pagos.inventario-reservado'
$m = Invoke-Mgmt -Method POST -Ruta ('exchanges/' + $Vh + '/amq.default/publish') -Body @{
    properties = @{ delivery_mode = 2; content_type = 'application/json' }
    routing_key = 'pagos.inventario-reservado'
    payload = '{"esto":"no es un evento valido"'
    payload_encoding = 'string' }
"enrutado=$($m.Body.routed)"
Start-Sleep -Seconds 3

'--- Trazas del consumidor: error permanente -> DLQ (sin reintentos)'
docker compose logs --no-color --tail=30 pagos-worker | Select-String 'permanente'
'(esperando 7 s a que RabbitMQ refresque sus estadisticas...)'
Start-Sleep -Seconds 7
Mostrar-Cola 'pagos.inventario-reservado.dlq'
Mostrar-Cola 'pagos.inventario-reservado'
'--- Contenido de la DLQ'
$dlq = Invoke-Mgmt -Method POST -Ruta ('queues/' + $Vh + '/pagos.inventario-reservado.dlq/get') -Body @{ count = 3; ackmode = 'ack_requeue_true'; encoding = 'auto' }
$dlq.Body | ForEach-Object { '  payload: ' + $_.payload }

'--- El resto del flujo NO se bloquea: un pedido normal sigue completandose'
$r = Nuevo-Pedido -Cliente 'cli-001' -Producto 1 -Cantidad 1 -Medio 'TARJETA_OK'
$e = Esperar-Estado $r.Body.pedidoId @('CONFIRMADO') 40
"Pedido $($r.Body.pedidoId) -> $($e.Estado) (en $($e.Segundos) s)"
Stop-Transcript | Out-Null

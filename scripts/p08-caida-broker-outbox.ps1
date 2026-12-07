# P08 - Caida del broker / Outbox: el cambio local y el evento pendiente se conservan y se despachan al volver RabbitMQ
. "$PSScriptRoot\common.ps1"
Start-Transcript -Path (Join-Path $Ev 'p08-caida-broker-outbox.txt') -Force | Out-Null

$stock0 = Get-Stock 3
"Stock inicial del producto 3: $stock0"
'--- >>> docker compose stop rabbitmq'
docker compose stop rabbitmq | Out-Null

'--- Creando un pedido con el broker CAIDO (gRPC, REST y la base de datos siguen disponibles)'
$r = Nuevo-Pedido -Cliente 'cli-003' -Producto 3 -Cantidad 2 -Medio 'TARJETA_OK'
$id = $r.Body.pedidoId
"HTTP $($r.Status) | pedidoId=$id | estado=$($r.Body.estado)"
Start-Sleep -Seconds 5

'--- Cambio local persistido + evento PENDIENTE en el outbox'
"Estado del pedido: $((Invoke-Api -Url ($Gw + '/api/pedidos/' + $id)).Body.estado)  (la Saga aun no avanza)"
$pend = (Invoke-Api -Url ($Gw + '/api/pedidos/admin/outbox?soloPendientes=true')).Body
"Eventos pendientes en el outbox: $($pend.cantidad)"
$pend.eventos | Format-Table tipo, routing_key, intentos, ultimo_error -AutoSize -Wrap
docker compose logs --no-color --tail=10 pedidos | Select-String 'OUTBOX'

'--- >>> docker compose start rabbitmq'
docker compose start rabbitmq | Out-Null
$e = Esperar-Estado $id @('CONFIRMADO', 'CANCELADO', 'RECHAZADO') 150
"Estado final: $($e.Estado) (convergio en $($e.Segundos) s tras iniciar el broker)"

'--- Outbox despachado y sin efectos duplicados'
"Eventos pendientes ahora: $((Invoke-Api -Url ($Gw + '/api/pedidos/admin/outbox?soloPendientes=true')).Body.cantidad)"
"Pagos del pedido: $((Invoke-Api -Url ($Gw + '/api/pagos/' + $id)).Body.cantidad)  (esperado: 1)"
"Stock final del producto 3: $(Get-Stock 3)  (esperado: $($stock0 - 2), descontado UNA sola vez)"
Mostrar-Saga $id
Stop-Transcript | Out-Null

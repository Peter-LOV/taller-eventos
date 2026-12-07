# P01 - Flujo distribuido exitoso: REST Java->Python, gRPC Java->Go, eventos, efectos persistidos y estado final
. "$PSScriptRoot\common.ps1"
Start-Transcript -Path (Join-Path $Ev 'p01-flujo-exitoso.txt') -Force | Out-Null

$stock0 = Get-Stock 1
"Stock inicial del producto 1 (Go): $stock0"

'--- 1) POST /api/pedidos  (Java valida por gRPC con Go y por REST con Python; guarda pedido + outbox)'
$r = Nuevo-Pedido -Cliente 'cli-001' -Producto 1 -Cantidad 2 -Medio 'TARJETA_OK'
"HTTP $($r.Status) | pedidoId=$($r.Body.pedidoId) | estado=$($r.Body.estado) | total=$($r.Body.total)"
"Verificacion gRPC (Go): disponible=$($r.Body.verificacionGrpc.disponible) stock=$($r.Body.verificacionGrpc.stockActual) precio=$($r.Body.verificacionGrpc.precioUnitario)"
$id = $r.Body.pedidoId

'--- 2) Esperando la convergencia de la Saga (eventos por RabbitMQ)...'
$e = Esperar-Estado $id @('CONFIRMADO', 'RECHAZADO', 'CANCELADO') 40
"Estado final: $($e.Estado) (alcanzado en $($e.Segundos) s)"

'--- 3) Recorrido de la Saga (historial persistido por Java)'
Mostrar-Saga $id

'--- 4) Efectos persistidos por cada servicio'
'Pago (Python):';     (Invoke-Api -Url ($Gw + '/api/pagos/' + $id)).Body | ConvertTo-Json -Depth 4
'Reserva (Go):';      (Invoke-Api -Url ($Gw + '/api/inventario/reservas/' + $id)).Body | ConvertTo-Json -Depth 4
"Stock final del producto 1: $(Get-Stock 1)  (esperado: $($stock0 - 2))"

'--- 5) Outbox de Java: eventos enviados'
(Invoke-Api -Url ($Gw + '/api/pedidos/admin/outbox')).Body.eventos | Select-Object -First 3 | Format-Table tipo, routing_key, enviado_en, intentos -AutoSize

'--- 6) Trazas entre servicios con el mismo identificador (correlationId = pedidoId)'
docker compose logs --no-color pedidos pagos-worker inventario | Select-String $id
Stop-Transcript | Out-Null

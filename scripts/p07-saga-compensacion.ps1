# P07 - Saga y compensacion: el pago falla DESPUES de reservar el inventario; se libera la reserva
. "$PSScriptRoot\common.ps1"
Start-Transcript -Path (Join-Path $Ev 'p07-saga-compensacion.txt') -Force | Out-Null

$stock0 = Get-Stock 2
"Stock inicial del producto 2: $stock0"
'--- Pedido de 3 unidades con una tarjeta que sera RECHAZADA (el inventario SI se reserva primero)'
$r = Nuevo-Pedido -Cliente 'cli-002' -Producto 2 -Cantidad 3 -Medio 'TARJETA_RECHAZADA'
$id = $r.Body.pedidoId
"HTTP $($r.Status) | pedidoId=$id | estado=$($r.Body.estado)"
$e = Esperar-Estado $id @('CANCELADO', 'CONFIRMADO', 'RECHAZADO') 60
"Estado final: $($e.Estado) (en $($e.Segundos) s)"

'--- Recorrido de la Saga: reserva -> pago rechazado -> compensacion -> cancelado'
Mostrar-Saga $id
'--- Efectos persistidos'
'Pago (Python):';  (Invoke-Api -Url ($Gw + '/api/pagos/' + $id)).Body.pagos | Format-Table estado, motivo -AutoSize
'Reserva (Go):';   (Invoke-Api -Url ($Gw + '/api/inventario/reservas/' + $id)).Body | Format-List estado, cantidad, productoId
"Stock final del producto 2: $(Get-Stock 2)  (esperado: $stock0, la compensacion devolvio las 3 unidades)"
'--- Trazas de la compensacion'
docker compose logs --no-color pagos-worker inventario pedidos | Select-String $id | Select-String 'PAGO|RESERVA|COMPENSACION|SAGA'
Stop-Transcript | Out-Null

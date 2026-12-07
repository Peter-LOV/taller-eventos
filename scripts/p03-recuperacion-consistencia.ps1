# P03 - Recuperacion y consistencia eventual: se reinicia el consumidor y los estados convergen
param([string]$PedidoId)
. "$PSScriptRoot\common.ps1"
Start-Transcript -Path (Join-Path $Ev 'p03-recuperacion-consistencia.txt') -Force | Out-Null

if (-not $PedidoId) {
    $f = Join-Path $Ev 'p02-pedido-id.txt'
    if (Test-Path $f) { $PedidoId = (Get-Content $f).Trim() }
}
if (-not $PedidoId) { throw 'Ejecute primero p02-consumidor-detenido.ps1 o indique -PedidoId' }

"Pedido bajo observacion: $PedidoId"
"Estado ANTES de reiniciar el consumidor: $((Invoke-Api -Url ($Gw + '/api/pedidos/' + $PedidoId)).Body.estado)"
Mostrar-Cola 'pagos.inventario-reservado'

'--- >>> docker compose start pagos-worker'
docker compose start pagos-worker | Out-Null
$e = Esperar-Estado $PedidoId @('CONFIRMADO', 'CANCELADO', 'RECHAZADO') 60
"Estado DESPUES: $($e.Estado) (convergio en $($e.Segundos) s)"
Start-Sleep -Seconds 7
'--- La cola se vacio y el consumidor volvio'
Mostrar-Cola 'pagos.inventario-reservado'
'--- Historial de la Saga'
Mostrar-Saga $PedidoId
$p = (Invoke-Api -Url ($Gw + '/api/pagos/' + $PedidoId)).Body
"Pagos registrados para el pedido: $($p.cantidad)  (esperado: 1)"
Stop-Transcript | Out-Null

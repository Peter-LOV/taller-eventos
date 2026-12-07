# P10 - Fallo del servicio Go: deadline gRPC tratado, estado coherente y recuperacion
. "$PSScriptRoot\common.ps1"
Start-Transcript -Path (Join-Path $Ev 'p10-caida-go.txt') -Force | Out-Null

$n0 = (Invoke-Api -Url ($Gw + '/api/pedidos')).Body.total
"Pedidos existentes antes de la falla: $n0"
'--- >>> docker compose stop inventario'
docker compose stop inventario | Out-Null

'--- POST /api/pedidos con Go caido (el deadline de la llamada gRPC es de 2 s)'
$sw = [Diagnostics.Stopwatch]::StartNew()
$r = Nuevo-Pedido -Cliente 'cli-001' -Producto 1 -Cantidad 1
$sw.Stop()
"HTTP $($r.Status) en $($sw.ElapsedMilliseconds) ms -> $($r.Body | ConvertTo-Json -Compress)"
$n1 = (Invoke-Api -Url ($Gw + '/api/pedidos')).Body.total
"Pedidos despues de la falla: $n1  (esperado: $n0, NO se creo ningun pedido ni quedo estado a medias)"
'--- Trazas del cliente gRPC en Java'
docker compose logs --no-color --tail=20 pedidos | Select-String 'gRPC'

'--- >>> docker compose start inventario'
docker compose start inventario | Out-Null
$sw = [Diagnostics.Stopwatch]::StartNew()
$ok = $false
while ($sw.Elapsed.TotalSeconds -lt 90) {
    if ((Invoke-Api -Url ($InvHttp + '/health')).Status -eq 200) { $ok = $true; break }
    Start-Sleep -Seconds 2
}
"Go disponible: $ok (tras $([math]::Round($sw.Elapsed.TotalSeconds, 1)) s)"
Start-Sleep -Seconds 2

'--- Recuperacion: el mismo POST vuelve a funcionar y la Saga se completa'
$r2 = Nuevo-Pedido -Cliente 'cli-001' -Producto 1 -Cantidad 1
"HTTP $($r2.Status) | pedidoId=$($r2.Body.pedidoId)"
if ($r2.Body.pedidoId) {
    $e = Esperar-Estado $r2.Body.pedidoId @('CONFIRMADO', 'CANCELADO', 'RECHAZADO') 40
    "Estado final: $($e.Estado)"
}
Stop-Transcript | Out-Null

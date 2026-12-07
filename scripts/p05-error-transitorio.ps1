# P05 - Error transitorio durante el consumo: reintentos limitados y recuperacion
. "$PSScriptRoot\common.ps1"
Start-Transcript -Path (Join-Path $Ev 'p05-error-transitorio.txt') -Force | Out-Null

'--- Inyectando 2 fallos TRANSITORIOS en el worker de pagos (maximo de intentos = 3)'
$f = Invoke-Api -Method POST -Url ($PagosApi + '/admin/fallo') -Body @{ tipo = 'transitorio'; restantes = 2 }
"HTTP $($f.Status) -> $($f.Body | ConvertTo-Json -Compress)"

$r = Nuevo-Pedido -Cliente 'cli-001' -Producto 1 -Cantidad 1 -Medio 'TARJETA_OK'
$id = $r.Body.pedidoId
"Pedido $id creado"
$e = Esperar-Estado $id @('CONFIRMADO', 'CANCELADO', 'RECHAZADO') 60
"Estado final: $($e.Estado) (en $($e.Segundos) s: incluye las esperas de 1 s y 2 s entre reintentos)"

'--- Reintentos registrados por el consumidor Python'
docker compose logs --no-color --tail=60 pagos-worker | Select-String 'transitorio|inyectado|\[PAGO\]'
'--- Fallos restantes (deben ser 0: se consumieron al reintentar)'
(Invoke-Api -Url ($PagosApi + '/admin/fallo')).Body.fallos | Format-Table tipo, restantes -AutoSize
'--- DLQ: no debe haber mensajes nuevos porque el fallo desaparecio antes de agotar los intentos'
Mostrar-Cola 'pagos.inventario-reservado.dlq'
Stop-Transcript | Out-Null

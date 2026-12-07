# P04 - Entrega duplicada: el MISMO evento (mismo eventId) se reenvia 3 veces y el efecto no se repite
. "$PSScriptRoot\common.ps1"
Start-Transcript -Path (Join-Path $Ev 'p04-entrega-duplicada.txt') -Force | Out-Null

'--- Preparacion: un pedido normal hasta CONFIRMADO'
$r = Nuevo-Pedido -Cliente 'cli-001' -Producto 1 -Cantidad 1 -Medio 'TARJETA_OK'
$id = $r.Body.pedidoId
$e = Esperar-Estado $id @('CONFIRMADO') 40
"Pedido $id -> $($e.Estado)"

$ev = (Invoke-Api -Url ($PagosApi + '/admin/eventos-procesados?tipo=InventarioReservado&limite=1')).Body.eventos[0]
"Evento a duplicar: tipo=$($ev.tipo) eventId=$($ev.event_id)"
$payload = $ev.payload | ConvertTo-Json -Depth 10 -Compress

$pagos0 = (Invoke-Api -Url ($Gw + '/api/pagos/' + $id)).Body.cantidad
$stock0 = Get-Stock 1
$estado0 = (Invoke-Api -Url ($Gw + '/api/pedidos/' + $id)).Body.estado
"ANTES    -> pagos=$pagos0 | stock producto 1=$stock0 | estado pedido=$estado0"

'--- Reenviando 3 veces el MISMO evento al exchange tienda.eventos (llega a pagos y a pedidos)'
1..3 | ForEach-Object {
    $m = Invoke-Mgmt -Method POST -Ruta ('exchanges/' + $Vh + '/tienda.eventos/publish') -Body @{
        properties = @{ delivery_mode = 2; content_type = 'application/json'; message_id = $ev.event_id }
        routing_key = 'inventario.reservado'; payload = $payload; payload_encoding = 'string' }
    "  reenvio $_ -> enrutado=$($m.Body.routed)"
}
Start-Sleep -Seconds 4

$pagos1 = (Invoke-Api -Url ($Gw + '/api/pagos/' + $id)).Body.cantidad
$stock1 = Get-Stock 1
$estado1 = (Invoke-Api -Url ($Gw + '/api/pedidos/' + $id)).Body.estado
"DESPUES  -> pagos=$pagos1 | stock producto 1=$stock1 | estado pedido=$estado1"
if (($pagos0 -eq $pagos1) -and ($stock0 -eq $stock1) -and ($estado0 -eq $estado1)) { 'RESULTADO: el efecto de negocio NO se duplico (idempotencia verificada).' } else { 'RESULTADO: ATENCION, hubo cambios tras los duplicados.' }

'--- Trazas de idempotencia en los consumidores (Python y Java)'
docker compose logs --no-color --tail=40 pagos-worker pedidos | Select-String 'IDEMPOTENCIA'
Stop-Transcript | Out-Null

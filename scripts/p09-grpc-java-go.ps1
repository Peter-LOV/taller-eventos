# P09 - Java -> Go mediante gRPC: contrato .proto, servidor Go y uso del resultado en un flujo real
. "$PSScriptRoot\common.ps1"
Start-Transcript -Path (Join-Path $Ev 'p09-grpc-java-go.txt') -Force | Out-Null
$red = 'eventos_default'   # red de Compose (nombre del proyecto "eventos")

'--- 1) Contrato proto/inventario.proto (de el se GENERAN el servidor Go y el cliente Java)'
Get-Content (Join-Path (Get-Location).Path 'proto\inventario.proto')

'--- 2) Inspeccion del servidor Go con grpcurl (reflexion), ejecutado en un contenedor de la red de Compose'
docker run --rm --network $red fullstorydev/grpcurl -plaintext inventario:9090 list
docker run --rm --network $red fullstorydev/grpcurl -plaintext inventario:9090 describe inventario.v1.Inventario

'--- 3) Llamada gRPC directa al servidor Go'
'{"producto_id":1,"cantidad":2}' | docker run -i --rm --network $red fullstorydev/grpcurl -plaintext -d '@' inventario:9090 inventario.v1.Inventario/VerificarDisponibilidad

'--- 4) Uso real desde Java: crear un pedido (Java llama a Go y usa precio y disponibilidad)'
$r = Nuevo-Pedido -Cliente 'cli-001' -Producto 1 -Cantidad 2 -Medio 'TARJETA_OK'
"HTTP $($r.Status) | total calculado por Java con el precio devuelto por Go = $($r.Body.total)"
$r.Body.verificacionGrpc | Format-List
'--- Trazas: cliente Java y servidor Go'
docker compose logs --no-color --tail=40 pedidos | Select-String 'gRPC'
docker compose logs --no-color --tail=40 inventario | Select-String 'gRPC'
'--- Casos de la operacion: producto inexistente y stock insuficiente'
$a = Nuevo-Pedido -Cliente 'cli-001' -Producto 9999 -Cantidad 1
"producto 9999 -> HTTP $($a.Status): $($a.Body.error)"
$b = Nuevo-Pedido -Cliente 'cli-001' -Producto 1 -Cantidad 100000
"cantidad 100000 -> HTTP $($b.Status): $($b.Body.error)"
Stop-Transcript | Out-Null

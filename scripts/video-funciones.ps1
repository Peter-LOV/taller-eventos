# Funciones de apoyo para grabar el video demostrativo (PowerShell 5.1 o 7).
# Cargar UNA vez, desde la raiz del repositorio, antes de grabar:
#     Set-ExecutionPolicy -Scope Process Bypass -Force
#     . .\scripts\video-funciones.ps1
# (el punto y el espacio del inicio son obligatorios: dejan las funciones disponibles en la terminal)

$ErrorActionPreference = 'Continue'

function Leer-Env([string]$Clave, [string]$Defecto) {
    $f = Join-Path (Get-Location).Path '.env'
    if (Test-Path $f) {
        $l = Get-Content $f | Where-Object { $_ -match ('^\s*' + $Clave + '\s*=') } | Select-Object -First 1
        if ($l) { return ($l -split '=', 2)[1].Trim() }
    }
    return $Defecto
}

$gw    = 'http://localhost:' + (Leer-Env 'GATEWAY_PORT' '8090')
$mq    = 'http://localhost:' + (Leer-Env 'RABBITMQ_MGMT_PORT' '15672')
$invHttp = 'http://localhost:' + (Leer-Env 'INVENTARIO_HTTP_PORT' '8101')
$mqUser = Leer-Env 'RABBITMQ_USER' 'guest'
$mqPass = Leer-Env 'RABBITMQ_PASS' 'guest'
$h = @{ Authorization = 'Basic ' + [Convert]::ToBase64String([Text.Encoding]::ASCII.GetBytes($mqUser + ':' + $mqPass)) }

# ---------- pedidos (Java) ----------
function Pedido {
    param([int]$p = 1, [int]$c = 1, [string]$m = 'TARJETA_OK', [string]$cli = 'cli-001')
    $body = @{ clienteId = $cli; productoId = $p; cantidad = $c; medioPago = $m } | ConvertTo-Json
    Invoke-RestMethod -Method Post -Uri "$gw/api/pedidos" -ContentType 'application/json' -Body $body
}
function Estado($id) { (Invoke-RestMethod "$gw/api/pedidos/$id").estado }
function Saga($id) { (Invoke-RestMethod "$gw/api/pedidos/$id/saga").historial | Format-Table estado, detalle -AutoSize -Wrap }
function TotalPedidos { (Invoke-RestMethod "$gw/api/pedidos").total }
function Outbox { (Invoke-RestMethod "$gw/api/pedidos/admin/outbox").eventos | Select-Object -First 3 | Format-Table tipo, routing_key, enviado_en -AutoSize }
function Pendientes {
    $o = Invoke-RestMethod "$gw/api/pedidos/admin/outbox?soloPendientes=true"
    "Eventos pendientes en el outbox: $($o.cantidad)"
    if ($o.cantidad -gt 0) { $o.eventos | Format-Table tipo, routing_key, intentos, ultimo_error -Wrap }
}

# Espera a que el pedido llegue a un estado, mostrando la hora de cada consulta
function Esperar {
    param($id, [string]$objetivo = 'CONFIRMADO', [int]$maxSeg = 120)
    $sw = [Diagnostics.Stopwatch]::StartNew()
    do {
        Start-Sleep -Seconds 3
        $e = Estado $id
        '{0}  {1}' -f (Get-Date -Format 'HH:mm:ss'), $e
    } until ($e -eq $objetivo -or $sw.Elapsed.TotalSeconds -ge $maxSeg)
}

# Intenta crear un pedido con Go caido: debe responder 503 en ~2 s (deadline gRPC).
# Usa HttpClient para leer siempre el cuerpo del error (Invoke-RestMethod en PowerShell 5.1 a veces lo pierde).
function PedidoSinGo {
    Add-Type -AssemblyName System.Net.Http
    $cli = New-Object System.Net.Http.HttpClient
    $cli.Timeout = [TimeSpan]::FromSeconds(15)
    $body = @{ clienteId = 'cli-001'; productoId = 1; cantidad = 1; medioPago = 'TARJETA_OK' } | ConvertTo-Json
    $contenido = New-Object System.Net.Http.StringContent($body, [Text.Encoding]::UTF8, 'application/json')
    $sw = [Diagnostics.Stopwatch]::StartNew()
    $resp = $cli.PostAsync("$gw/api/pedidos", $contenido).Result
    $texto = $resp.Content.ReadAsStringAsync().Result
    $sw.Stop()
    "HTTP $([int]$resp.StatusCode) en $($sw.ElapsedMilliseconds) ms"
    $texto
    $cli.Dispose()
}

# ---------- inventario (Go) y pagos (Python) ----------
function Stock($id) { (Invoke-RestMethod "$gw/api/inventario/stock/$id").stock }
function Reserva($id) { Invoke-RestMethod "$gw/api/inventario/reservas/$id" }
function Pagos($id) { (Invoke-RestMethod "$gw/api/pagos/$id").cantidad }
function EsperarGo {
    $sw = [Diagnostics.Stopwatch]::StartNew()
    do {
        Start-Sleep -Seconds 2
        $ok = $false
        try { Invoke-RestMethod "$invHttp/health" | Out-Null; $ok = $true } catch {}
    } until ($ok -or $sw.Elapsed.TotalSeconds -ge 90)
    "Go disponible: $ok (tras $([math]::Round($sw.Elapsed.TotalSeconds)) s)"
}

# ---------- gRPC con grpcurl (dentro de la red de Docker Compose) ----------
function GrpcListar { docker run --rm --network eventos_default fullstorydev/grpcurl -plaintext inventario:9090 list }
function GrpcVerificar([int]$p = 1, [int]$c = 2) {
    $json = '{"producto_id":' + $p + ',"cantidad":' + $c + '}'
    $json | docker run -i --rm --network eventos_default fullstorydev/grpcurl -plaintext -d '@' inventario:9090 inventario.v1.Inventario/VerificarDisponibilidad
}

# ---------- RabbitMQ ----------
function Colas { docker compose exec -T rabbitmq rabbitmqctl list_queues -p eventos name messages_ready consumers }
function Roto {
    $body = @{
        properties = @{ delivery_mode = 2 }
        routing_key = 'pagos.inventario-reservado'
        payload = '{"esto":"roto"'
        payload_encoding = 'string'
    } | ConvertTo-Json -Depth 4
    $r = Invoke-RestMethod -Method Post -Uri "$mq/api/exchanges/eventos/amq.default/publish" -Headers $h -ContentType 'application/json' -Body $body
    "Mensaje roto publicado (enrutado=$($r.routed))"
}

# ---------- logs ----------
function Logs([string]$servicio, [string]$filtro, [int]$n = 30) {
    docker compose logs --no-color --tail=$n $servicio | Select-String $filtro
}
function Traza($id) { docker compose logs --no-color pedidos pagos-worker inventario | Select-String $id }

'Funciones cargadas. Gateway: ' + $gw + ' | RabbitMQ: ' + $mqUser + '@' + $mq

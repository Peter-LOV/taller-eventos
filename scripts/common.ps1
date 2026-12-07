# Funciones comunes de las pruebas. Se carga con:  . "$PSScriptRoot\common.ps1"
$ErrorActionPreference = 'Continue'
Set-Location (Join-Path $PSScriptRoot '..')            # raiz del repositorio
$Ev = Join-Path (Get-Location).Path 'evidencias'
New-Item -ItemType Directory -Force -Path $Ev | Out-Null

function Get-DotEnv([string]$Clave, [string]$Defecto) {
    $f = Join-Path (Get-Location).Path '.env'
    if (Test-Path $f) {
        $linea = Get-Content $f | Where-Object { $_ -match ("^\s*" + $Clave + "\s*=") } | Select-Object -First 1
        if ($linea) { return ($linea -split '=', 2)[1].Trim() }
    }
    return $Defecto
}

$Gw       = 'http://localhost:' + (Get-DotEnv 'GATEWAY_PORT' '8090')
$PagosApi = 'http://localhost:' + (Get-DotEnv 'PAGOS_API_PORT' '8100')
$InvHttp  = 'http://localhost:' + (Get-DotEnv 'INVENTARIO_HTTP_PORT' '8101')
$MgmtUrl  = 'http://localhost:' + (Get-DotEnv 'RABBITMQ_MGMT_PORT' '15672') + '/api'
$Vh       = 'eventos'                                   # vhost propio del laboratorio
$MqUser   = Get-DotEnv 'RABBITMQ_USER' 'guest'
$MqPass   = Get-DotEnv 'RABBITMQ_PASS' 'guest'
$MgmtHeaders = @{ Authorization = 'Basic ' + [Convert]::ToBase64String([Text.Encoding]::ASCII.GetBytes($MqUser + ':' + $MqPass)) }

function Invoke-Api {
    param([string]$Method = 'GET', [string]$Url, $Body = $null)
    $sw = [Diagnostics.Stopwatch]::StartNew()
    $p = @{ Method = $Method; Uri = $Url; TimeoutSec = 8; UseBasicParsing = $true }
    if ($null -ne $Body) { $p.Body = ($Body | ConvertTo-Json -Depth 6 -Compress); $p.ContentType = 'application/json' }
    try {
        $r = Invoke-WebRequest @p
        $json = $null
        if ($r.Content) { try { $json = $r.Content | ConvertFrom-Json } catch {} }
        [pscustomobject]@{ Status = [int]$r.StatusCode; Body = $json; Ms = $sw.ElapsedMilliseconds; Error = '' }
    } catch {
        $st = 0; $json = $null
        if ($_.Exception.Response) { $st = [int]$_.Exception.Response.StatusCode }
        if ($_.ErrorDetails -and $_.ErrorDetails.Message) { try { $json = $_.ErrorDetails.Message | ConvertFrom-Json } catch {} }
        [pscustomobject]@{ Status = $st; Body = $json; Ms = $sw.ElapsedMilliseconds; Error = $_.Exception.Message }
    }
}

# API de administracion de RabbitMQ (colas, DLQ, publicacion de mensajes de prueba)
function Invoke-Mgmt {
    param([string]$Method = 'GET', [string]$Ruta, $Body = $null)
    $p = @{ Method = $Method; Uri = ($MgmtUrl + '/' + $Ruta); Headers = $MgmtHeaders; TimeoutSec = 8; UseBasicParsing = $true }
    if ($null -ne $Body) { $p.Body = ($Body | ConvertTo-Json -Depth 8 -Compress); $p.ContentType = 'application/json' }
    try {
        $r = Invoke-WebRequest @p
        $json = $null
        if ($r.Content) { try { $json = $r.Content | ConvertFrom-Json } catch {} }
        [pscustomobject]@{ Status = [int]$r.StatusCode; Body = $json; Error = '' }
    } catch {
        [pscustomobject]@{ Status = 0; Body = $null; Error = $_.Exception.Message }
    }
}

function Get-Cola([string]$Nombre) { (Invoke-Mgmt -Ruta ('queues/' + $Vh + '/' + $Nombre)).Body }

function Mostrar-Cola([string]$Nombre) {
    $q = Get-Cola $Nombre
    if ($q) { '  cola {0,-34} listos={1}  sin-ack={2}  consumidores={3}' -f $Nombre, $q.messages_ready, $q.messages_unacknowledged, $q.consumers }
    else { '  cola ' + $Nombre + ' : no se pudo consultar (RabbitMQ detenido?)' }
}

function Nuevo-Pedido {
    param([string]$Cliente = 'cli-001', [int]$Producto = 1, [int]$Cantidad = 1, [string]$Medio = 'TARJETA_OK')
    Invoke-Api -Method POST -Url ($Gw + '/api/pedidos') -Body @{ clienteId = $Cliente; productoId = $Producto; cantidad = $Cantidad; medioPago = $Medio }
}

function Esperar-Estado {
    param([string]$PedidoId, [string[]]$Estados, [int]$Timeout = 40)
    $sw = [Diagnostics.Stopwatch]::StartNew()
    $estado = ''
    while ($sw.Elapsed.TotalSeconds -lt $Timeout) {
        $r = Invoke-Api -Url ($Gw + '/api/pedidos/' + $PedidoId)
        if ($r.Body -and $r.Body.estado) { $estado = $r.Body.estado }
        if ($Estados -contains $estado) {
            return [pscustomobject]@{ Alcanzado = $true; Estado = $estado; Segundos = [math]::Round($sw.Elapsed.TotalSeconds, 1) }
        }
        Start-Sleep -Milliseconds 500
    }
    [pscustomobject]@{ Alcanzado = $false; Estado = $estado; Segundos = [math]::Round($sw.Elapsed.TotalSeconds, 1) }
}

function Mostrar-Saga([string]$PedidoId) {
    $s = Invoke-Api -Url ($Gw + '/api/pedidos/' + $PedidoId + '/saga')
    "  estadoActual=$($s.Body.estadoActual)  estadoFinal=$($s.Body.estadoFinal)"
    $s.Body.historial | Format-Table estado, detalle, fecha -AutoSize -Wrap
}

function Get-Stock([int]$Producto) { (Invoke-Api -Url ($Gw + '/api/inventario/stock/' + $Producto)).Body.stock }

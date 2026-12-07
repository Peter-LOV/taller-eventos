# Ejecuta P01..P10 en orden (la evidencia queda en evidencias/). Requiere el sistema levantado y sano.
foreach ($p in 'p01-flujo-exitoso', 'p02-consumidor-detenido', 'p03-recuperacion-consistencia', 'p04-entrega-duplicada',
               'p05-error-transitorio', 'p06-mensaje-no-procesable', 'p07-saga-compensacion',
               'p08-caida-broker-outbox', 'p09-grpc-java-go', 'p10-caida-go') {
    "`n########## $p ##########"
    & (Join-Path $PSScriptRoot "$p.ps1")
}

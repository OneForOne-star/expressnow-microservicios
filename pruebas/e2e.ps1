<#
=====================================================================
 ExpressNow - Prueba de extremo a extremo desde Windows (EP3 - IE15)

 Recorre el flujo completo a través del API Gateway:
   cliente -> API Gateway -> nginx (Swarm) -> microservicios -> RDS
   ms-seguimiento -> SQS FIFO -> Lambda fn-notificaciones -> ms-envios (+ correo SNS)

 Uso (PowerShell 5.1 o 7):
   powershell -ExecutionPolicy Bypass -File .\pruebas\e2e.ps1 `
     -ApiUrl https://xxxx.execute-api.us-east-1.amazonaws.com/prod `
     -ApiKey ******** [-BackendHost 3.222.x.x]
=====================================================================
#>
param(
    [Parameter(Mandatory = $true)] [string] $ApiUrl,
    [Parameter(Mandatory = $true)] [string] $ApiKey,
    [string] $BackendHost = "",
    [int] $EsperaLambda = 120
)
$ErrorActionPreference = "Stop"
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$ApiUrl = $ApiUrl.TrimEnd('/')
$reloj = [Diagnostics.Stopwatch]::StartNew()

function Titulo($t) { Write-Host ""; Write-Host "> $t" -ForegroundColor Cyan }
function Ok($t)     { Write-Host "  [OK] $t" -ForegroundColor Green }
function Falla($t)  { Write-Host "  [X]  $t" -ForegroundColor Red; exit 1 }

# Devuelve @{ Codigo = 201; Cuerpo = <objeto> }
function Llamar([string]$Metodo, [string]$Ruta, $Datos = $null, [bool]$ConClave = $true, [string]$Base = $ApiUrl) {
    $headers = @{}
    if ($ConClave) { $headers["x-api-key"] = $ApiKey }
    $params = @{ Uri = "$Base$Ruta"; Method = $Metodo; Headers = $headers; UseBasicParsing = $true; TimeoutSec = 30 }
    if ($null -ne $Datos) {
        $json = $Datos | ConvertTo-Json -Depth 6 -Compress
        $params.Body = [Text.Encoding]::UTF8.GetBytes($json)
        $params.ContentType = "application/json; charset=utf-8"
    }
    try {
        $r = Invoke-WebRequest @params
        $texto = [Text.Encoding]::UTF8.GetString($r.RawContentStream.ToArray())
        $obj = $null; if ($texto) { $obj = $texto | ConvertFrom-Json }
        return @{ Codigo = [int]$r.StatusCode; Cuerpo = $obj }
    } catch {
        $resp = $_.Exception.Response
        if ($null -eq $resp) { return @{ Codigo = 0; Cuerpo = $_.Exception.Message } }
        return @{ Codigo = [int]$resp.StatusCode; Cuerpo = $_.ErrorDetails.Message }
    }
}
function Esperar($r, [int]$codigo, [string]$desc) {
    if ($r.Codigo -ne $codigo) { Falla "$desc -> HTTP $($r.Codigo) (se esperaba $codigo): $($r.Cuerpo | ConvertTo-Json -Compress)" }
    Ok "$desc -> HTTP $($r.Codigo)"
}
function Rut { "{0}-{1}" -f (Get-Random -Minimum 10000000 -Maximum 99999999), (Get-Random -Minimum 0 -Maximum 9) }

Write-Host "ExpressNow - prueba E2E contra $ApiUrl" -ForegroundColor Yellow

Titulo "0. Seguridad del API Gateway"
$r = Llamar GET "/api/v1/usuarios" $null $false
if ($r.Codigo -ne 403) { Falla "Sin API key respondió $($r.Codigo)" }
Ok "Sin x-api-key -> 403 (la petición no llega al backend)"
if ($BackendHost) {
    $r = Llamar GET "/api/v1/usuarios" $null $false "http://$BackendHost"
    if ($r.Codigo -ne 403) { Falla "Acceso directo al clúster respondió $($r.Codigo)" }
    Ok "Acceso directo al clúster sin pasar por el gateway -> 403"
}

Titulo "1. Salud de los microservicios (a través del gateway)"
foreach ($s in "ms-usuarios", "ms-transportistas", "ms-envios", "ms-seguimiento") {
    $r = Llamar GET "/salud/$s"
    if ($r.Codigo -ne 200 -or $r.Cuerpo.status -ne "UP") { Falla "$s no está UP" }
    Ok "$s UP (BD: $($r.Cuerpo.components.db.status))"
}

Titulo "2. ms-usuarios: registrar cliente"
$r = Llamar POST "/api/v1/usuarios" @{ rut = (Rut); nombre = "Camila"; apellido = "Fuentes"
    email = "e2e.$(Get-Random)@expressnow.cl"; password = "Clave2026!"; telefono = "+56912345678"; tipo = "CLIENTE" }
Esperar $r 201 "POST /usuarios"
$clienteId = $r.Cuerpo.id

Titulo "3. ms-transportistas: registrar transportista disponible"
$r = Llamar POST "/api/v1/transportistas" @{ rut = (Rut); nombre = "Pedro Soto"; telefono = "+56922223333"; comunaBase = "Providencia" }
Esperar $r 201 "POST /transportistas"

Titulo "4. ms-envios: solicitar retiro (ms-envios -> ms-transportistas, Circuit Breaker)"
$manana = (Get-Date).AddDays(1).ToString("yyyy-MM-dd")
$r = Llamar POST "/api/v1/envios" @{ clienteId = $clienteId; direccionOrigen = "Av. Providencia 1234"; comunaOrigen = "Providencia"
    direccionDestino = "Los Carrera 456"; comunaDestino = "Concepción"; nombreDestinatario = "Juan Pérez"
    telefonoDestinatario = "+56933334444"; fechaRetiro = $manana
    paquetes = @(@{ descripcion = "Libros"; pesoKg = 2.4; largoCm = 30; anchoCm = 20; altoCm = 15; fragil = $false }) }
Esperar $r 201 "POST /envios"
$envio = $r.Cuerpo
if ($envio.estado -eq "PENDIENTE_ASIGNACION") { $envio = (Llamar POST "/api/v1/envios/$($envio.id)/asignacion").Cuerpo }
if ($envio.estado -ne "ASIGNADO") { Falla "El envío quedó $($envio.estado)" }
Ok "Envío $($envio.id) - $($envio.codigoSeguimiento) - $($envio.estado) - costo `$$($envio.costo)"

Titulo "5. ms-seguimiento: abrir seguimiento"
$segBody = @{ envioId = $envio.id; codigoSeguimiento = $envio.codigoSeguimiento; ubicacion = "Providencia" }
$r = Llamar POST "/api/v1/seguimientos" $segBody
if ($r.Codigo -eq 409) {
    # Database per Service: puede quedar un seguimiento huérfano de pruebas anteriores con el mismo envioId
    $huerfano = (Llamar GET "/api/v1/seguimientos/envio/$($envio.id)").Cuerpo.id
    Llamar DELETE "/api/v1/seguimientos/$huerfano" | Out-Null
    Write-Host "  (se eliminó un seguimiento huérfano de pruebas anteriores: $huerfano)"
    $r = Llamar POST "/api/v1/seguimientos" $segBody
}
Esperar $r 201 "POST /seguimientos"
$segId = $r.Cuerpo.id

Titulo "6. Transportista informa estados -> ms-seguimiento publica en SQS (productor)"
$eventos = @(
    @{ estado = "RETIRADO";  descripcion = "Retirado en origen"; ubicacion = "Providencia" },
    @{ estado = "EN_RUTA";   descripcion = "En camino a Concepción"; ubicacion = "Ruta 5 Sur, Talca"; latitud = -35.4264; longitud = -71.6554 },
    @{ estado = "ENTREGADO"; descripcion = "Recibido por Juan Pérez"; ubicacion = "Los Carrera 456, Concepción" }
)
foreach ($e in $eventos) {
    $r = Llamar POST "/api/v1/seguimientos/$segId/eventos" $e
    Esperar $r 201 "evento $($e.estado)"
}

Titulo "7. Lambda (consumidor) sincroniza ms-envios de forma asíncrona"
$t0 = [Diagnostics.Stopwatch]::StartNew()
do {
    $estado = (Llamar GET "/api/v1/envios/$($envio.id)").Cuerpo.estado
    if ($estado -eq "ENTREGADO") { break }
    Write-Host "  ... estado en ms-envios: $estado (esperando a la Lambda)"
    Start-Sleep -Seconds 5
} while ($t0.Elapsed.TotalSeconds -lt $EsperaLambda)
if ($estado -ne "ENTREGADO") { Falla "ms-envios no llegó a ENTREGADO (revisar CloudWatch /aws/lambda/fn-notificaciones y la DLQ)" }
Ok ("ms-envios: ENTREGADO en {0:N0}s (SQS FIFO -> Lambda -> API Gateway -> ms-envios)" -f $t0.Elapsed.TotalSeconds)

Titulo "8. Historial del envío (trazabilidad)"
(Llamar GET "/api/v1/envios/$($envio.id)/historial").Cuerpo |
    ForEach-Object { Write-Host ("  - {0} -> {1}  {2}" -f $_.estadoAnterior, $_.estadoNuevo, $_.comentario) }

Write-Host ""
Write-Host ("Flujo E2E completo en {0:N0}s - envío {1}" -f $reloj.Elapsed.TotalSeconds, $envio.codigoSeguimiento) -ForegroundColor Green

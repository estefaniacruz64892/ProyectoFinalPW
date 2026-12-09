<#
.SYNOPSIS
  Envia al webhook local un evento de Wompi firmado (sandbox), sin pasar por internet.
.DESCRIPTION
  Arma un evento transaction.updated con ambiente "test", lo firma con el secreto de eventos
  (SHA-256 de transaction.id + transaction.status + transaction.amount_in_cents + timestamp + secreto)
  y lo envia por POST a /api/pagos/webhook de la aplicacion LOCAL. Sirve para la demostracion sin tunel
  o sin internet, tras crear un pago desde /planes (la referencia sale de la URL del checkout o de la tabla pago).
  El secreto se lee de la variable de entorno WOMPI_EVENTS_SECRET o se pide sin eco; nunca se imprime.
  No lee el archivo .env.
.PARAMETER Referencia
  Referencia del pago (TZ- y 32 caracteres hexadecimales). Obligatoria.
.PARAMETER MontoCentavos
  Monto del pago en centavos (por ejemplo 2000000 para el Plan Basico). Obligatorio.
.PARAMETER Estado
  Estado de la transaccion: APPROVED (por defecto), DECLINED, VOIDED, ERROR o PENDING.
.PARAMETER TransaccionId
  Id de la transaccion. Si no se indica se genera uno.
.PARAMETER BaseUrl
  URL de la aplicacion (debe ser local). Por defecto http://localhost:8080
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$Referencia,
    [Parameter(Mandatory = $true)][long]$MontoCentavos,
    [ValidateSet('APPROVED', 'DECLINED', 'VOIDED', 'ERROR', 'PENDING')][string]$Estado = 'APPROVED',
    [string]$TransaccionId,
    [string]$BaseUrl = 'http://localhost:8080'
)

$ErrorActionPreference = 'Stop'

# --- validaciones -----------------------------------------------------------------------------
try {
    $uri = [System.Uri]$BaseUrl.TrimEnd('/')
} catch {
    Write-Error 'BaseUrl no es una URL valida.'
    exit 1
}
if (@('localhost', '127.0.0.1', '[::1]', '::1') -notcontains $uri.Host) {
    Write-Error 'BaseUrl debe ser local (localhost o 127.0.0.1): el evento no se envia a otros equipos.'
    exit 1
}
if ($Referencia -notmatch '^[A-Za-z0-9-]{1,64}$') {
    Write-Error 'Referencia no valida: solo letras, digitos y guiones (maximo 64).'
    exit 1
}
if ($MontoCentavos -le 0) {
    Write-Error 'MontoCentavos debe ser mayor que cero.'
    exit 1
}
if ([string]::IsNullOrEmpty($TransaccionId)) {
    $TransaccionId = 'test-' + [guid]::NewGuid().ToString('N').Substring(0, 20)
}
if ($TransaccionId -notmatch '^[A-Za-z0-9-]{1,64}$') {
    Write-Error 'TransaccionId no valido: solo letras, digitos y guiones (maximo 64).'
    exit 1
}

# --- secreto: entorno o lectura sin eco; jamas se imprime ---------------------------------------
$secreto = $env:WOMPI_EVENTS_SECRET
if ([string]::IsNullOrEmpty($secreto)) {
    $segura = Read-Host -Prompt 'Secreto de eventos de Wompi (WOMPI_EVENTS_SECRET)' -AsSecureString
    $bstr = [System.Runtime.InteropServices.Marshal]::SecureStringToBSTR($segura)
    try {
        $secreto = [System.Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr)
    } finally {
        [System.Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
    }
}
if ([string]::IsNullOrEmpty($secreto)) {
    Write-Error 'No se indico el secreto de eventos.'
    exit 1
}

# --- evento y firma -----------------------------------------------------------------------------
$marca = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
$base = $TransaccionId + $Estado + $MontoCentavos.ToString([System.Globalization.CultureInfo]::InvariantCulture) + $marca.ToString([System.Globalization.CultureInfo]::InvariantCulture) + $secreto
$sha = [System.Security.Cryptography.SHA256]::Create()
try {
    $hash = $sha.ComputeHash([System.Text.Encoding]::UTF8.GetBytes($base))
} finally {
    $sha.Dispose()
}
$checksum = -join ($hash | ForEach-Object { $_.ToString('x2') })
$base = $null
$secreto = $null

$evento = [ordered]@{
    event       = 'transaction.updated'
    data        = [ordered]@{
        transaction = [ordered]@{
            id              = $TransaccionId
            amount_in_cents = $MontoCentavos
            reference       = $Referencia
            currency        = 'COP'
            status          = $Estado
        }
    }
    environment = 'test'
    signature   = [ordered]@{
        properties = @('transaction.id', 'transaction.status', 'transaction.amount_in_cents')
        checksum   = $checksum
    }
    timestamp   = $marca
}
$cuerpo = [System.Text.Encoding]::UTF8.GetBytes(($evento | ConvertTo-Json -Depth 6 -Compress))
$destino = $uri.GetLeftPart([System.UriPartial]::Authority) + '/api/pagos/webhook'

# --- envio --------------------------------------------------------------------------------------
try {
    $respuesta = Invoke-WebRequest -Method Post -Uri $destino -Body $cuerpo `
        -ContentType 'application/json; charset=utf-8' -UseBasicParsing
    Write-Host "Evento enviado: HTTP $([int]$respuesta.StatusCode). Transaccion $TransaccionId ($Estado)."
} catch {
    $codigo = $null
    if ($_.Exception.Response) {
        $codigo = [int]$_.Exception.Response.StatusCode
    }
    if ($codigo) {
        Write-Error "La aplicacion respondio HTTP $codigo. Revisa que la referencia, el monto y el secreto coincidan."
    } else {
        Write-Error 'No se pudo contactar la aplicacion. Verifica que este en ejecucion y que BaseUrl sea correcta.'
    }
    exit 1
}

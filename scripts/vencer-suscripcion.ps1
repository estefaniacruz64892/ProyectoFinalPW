<#
.SYNOPSIS
  Demuestra el impago: deja vencida la suscripcion de un usuario (solo perfil demo).
.DESCRIPTION
  Llama a POST /demo/vencer-suscripcion, que solo existe si la aplicacion corre con el perfil
  "demo", acepta unicamente origen loopback y exige la clave TIZA_DEMO_CLAVE. Pone vence_en = ahora
  sin tocar el estado: el acceso se pierde en la siguiente peticion del usuario.
  La clave se lee de la variable de entorno TIZA_DEMO_CLAVE o se pide sin eco; nunca se imprime.
.PARAMETER Correo
  Correo del usuario cuya suscripcion se vence.
.PARAMETER BaseUrl
  URL de la aplicacion (debe ser local). Por defecto http://localhost:8080
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$Correo,
    [string]$BaseUrl = 'http://localhost:8080'
)

$ErrorActionPreference = 'Stop'

try {
    $uri = [System.Uri]$BaseUrl.TrimEnd('/')
} catch {
    Write-Error 'BaseUrl no es una URL valida.'
    exit 1
}
if (@('localhost', '127.0.0.1', '[::1]', '::1') -notcontains $uri.Host) {
    Write-Error 'BaseUrl debe ser local (localhost o 127.0.0.1): la clave no se envia a otros equipos.'
    exit 1
}

$clave = $env:TIZA_DEMO_CLAVE
if ([string]::IsNullOrEmpty($clave)) {
    $segura = Read-Host -Prompt 'Clave de demostracion (TIZA_DEMO_CLAVE)' -AsSecureString
    $bstr = [System.Runtime.InteropServices.Marshal]::SecureStringToBSTR($segura)
    try {
        $clave = [System.Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr)
    } finally {
        [System.Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
    }
}
if ([string]::IsNullOrEmpty($clave)) {
    Write-Error 'No se indico la clave de demostracion.'
    exit 1
}

$cuerpo = [System.Text.Encoding]::UTF8.GetBytes((@{ email = $Correo } | ConvertTo-Json -Compress))
$destino = $uri.GetLeftPart([System.UriPartial]::Authority) + '/demo/vencer-suscripcion'

try {
    $respuesta = Invoke-RestMethod -Method Post -Uri $destino -Body $cuerpo `
        -ContentType 'application/json; charset=utf-8' -Headers @{ 'X-Demo-Clave' = $clave } -UseBasicParsing
    Write-Host "Suscripcion de $Correo vencida. vence_en = $($respuesta.vence_en)"
    Write-Host 'El estado sigue ACTIVA: el acceso lo decide vence_en. Recarga la pagina para ver el efecto.'
} catch {
    $codigo = $null
    if ($_.Exception.Response) {
        $codigo = [int]$_.Exception.Response.StatusCode
    }
    switch ($codigo) {
        404 { $msg = 'La aplicacion no esta en perfil demo, la clave del servidor falta o es corta (minimo 16), o el usuario no existe.' }
        403 { $msg = 'Clave de demostracion incorrecta.' }
        409 { $msg = 'El usuario no tiene una suscripcion activa.' }
        400 { $msg = 'Solicitud invalida (revisa el correo).' }
        default { $msg = 'No se pudo completar la solicitud (la aplicacion esta en marcha?).' }
    }
    Write-Error $msg
    exit 1
} finally {
    $clave = $null
}

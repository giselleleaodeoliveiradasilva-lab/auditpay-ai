<#
.SYNOPSIS
    Gera um token JWT HS256 para uso LOCAL (desenvolvimento e Docker Compose).

.DESCRIPTION
    Em produção, os tokens vêm do provedor OIDC configurado em JWT_ISSUER_URI, e este script não serve para nada.
    Usa a mesma chave e o mesmo emissor da aplicação: AUDITPAY_JWT_SECRET e AUDITPAY_JWT_ISSUER (com os mesmos
    padrões de desenvolvimento do application.properties).

.EXAMPLE
    $token = .\scripts\dev-token.ps1 -Sub analista-maria -Scopes "transactions:read transactions:review"
    curl.exe -H "Authorization: Bearer $token" "http://localhost:8080/api/v1/transactions?status=UNDER_ANALYSIS"
#>
param(
    [ValidatePattern('^[A-Za-z0-9._@:-]+$')]
    [string]$Sub = 'analista-local',
    [ValidatePattern('^[A-Za-z0-9: _.-]+$')]
    [string]$Scopes = 'transactions:write transactions:read transactions:review transactions:audit metrics:read',
    [ValidateRange(1, 86400)]
    [int]$TtlSeconds = 3600
)

$ErrorActionPreference = 'Stop'

$secret = if ($env:AUDITPAY_JWT_SECRET) { $env:AUDITPAY_JWT_SECRET } else { 'dev-only-insecure-secret-change-me-0123456789' }
$issuer = if ($env:AUDITPAY_JWT_ISSUER) { $env:AUDITPAY_JWT_ISSUER } else { 'auditpay-local' }

function ConvertTo-Base64Url([byte[]]$Bytes) {
    [Convert]::ToBase64String($Bytes).TrimEnd('=').Replace('+', '-').Replace('/', '_')
}

$utf8 = [System.Text.Encoding]::UTF8
$now = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
$header = ConvertTo-Base64Url $utf8.GetBytes('{"alg":"HS256","typ":"JWT"}')
$payloadJson = '{{"sub":"{0}","iss":"{1}","scope":"{2}","iat":{3},"exp":{4}}}' -f $Sub, $issuer, $Scopes, $now, ($now + $TtlSeconds)
$payload = ConvertTo-Base64Url $utf8.GetBytes($payloadJson)

$hmac = New-Object System.Security.Cryptography.HMACSHA256 (, $utf8.GetBytes($secret))
try {
    $signature = ConvertTo-Base64Url $hmac.ComputeHash($utf8.GetBytes("$header.$payload"))
} finally {
    $hmac.Dispose()
}

"$header.$payload.$signature"

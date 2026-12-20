# Starts the backend against the Neon branch configured in ../.env.local,
# translating its DATABASE_URL (postgresql://user:pass@host/db) into the
# SPRING_DATASOURCE_URL/USERNAME/PASSWORD env vars application.yml expects.

$envFile = Join-Path $PSScriptRoot "..\.env.local"
if (-not (Test-Path $envFile)) {
    Write-Error "$envFile not found - run 'neon init' first."
    exit 1
}

$line = Get-Content $envFile | Where-Object { $_ -match '^DATABASE_URL=' } | Select-Object -First 1
if (-not $line) {
    Write-Error "DATABASE_URL not found in $envFile"
    exit 1
}

$raw = ($line -replace '^DATABASE_URL=', '').Trim('"')
try {
    $uri = [Uri]$raw
} catch {
    Write-Error "Could not parse DATABASE_URL in $envFile"
    exit 1
}

$userInfoParts = $uri.UserInfo.Split(':', 2)
if ($userInfoParts.Count -ne 2) {
    Write-Error "DATABASE_URL in $envFile has no username:password"
    exit 1
}

$env:SPRING_DATASOURCE_URL = "jdbc:postgresql://$($uri.Host)$($uri.AbsolutePath)?sslmode=require"
$env:SPRING_DATASOURCE_USERNAME = [Uri]::UnescapeDataString($userInfoParts[0])
$env:SPRING_DATASOURCE_PASSWORD = [Uri]::UnescapeDataString($userInfoParts[1])

. (Join-Path $PSScriptRoot "load-env.ps1")

mvn -f (Join-Path $PSScriptRoot "pom.xml") spring-boot:run "-Dspring-boot.run.profiles=local"

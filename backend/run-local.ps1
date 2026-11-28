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
if ($raw -notmatch '^postgresql://(?<user>[^:]+):(?<pass>[^@]+)@(?<host>[^/]+)/(?<db>[^?]+)') {
    Write-Error "Could not parse DATABASE_URL in $envFile"
    exit 1
}

$env:SPRING_DATASOURCE_URL = "jdbc:postgresql://$($Matches.host)/$($Matches.db)?sslmode=require"
$env:SPRING_DATASOURCE_USERNAME = $Matches.user
$env:SPRING_DATASOURCE_PASSWORD = $Matches.pass

mvn -f (Join-Path $PSScriptRoot "pom.xml") spring-boot:run

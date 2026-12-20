# Loads the Bungie and token-encryption env vars from backend/.env.local
# (gitignored; copy .env.example to create it). Dot-sourced by both run
# scripts just before `mvn`. Values from the file overwrite anything already
# set in the shell. Throws (stopping the calling script, exit code 1) if the
# file or any required value is missing - `exit` would only leave this
# dot-sourced script, not the caller. Never prints values.

$requiredEnvVars = 'BUNGIE_CLIENT_ID', 'BUNGIE_CLIENT_SECRET', 'BUNGIE_API_KEY', 'TOKEN_ENCRYPTION_KEY'
$localEnvFile = Join-Path $PSScriptRoot ".env.local"
$exampleEnvFile = Join-Path $PSScriptRoot ".env.example"

if (-not (Test-Path $localEnvFile)) {
    throw "$localEnvFile not found - copy $exampleEnvFile to it and fill in the values."
}

$localEnvValues = @{}
foreach ($entry in Get-Content $localEnvFile) {
    $entry = $entry.Trim()
    if ($entry -eq '' -or $entry.StartsWith('#')) { continue }

    $parts = $entry.Split('=', 2)
    if ($parts.Count -ne 2) { continue }

    $key = $parts[0].Trim()
    if ($requiredEnvVars -notcontains $key) { continue }

    $value = $parts[1].Trim()
    if ($value.Length -ge 2 -and ($value[0] -eq '"' -or $value[0] -eq "'") -and $value[-1] -eq $value[0]) {
        $value = $value.Substring(1, $value.Length - 2)
    }
    $localEnvValues[$key] = $value
}

$missingEnvVars = $requiredEnvVars | Where-Object { -not $localEnvValues[$_] }
if ($missingEnvVars) {
    throw "Missing or empty in ${localEnvFile}: $($missingEnvVars -join ', ')"
}

foreach ($key in $requiredEnvVars) {
    Set-Item -Path "Env:$key" -Value $localEnvValues[$key]
}

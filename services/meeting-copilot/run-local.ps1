# Local dev only. Loads the repo root's .env into this process's environment
# (values are never printed), brings up docker-compose.yml's Postgres, and
# starts the app with `mvn spring-boot:run`. Maven does not auto-load .env,
# so without this script CRM_DB_URL etc. would be blank and the app would
# fail to start against a real database.

$ErrorActionPreference = "Stop"
$repoRoot = Resolve-Path (Join-Path $PSScriptRoot "..\..")
$envFile = Join-Path $repoRoot ".env"

if (-not (Test-Path $envFile)) {
    Write-Error "No .env found at $envFile - copy .env.example to .env and fill in your values first."
    exit 1
}

Get-Content $envFile | ForEach-Object {
    $line = $_.Trim()
    if ($line -eq "" -or $line.StartsWith("#")) { return }
    $pair = $line -split "=", 2
    if ($pair.Length -eq 2) {
        [System.Environment]::SetEnvironmentVariable($pair[0].Trim(), $pair[1].Trim(), "Process")
    }
}

Write-Host "Loaded .env into the process environment (values not shown)."

Write-Host "Starting local Postgres (docker compose)..."
docker compose -f (Join-Path $PSScriptRoot "docker-compose.yml") up -d

Write-Host "Waiting for Postgres to accept connections..."
Start-Sleep -Seconds 3

Write-Host "Starting meeting-copilot (mvn spring-boot:run, local profile - seeds demo data)..."
Push-Location $PSScriptRoot
try {
    mvn spring-boot:run "-Dspring-boot.run.profiles=local"
} finally {
    Pop-Location
}

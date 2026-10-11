# Local dev only. Loads the repo root's .env into this process's environment
# (values are never printed), brings up docker-compose.yml's Postgres, and
# starts the app with `mvn spring-boot:run`. Maven does not auto-load .env,
# so without this script CRM_DB_URL etc. would be blank and the app would
# fail to start against a real database.
#
# The copilot has no demo or stub mode. It signs callers in against a real
# Cognito pool and reads real CRM data, so the required values below must be
# set; this script says which are missing instead of letting Spring fail late.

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

# Local only: the deployed service listens on 8080, but the frontend's dev proxy
# (MEETING_COPILOT_URL) and the other CRM services' local ports expect 8084 here.
if (-not [System.Environment]::GetEnvironmentVariable("SERVER_PORT", "Process")) {
    [System.Environment]::SetEnvironmentVariable("SERVER_PORT", "8084", "Process")
}

$required = @(
    "CRM_DB_URL", "CRM_DB_USERNAME", "CRM_DB_PASSWORD",
    "CRM_COPILOT_COGNITO_ISSUER_URI", "CRM_COPILOT_COGNITO_JWK_SET_URI", "CRM_COPILOT_COGNITO_ALLOWED_CLIENT_IDS",
    "CRM_CLIENT_MANAGEMENT_BASE_URL", "CRM_ACCOUNT_MANAGEMENT_BASE_URL",
    "CRM_COPILOT_CREDENTIAL_ENCRYPTION_KEY",
    "CRM_COPILOT_AI_API_KEY"
)
$missing = $required | Where-Object { -not [System.Environment]::GetEnvironmentVariable($_, "Process") }
if ($missing) {
    Write-Error ("Set these in .env before starting: " + ($missing -join ", "))
    exit 1
}

Write-Host "Starting local Postgres (docker compose)..."
docker compose -f (Join-Path $PSScriptRoot "docker-compose.yml") up -d

Write-Host "Waiting for Postgres to accept connections..."
Start-Sleep -Seconds 3

Write-Host "Starting meeting-copilot on port $([System.Environment]::GetEnvironmentVariable('SERVER_PORT', 'Process')) (mvn spring-boot:run)..."
Push-Location $PSScriptRoot
try {
    mvn spring-boot:run
} finally {
    Pop-Location
}

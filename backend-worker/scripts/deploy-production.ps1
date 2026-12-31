$ErrorActionPreference = 'Stop'
Set-Location (Split-Path -Parent $PSScriptRoot)

Write-Host "=== [1/6] Checking Cloudflare Wrangler authentication ===" -ForegroundColor Cyan
$whoami = npx wrangler whoami 2>&1 | Out-String
if ($whoami -match "not authenticated") {
    Write-Host "Not logged in yet. Opening browser for Cloudflare OAuth login..." -ForegroundColor Yellow
    npx wrangler login
    if ($LASTEXITCODE -ne 0) { throw "Cloudflare login cancelled or failed." }
}

Write-Host "=== [2/6] Ensuring Cloudflare D1 database 'phev_copilot_db' exists ===" -ForegroundColor Cyan
$d1ListRaw = npx wrangler d1 list --json 2>$null | Out-String
$d1List = if ($d1ListRaw.Trim().StartsWith("[")) { $d1ListRaw | ConvertFrom-Json } else { @() }
$dbEntry = $d1List | Where-Object { $_.name -eq "phev_copilot_db" } | Select-Object -First 1

if (-not $dbEntry) {
    Write-Host "Creating remote D1 database 'phev_copilot_db'..." -ForegroundColor Yellow
    npx wrangler d1 create phev_copilot_db | Out-Host
    if ($LASTEXITCODE -ne 0) { throw "Failed to create D1 database." }
    $d1List = (npx wrangler d1 list --json | Out-String) | ConvertFrom-Json
    $dbEntry = $d1List | Where-Object { $_.name -eq "phev_copilot_db" } | Select-Object -First 1
}
if (-not $dbEntry -or -not $dbEntry.uuid) {
    throw "Could not resolve uuid for D1 database 'phev_copilot_db'."
}
$dbId = $dbEntry.uuid
Write-Host "Resolved D1 database_id: $dbId" -ForegroundColor Green

$tomlPath = Join-Path (Get-Location) "wrangler.toml"
$tomlContent = Get-Content $tomlPath -Raw
if ($tomlContent -match 'database_id\s*=\s*"REPLACE_WITH_YOUR_D1_DATABASE_ID"') {
    $tomlContent = $tomlContent -replace 'database_id\s*=\s*"REPLACE_WITH_YOUR_D1_DATABASE_ID"', "database_id = `"$dbId`""
    Set-Content -Path $tomlPath -Value $tomlContent -NoNewline
    Write-Host "Updated wrangler.toml with production D1 database_id." -ForegroundColor Green
}

Write-Host "=== [3/6] Applying remote D1 schema & seed migrations ===" -ForegroundColor Cyan
$env:CI = "true"
npx wrangler d1 migrations apply phev_copilot_db --remote
if ($LASTEXITCODE -ne 0) { throw "Remote D1 migration failed." }

Write-Host "=== [4/6] Deploying Cloudflare Worker & Cron Triggers ===" -ForegroundColor Cyan
$deployOut = npx wrangler deploy 2>&1 | Out-String
Write-Host $deployOut
if ($LASTEXITCODE -ne 0) { throw "wrangler deploy failed." }

if (Test-Path ".dev.vars") {
    Write-Host "=== [5/6] Syncing encrypted secrets from .dev.vars ===" -ForegroundColor Cyan
    npx wrangler secret bulk .dev.vars
    if ($LASTEXITCODE -ne 0) { throw "wrangler secret bulk failed." }
} else {
    Write-Warning ".dev.vars not found; skipped secret bulk upload."
}

$workerUrl = $null
if ($deployOut -match "(https://[a-zA-Z0-9._-]+\.workers\.dev)") {
    $workerUrl = $Matches[1]
}

if ($workerUrl) {
    Write-Host "=== [6/6] Verifying live production endpoints at $workerUrl ===" -ForegroundColor Cyan
    Start-Sleep -Seconds 2
    $health = Invoke-RestMethod -Uri "$workerUrl/health" -TimeoutSec 10
    $sync = Invoke-RestMethod -Uri "$workerUrl/v1/sync/static" -TimeoutSec 10
    Write-Host ("LIVE /health -> " + ($health | ConvertTo-Json -Compress)) -ForegroundColor Green
    Write-Host ("LIVE /v1/sync/static -> version=$($sync.version), alertPoints=$($sync.alertPoints.Count), tariffs=$($sync.evOperatorTariffs.Count)") -ForegroundColor Green
    Write-Host ""
    Write-Host "Deployment complete! Paste this URL in Android App -> Settings -> Cloudflare Worker API URL:" -ForegroundColor Cyan
    Write-Host "  $workerUrl/" -ForegroundColor Yellow
} else {
    Write-Host "Deployment complete! Check your Cloudflare dashboard for the Worker URL." -ForegroundColor Green
}

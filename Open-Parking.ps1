param([switch]$NoBrowser)
$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
if (-not (Get-Command docker.exe -ErrorAction SilentlyContinue)) {
    throw 'Install Docker Desktop or use the standalone Start-Parking.cmd instead.'
}
try { docker.exe info --format '{{.ServerVersion}}' 2>&1 | Out-Null } catch { Write-Host 'Checking the Docker engine...' }
if ($LASTEXITCODE -ne 0) {
    Write-Host 'Starting Docker Desktop...'
    docker.exe desktop start --timeout 150
    if ($LASTEXITCODE -ne 0) { throw 'Please open Docker Desktop, then run this shortcut again.' }
}
$config = docker.exe compose config --format json | ConvertFrom-Json
if ($LASTEXITCODE -ne 0 -or -not $config) { throw 'Cannot read compose.yaml.' }
$base = 'http://127.0.0.1:' + $config.services.app.ports[0].published
$all = @(docker.exe compose ps -a --services)
if ($LASTEXITCODE -ne 0) { throw 'Unable to inspect the parking services.' }
$missing = @('mysql','redis','kafka','app' | Where-Object { $_ -notin $all })
if ($missing.Count -eq 0) {
    $running = @(docker.exe compose ps --services --status running)
    if ($running.Count -lt 4) {
        Write-Host 'Starting the existing parking containers...'
        docker.exe compose start
        if ($LASTEXITCODE -ne 0) { throw 'Could not start the parking services.' }
    }
} else {
    if (-not (Test-Path target/parking.jar)) {
        powershell.exe -NoProfile -File .\Build-Local.ps1
        if ($LASTEXITCODE -ne 0) { throw 'Build failed. Check Maven and JDK 17+.' }
    }
    docker.exe compose up -d --no-recreate --build
    if ($LASTEXITCODE -ne 0) { throw 'Check Docker and port availability.' }
}
Write-Host "Checking $base ..."
$deadline = (Get-Date).AddSeconds(120)
do {
    try {
        $health = Invoke-RestMethod "$base/actuator/health/readiness" -TimeoutSec 3
        $lots = Invoke-RestMethod "$base/api/lots" -TimeoutSec 3
        if ($health.status -eq 'UP' -and $lots.Count -gt 0 -and $lots[0].district) {
            Write-Host "Ready at $base/ ($($lots.Count) garages)"
            if (-not $NoBrowser) { Start-Process "$base/" }
            exit 0
        }
    } catch { Start-Sleep -Seconds 1 }
    Start-Sleep -Seconds 1
} while ((Get-Date) -lt $deadline)
docker.exe compose ps
throw 'Parking is not ready. Check docker compose logs --tail 50 app.'

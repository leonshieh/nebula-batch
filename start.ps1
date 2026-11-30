<#
.SYNOPSIS
    One-click launcher for the Nebula batch-job stack (Windows / PowerShell).

.DESCRIPTION
    1. checks Docker + Compose
    2. creates .env from .env.example on first run
    3. builds & starts backend / frontend（NebulaGraph 为外部集群，经 nebula.yaml 连接）
    4. waits for backend health
    5. imports mock data on first run (or when -Reinit is given)

.EXAMPLE
    .\start.ps1
    .\start.ps1 -Reinit        # drop space and re-import all data
    .\start.ps1 -SkipBuild     # start without rebuilding images
#>
[CmdletBinding()]
param(
    [switch]$Reinit,
    [switch]$SkipBuild
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Definition
Set-Location $root

$script:legacy = $false

function Invoke-Compose {
    param([string[]]$ComposeArgs)
    if ($script:legacy) {
        & docker-compose @ComposeArgs
    } else {
        $all = @('compose') + $ComposeArgs
        & docker @all
    }
    if ($LASTEXITCODE -ne 0) {
        throw "docker compose failed with exit code $LASTEXITCODE (args: $($ComposeArgs -join ' '))"
    }
}

Write-Host '==============================================' -ForegroundColor Cyan
Write-Host ' Nebula batch-job manager - launcher' -ForegroundColor Cyan
Write-Host '==============================================' -ForegroundColor Cyan

# ---------- 1. docker ----------
if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
    throw 'Docker not found. Install Docker Desktop (with WSL2 backend) and retry.'
}
& docker info *> $null
if ($LASTEXITCODE -ne 0) {
    throw 'Docker daemon is not running. Start Docker Desktop first.'
}
& docker compose version *> $null
if ($LASTEXITCODE -ne 0) {
    $script:legacy = $true
    if (-not (Get-Command docker-compose -ErrorAction SilentlyContinue)) {
        throw 'Neither "docker compose" nor "docker-compose" is available.'
    }
}

# ---------- 2. .env ----------
if (-not (Test-Path '.env')) {
    Copy-Item '.env.example' '.env'
    Write-Host '[env] created .env from .env.example' -ForegroundColor Yellow
}

$envMap = @{}
Get-Content '.env' | Where-Object { $_ -match '^\s*[^#\s].*=' } | ForEach-Object {
    $kv = $_ -split '=', 2
    $envMap[$kv[0].Trim()] = $kv[1].Trim()
}
$apiPort = '8080'
$webPort = '80'
if ($envMap.ContainsKey('API_PORT') -and $envMap['API_PORT']) { $apiPort = $envMap['API_PORT'] }
if ($envMap.ContainsKey('WEB_PORT') -and $envMap['WEB_PORT']) { $webPort = $envMap['WEB_PORT'] }

# ---------- 3. up ----------
if ($SkipBuild) {
    Write-Host '[1/4] starting containers (no rebuild)...' -ForegroundColor Green
    Invoke-Compose @('up', '-d') | Out-Host
} else {
    Write-Host '[1/4] building images (first run downloads maven/npm deps, 5-15 min)...' -ForegroundColor Green
    Invoke-Compose @('up', '-d', '--build') | Out-Host
}

# ---------- 4. health ----------
Write-Host "[2/4] waiting for backend health on :$apiPort (up to 6 min)..." -ForegroundColor Green
$deadline = (Get-Date).AddMinutes(6)
$healthy = $false
while ((Get-Date) -lt $deadline) {
    try {
        $h = Invoke-RestMethod -Uri "http://127.0.0.1:$apiPort/api/health" -TimeoutSec 5
        if ($h.status -eq 'healthy') { $healthy = $true; break }
    } catch { }
    Start-Sleep -Seconds 5
}
if (-not $healthy) {
    Write-Host '[error] backend is not healthy. Check logs:' -ForegroundColor Red
    Write-Host "        docker compose logs --tail 80 backend" -ForegroundColor Red
    exit 1
}
Write-Host '[ok] backend is healthy' -ForegroundColor Green

# ---------- 5. data ----------
$needInit = $Reinit.IsPresent
if (-not $needInit) {
    try {
        $body = '{"projectName":"ENGINEER_A"}'
        $g = Invoke-RestMethod -Method Post -Uri "http://127.0.0.1:$apiPort/api/subsystem/topology/graph" -Body $body -ContentType 'application/json' -TimeoutSec 60
        if (-not $g.nodes -or $g.nodes.Count -eq 0) { $needInit = $true }
    } catch {
        $needInit = $true
    }
}

if ($needInit) {
    Write-Host '[3/4] building importer image...' -ForegroundColor Green
    Invoke-Compose @('--profile', 'init', 'build', 'importer') | Out-Host
    Write-Host '[3/4] importing mock data (about 3-6 min, do not interrupt)...' -ForegroundColor Green
    Invoke-Compose @('--profile', 'init', 'run', '--rm', 'importer') | Out-Host
} else {
    Write-Host '[3/4] data already present, skip import (use -Reinit to force)' -ForegroundColor Yellow
}

# ---------- 6. summary ----------
Write-Host '[4/4] done.' -ForegroundColor Green
Write-Host ''
Write-Host '  Frontend : http://localhost' -NoNewline
if ($webPort -ne '80') { Write-Host ":$webPort" } else { Write-Host '' }
Write-Host "  Backend  : http://localhost:$apiPort/api/health"
Write-Host '  Graphd   : 外部 NebulaGraph 集群（见 nebula.yaml）'
Write-Host ''
Write-Host '  Tips: .\verify.ps1 to smoke-test, .\stop.ps1 to stop, .\start.ps1 -Reinit to reload data'

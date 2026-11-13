<#
.SYNOPSIS
    Smoke test for the deployed stack (health / search / trace / topology).

.EXAMPLE
    .\verify.ps1
    .\verify.ps1 -ApiPort 8080
#>
[CmdletBinding()]
param([int]$ApiPort = 8080)

$ErrorActionPreference = 'Stop'
Set-Location (Split-Path -Parent $MyInvocation.MyCommand.Definition)

if (Test-Path '.env') {
    Get-Content '.env' | Where-Object { $_ -match '^API_PORT=' } | ForEach-Object {
        $ApiPort = [int]($_ -split '=', 2)[1].Trim()
    }
}

$base = "http://127.0.0.1:$ApiPort"
$failed = 0

function Step {
    param([string]$Name, [scriptblock]$Action)
    try {
        $result = & $Action
        Write-Host ("  [PASS] {0,-28} {1}" -f $Name, $result) -ForegroundColor Green
    } catch {
        $script:failed++
        Write-Host ("  [FAIL] {0,-28} {1}" -f $Name, $_.Exception.Message) -ForegroundColor Red
    }
}

function PostJson {
    param([string]$Path, [string]$Json, [int]$TimeoutSec = 120)
    return Invoke-RestMethod -Method Post -Uri "$base$Path" -Body $Json -ContentType 'application/json; charset=utf-8' -TimeoutSec $TimeoutSec
}

Write-Host ''
Write-Host "=== Smoke test against $base ===" -ForegroundColor Cyan

$jobName = $null
$nodes = 0
$edges = 0

Step 'GET /api/health' {
    $h = Invoke-RestMethod -Uri "$base/api/health" -TimeoutSec 10
    if ($h.status -ne 'healthy') { throw "status=$($h.status)" }
    return "service=$($h.service)"
}

Step 'POST /api/subsystem/topology/graph' {
    $g = PostJson '/api/subsystem/topology/graph' '{"projectName":"ENGINEER_A"}'
    $script:nodes = @($g.nodes).Count
    $script:edges = @($g.edges).Count
    if ($script:nodes -eq 0) { throw 'no nodes returned (data not imported?)' }
    return "nodes=$($script:nodes) edges=$($script:edges)"
}

Step 'POST /api/jobs/search' {
    $r = PostJson '/api/jobs/search' '{"projectName":"ENGINEER_A","page":1,"pageSize":5}'
    if ($r.total -eq 0) { throw 'total=0' }
    if (@($r.jobs).Count -gt 0) { $script:jobName = $r.jobs[0].jobName }
    return "total=$($r.total) first=$($script:jobName)"
}

Step 'POST /api/jobs/trace' {
    if (-not $script:jobName) { throw 'no job name from search step' }
    $json = '{"jobName":"' + $script:jobName + '","projectName":"ENGINEER_A","upstreamMaxLength":3,"downstreamMaxLength":3}'
    $t = PostJson '/api/jobs/trace' $json
    return "up=$($t.upstreamPathCount) down=$($t.downstreamPathCount)"
}

Step 'POST /api/jobs/topology/graph' {
    if (-not $script:jobName) { throw 'no job name from search step' }
    $json = '{"jobName":"' + $script:jobName + '","projectName":"ENGINEER_A","upstreamMaxLength":3,"downstreamMaxLength":3}'
    $g = PostJson '/api/jobs/topology/graph' $json
    return "nodes=$(@($g.nodes).Count) edges=$(@($g.edges).Count)"
}

Step 'POST /api/files/search' {
    $r = PostJson '/api/files/search' '{"page":1,"pageSize":5}'
    if ($r.total -eq 0) { throw 'total=0' }
    return "total=$($r.total)"
}

Step 'POST /api/files/export/csv' {
    $resp = Invoke-WebRequest -Method Post -Uri "$base/api/files/export/csv" -Body '{"fileName":""}' -ContentType 'application/json' -TimeoutSec 120 -UseBasicParsing
    if ($resp.StatusCode -ne 200) { throw "http=$($resp.StatusCode)" }
    return "bytes=$($resp.RawContentLength)"
}

Write-Host ''
if ($failed -gt 0) {
    Write-Host "=== $failed check(s) failed ===" -ForegroundColor Red
    exit 1
}
Write-Host '=== all checks passed ===' -ForegroundColor Green
exit 0

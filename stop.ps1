<#
.SYNOPSIS
    Stop the stack. Add -Purge to also delete graph data volumes.
#>
[CmdletBinding()]
param([switch]$Purge)

$ErrorActionPreference = 'Stop'
Set-Location (Split-Path -Parent $MyInvocation.MyCommand.Definition)

$script:legacy = $false
& docker compose version *> $null
if ($LASTEXITCODE -ne 0) { $script:legacy = $true }

function Invoke-Compose {
    param([string[]]$ComposeArgs)
    if ($script:legacy) { & docker-compose @ComposeArgs }
    else { $all = @('compose') + $ComposeArgs; & docker @all }
}

if ($Purge) {
    Write-Host '[stop] removing containers and volumes (all graph data will be lost)...' -ForegroundColor Yellow
    Invoke-Compose @('down', '-v', '--remove-orphans')
} else {
    Write-Host '[stop] stopping containers (data kept in named volumes)...' -ForegroundColor Yellow
    Invoke-Compose @('down', '--remove-orphans')
}
Write-Host '[ok] stopped' -ForegroundColor Green

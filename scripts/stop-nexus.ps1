<#
.SYNOPSIS
  Stops Nexus services started by start-nexus.ps1.
.DESCRIPTION
  Kills each recorded PID together with its child processes (npm starts node children, for example).
  It only touches PIDs that start-nexus.ps1 recorded, never other java/python/node processes.
.EXAMPLE
  .\scripts\stop-nexus.ps1 -Only frontend
#>
param(
    [ValidateSet('qdrant', 'backend', 'ai', 'frontend')]
    [string[]]$Only = @('qdrant', 'backend', 'ai', 'frontend')
)
$root = Split-Path -Parent $PSScriptRoot
$pidFile = Join-Path $root 'logs\nexus.pids.json'
if (-not (Test-Path $pidFile)) { Write-Host 'No recorded Nexus processes.'; return }

$pids = @{}
(Get-Content $pidFile -Raw | ConvertFrom-Json).PSObject.Properties | ForEach-Object { $pids[$_.Name] = $_.Value }

foreach ($name in $Only) {
    if (-not $pids.ContainsKey($name)) { continue }
    $id = $pids[$name]
    if (Get-Process -Id $id -ErrorAction SilentlyContinue) {
        taskkill /PID $id /T /F | Out-Null
        Write-Host "stopped $name (pid $id)"
    } else {
        Write-Host "$name (pid $id) was not running"
    }
    $pids.Remove($name)
}
if ($pids.Count -eq 0) { Remove-Item $pidFile } else { $pids | ConvertTo-Json | Set-Content -Encoding utf8 $pidFile }

<#
.SYNOPSIS
  Stops monitoring components started by start-observability.ps1. The Nexus application is not touched.
.DESCRIPTION
  Only PIDs recorded in logs\observability.pids.json are stopped, never other processes. Data is kept.
.EXAMPLE
  .\scripts\stop-observability.ps1 -Only tempo
#>
param(
    [ValidateSet('prometheus', 'loki', 'tempo', 'alloy', 'grafana', 'postgres-exporter')]
    [string[]]$Only = @('grafana', 'alloy', 'postgres-exporter', 'prometheus', 'tempo', 'loki')
)
$root = Split-Path -Parent $PSScriptRoot
$pidFile = Join-Path $root 'logs\observability.pids.json'
if (-not (Test-Path $pidFile)) { Write-Host 'No recorded monitoring processes.'; return }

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

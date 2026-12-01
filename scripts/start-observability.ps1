<#
.SYNOPSIS
  Starts the native monitoring stack (docs/OBSERVABILITY.md) in the background and waits until it is ready.
.DESCRIPTION
  Independent of start-nexus.ps1: the application runs fine without monitoring, and monitoring can be started,
  stopped or restarted without touching the application.

  Default components: prometheus, loki, alloy, grafana (about 500 MB of RAM together).
  Optional, start them explicitly:  tempo (traces, ~150 MB), postgres-exporter (needs a monitoring role).

  Everything binds to 127.0.0.1. Data lives OUTSIDE the repository and OneDrive, in %LOCALAPPDATA%\Nexus\<name>
  (override the root with NEXUS_OBSERVABILITY_DATA), with bounded retention: Prometheus 7 days / 1 GB,
  Loki 3 days, Tempo 2 days. Process logs: logs\observability\<name>.log; PIDs: logs\observability.pids.json.

  Only the .env keys a component needs are read, and each value is given to that one process only: the JWT
  secret, database password etc. are never passed to Grafana, Loki or the others.
    NEXUS_GRAFANA_ADMIN_PASSWORD               required for grafana (applied when Grafana creates its database)
    NEXUS_DB_MONITOR_USER / _PASSWORD          required for postgres-exporter
.PARAMETER Only
  Components to start (dependencies are not implied; start Loki before Alloy for logs to flow at once).
.EXAMPLE
  .\scripts\start-observability.ps1
  .\scripts\start-observability.ps1 -Only tempo
#>
param(
    [ValidateSet('prometheus', 'loki', 'tempo', 'alloy', 'grafana', 'postgres-exporter')]
    [string[]]$Only = @('prometheus', 'loki', 'alloy', 'grafana')
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$tools = Join-Path $root 'tools'
$config = Join-Path $root 'infra\observability'
$logs = Join-Path $root 'logs'
$procLogs = Join-Path $logs 'observability'
New-Item -ItemType Directory -Force $procLogs | Out-Null
$pidFile = Join-Path $logs 'observability.pids.json'
$dataRoot = if ($env:NEXUS_OBSERVABILITY_DATA) { $env:NEXUS_OBSERVABILITY_DATA } else { "$env:LOCALAPPDATA\Nexus" }

# ---- Read only the needed keys from .env (values are never printed) ----
$dotenv = @{}
$envFile = Join-Path $root '.env'
if (Test-Path $envFile) {
    foreach ($line in Get-Content $envFile) {
        if ($line -match '^\s*(NEXUS_GRAFANA_ADMIN_PASSWORD|NEXUS_DB_MONITOR_USER|NEXUS_DB_MONITOR_PASSWORD)\s*=\s*(.*)\s*$') {
            $dotenv[$Matches[1]] = $Matches[2].Trim().Trim('"')
        }
    }
}
function Get-Setting($name) {
    $fromProcess = [Environment]::GetEnvironmentVariable($name, 'Process')
    if ($fromProcess) { return $fromProcess }
    return $dotenv[$name]
}

$pids = @{}
if (Test-Path $pidFile) {
    (Get-Content $pidFile -Raw | ConvertFrom-Json).PSObject.Properties | ForEach-Object { $pids[$_.Name] = $_.Value }
}

function Assert-Installed($name, $exe) {
    if (-not (Test-Path $exe)) { throw "$name is not installed. Run .\scripts\install-observability.ps1 -Only $name first." }
}

function Test-Running($name) {
    return $pids.ContainsKey($name) -and (Get-Process -Id $pids[$name] -ErrorAction SilentlyContinue)
}

# Starts one process with extra environment variables that ONLY it receives (they are removed again afterwards).
function Start-Component($name, $exe, [string[]]$arguments, $workDir, [hashtable]$environment) {
    if (Test-Running $name) { Write-Host "$name already running (pid $($pids[$name]))"; return $false }
    $previous = @{}
    foreach ($key in $environment.Keys) {
        $previous[$key] = [Environment]::GetEnvironmentVariable($key, 'Process')
        [Environment]::SetEnvironmentVariable($key, $environment[$key], 'Process')
    }
    try {
        $proc = Start-Process -FilePath $exe -ArgumentList $arguments -WorkingDirectory $workDir -WindowStyle Hidden `
            -PassThru -RedirectStandardOutput (Join-Path $procLogs "$name.log") `
            -RedirectStandardError (Join-Path $procLogs "$name.err.log")
    } finally {
        foreach ($key in $environment.Keys) { [Environment]::SetEnvironmentVariable($key, $previous[$key], 'Process') }
    }
    $pids[$name] = $proc.Id
    Write-Host "started $name (pid $($proc.Id))"
    return $true
}

function Wait-Ready($name, $url, $timeoutSeconds) {
    $deadline = (Get-Date).AddSeconds($timeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        try {
            $r = Invoke-WebRequest -UseBasicParsing -TimeoutSec 3 $url
            if ($r.StatusCode -eq 200) { Write-Host "$name is ready at $url" -ForegroundColor Green; return }
        } catch { Start-Sleep -Milliseconds 1000 }
    }
    Write-Warning "$name was not ready within ${timeoutSeconds}s. See logs\observability\$name.err.log"
}

function Get-DataDir($name) {
    $dir = Join-Path $dataRoot $name
    New-Item -ItemType Directory -Force $dir | Out-Null
    return $dir
}

# Go programs honour GOMEMLIMIT: a soft heap limit that makes the GC work harder instead of growing past it.
$started = @()

if ('loki' -in $Only) {
    $exe = "$tools\loki\loki.exe"; Assert-Installed 'loki' $exe
    $data = (Get-DataDir 'loki') -replace '\\', '/'
    if (Start-Component 'loki' $exe @("-config.file=`"$config\loki\loki.yml`"", '-config.expand-env=true') $tools `
            @{ NEXUS_LOKI_DATA = $data; GOMEMLIMIT = '200MiB' }) { $started += 'loki' }
}
if ('tempo' -in $Only) {
    $exe = "$tools\tempo\tempo.exe"; Assert-Installed 'tempo' $exe
    $data = (Get-DataDir 'tempo') -replace '\\', '/'
    if (Start-Component 'tempo' $exe @("-config.file=`"$config\tempo\tempo.yml`"", '-config.expand-env=true') $tools `
            @{ NEXUS_TEMPO_DATA = $data; GOMEMLIMIT = '200MiB' }) { $started += 'tempo' }
}
if ('prometheus' -in $Only) {
    $exe = "$tools\prometheus\prometheus.exe"; Assert-Installed 'prometheus' $exe
    $data = Get-DataDir 'prometheus'
    $arguments = @("--config.file=`"$config\prometheus\prometheus.yml`"", "--storage.tsdb.path=`"$data`"",
        '--storage.tsdb.retention.time=7d', '--storage.tsdb.retention.size=1GB',
        '--web.listen-address=127.0.0.1:9090')
    if (Start-Component 'prometheus' $exe $arguments "$config\prometheus" @{ GOMEMLIMIT = '256MiB' }) { $started += 'prometheus' }
}
if ('postgres-exporter' -in $Only) {
    $exe = "$tools\postgres-exporter\postgres_exporter.exe"; Assert-Installed 'postgres-exporter' $exe
    $user = Get-Setting 'NEXUS_DB_MONITOR_USER'; $password = Get-Setting 'NEXUS_DB_MONITOR_PASSWORD'
    if (-not $user -or -not $password) {
        Write-Warning 'postgres-exporter skipped: set NEXUS_DB_MONITOR_USER and NEXUS_DB_MONITOR_PASSWORD in .env (see docs/OBSERVABILITY.md).'
    } else {
        $environment = @{
            DATA_SOURCE_URI  = 'localhost:5432/nexus?sslmode=disable'
            DATA_SOURCE_USER = $user
            DATA_SOURCE_PASS = $password
            GOMEMLIMIT       = '64MiB'
        }
        if (Start-Component 'postgres-exporter' $exe @('--web.listen-address=127.0.0.1:9187') $tools $environment) {
            $started += 'postgres-exporter'
        }
    }
}
if ('alloy' -in $Only) {
    $exe = "$tools\alloy\alloy.exe"; Assert-Installed 'alloy' $exe
    $data = Get-DataDir 'alloy'
    $arguments = @('run', "`"$config\alloy\config.alloy`"", '--server.http.listen-addr=127.0.0.1:12345',
        "--storage.path=`"$data`"", '--disable-reporting')
    if (Start-Component 'alloy' $exe $arguments $tools @{ NEXUS_LOG_DIR = ($logs -replace '\\', '/'); GOMEMLIMIT = '128MiB' }) {
        $started += 'alloy'
    }
}
if ('grafana' -in $Only) {
    $home_ = "$tools\grafana"; $exe = "$home_\bin\grafana.exe"; Assert-Installed 'grafana' $exe
    $password = Get-Setting 'NEXUS_GRAFANA_ADMIN_PASSWORD'
    if (-not $password -or $password.Length -lt 12 -or $password -like 'change-me*') {
        throw 'Set NEXUS_GRAFANA_ADMIN_PASSWORD (12+ characters) in .env first; see .env.example.'
    }
    $data = Get-DataDir 'grafana'
    $environment = @{
        GF_SERVER_HTTP_ADDR                         = '127.0.0.1'
        GF_SERVER_HTTP_PORT                         = '3001'
        GF_PATHS_DATA                               = $data
        GF_PATHS_LOGS                               = "$data\log"
        GF_PATHS_PLUGINS                            = "$data\plugins"
        GF_PATHS_PROVISIONING                       = "$config\grafana\provisioning"
        NEXUS_GRAFANA_DASHBOARDS                    = "$config\grafana\dashboards"
        GF_DASHBOARDS_DEFAULT_HOME_DASHBOARD_PATH   = "$config\grafana\dashboards\nexus-overview.json"
        GF_SECURITY_ADMIN_USER                      = 'admin'
        GF_SECURITY_ADMIN_PASSWORD                  = $password
        GF_USERS_ALLOW_SIGN_UP                      = 'false'
        GF_AUTH_ANONYMOUS_ENABLED                   = 'false'
        GF_ANALYTICS_REPORTING_ENABLED              = 'false'
        GF_ANALYTICS_CHECK_FOR_UPDATES              = 'false'
        GF_ANALYTICS_CHECK_FOR_PLUGIN_UPDATES       = 'false'
        GF_NEWS_NEWS_FEED_ENABLED                   = 'false'
        GF_LOG_LEVEL                                = 'warn'
        GOMEMLIMIT                                  = '200MiB'
    }
    if (Start-Component 'grafana' $exe @('server', "--homepath=`"$home_`"") $home_ $environment) { $started += 'grafana' }
}

$pids | ConvertTo-Json | Set-Content -Encoding utf8 $pidFile

$readiness = [ordered]@{
    'loki'              = @('http://127.0.0.1:3100/ready', 90)
    'tempo'             = @('http://127.0.0.1:3200/ready', 90)
    'prometheus'        = @('http://127.0.0.1:9090/-/ready', 60)
    'postgres-exporter' = @('http://127.0.0.1:9187/metrics', 30)
    'alloy'             = @('http://127.0.0.1:12345/-/ready', 60)
    'grafana'           = @('http://127.0.0.1:3001/api/health', 90)
}
foreach ($name in $readiness.Keys) {
    if ($name -in $started) { Wait-Ready $name $readiness[$name][0] $readiness[$name][1] }
}
if ('grafana' -in $started) { Write-Host 'Grafana: http://127.0.0.1:3001 (user admin)' }

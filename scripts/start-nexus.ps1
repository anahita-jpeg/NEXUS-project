<#
.SYNOPSIS
  Starts the Nexus development services in the background and waits until they are healthy.
.DESCRIPTION
  Starts only what you ask for (default: everything), because the laptop has limited RAM.
  Loads <repo>/.env into the process environment so every service gets the same configuration.
  Logs go to <repo>/logs/<service>.log; PIDs go to logs/nexus.pids.json for stop-nexus.ps1.
.PARAMETER Only
  Any of: qdrant, ai, backend, frontend (dependencies are started first).
.PARAMETER Build
  Rebuild the backend jar first (mvn package). It is rebuilt automatically when missing.
.EXAMPLE
  .\scripts\start-nexus.ps1 -Only backend,ai
#>
param(
    [ValidateSet('qdrant', 'backend', 'ai', 'frontend')]
    [string[]]$Only = @('qdrant', 'ai', 'backend', 'frontend'),
    [switch]$Build
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$logs = Join-Path $root 'logs'
New-Item -ItemType Directory -Force $logs | Out-Null
$pidFile = Join-Path $logs 'nexus.pids.json'

# ---- Load .env (KEY=VALUE lines; '#' comments ignored). Values are never printed. ----
$envFile = Join-Path $root '.env'
if (-not (Test-Path $envFile)) {
    throw "Missing $envFile. Copy .env.example to .env and fill in local values first."
}
foreach ($line in Get-Content $envFile) {
    if ($line -match '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)\s*$') {
        [Environment]::SetEnvironmentVariable($Matches[1], $Matches[2].Trim('"'), 'Process')
    }
}

$pids = @{}
if (Test-Path $pidFile) {
    (Get-Content $pidFile -Raw | ConvertFrom-Json).PSObject.Properties | ForEach-Object { $pids[$_.Name] = $_.Value }
}

function Start-Service-Process($name, $file, $arguments, $workDir) {
    $options = @{
        FilePath = $file; WorkingDirectory = $workDir; WindowStyle = 'Hidden'; PassThru = $true
        RedirectStandardOutput = (Join-Path $logs "$name.log"); RedirectStandardError = (Join-Path $logs "$name.err.log")
    }
    # Start-Process rejects an empty -ArgumentList, so only pass it when there are arguments.
    if ($arguments -and $arguments.Count -gt 0) { $options.ArgumentList = $arguments }
    $proc = Start-Process @options
    $pids[$name] = $proc.Id
    Write-Host "started $name (pid $($proc.Id))"
}

function Wait-Http($name, $url, $timeoutSeconds) {
    $deadline = (Get-Date).AddSeconds($timeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        try {
            $r = Invoke-WebRequest -UseBasicParsing -TimeoutSec 3 $url
            if ($r.StatusCode -eq 200) { Write-Host "$name is UP at $url" -ForegroundColor Green; return }
        } catch { Start-Sleep -Milliseconds 1000 }
    }
    Write-Warning "$name did not become healthy within ${timeoutSeconds}s. See logs\$name.log and logs\$name.err.log"
}

if ('qdrant' -in $Only) {
    $exe = "$root\tools\qdrant\bin\qdrant.exe"
    if (-not (Test-Path $exe)) { throw "Qdrant is not installed. Run .\scripts\install-qdrant.ps1 first." }
    # Storage lives OUTSIDE the repo/OneDrive on purpose: (1) OneDrive syncing live database files can corrupt
    # them; (2) the deep OneDrive path plus Qdrant's nested segment paths exceeded Windows' 260-character
    # MAX_PATH, which made payload-index creation fail ("os error 3"). Override with NEXUS_QDRANT_DATA.
    $data = if ($env:NEXUS_QDRANT_DATA) { $env:NEXUS_QDRANT_DATA } else { "$env:LOCALAPPDATA\Nexus\qdrant" }
    New-Item -ItemType Directory -Force "$data\storage", "$data\snapshots" | Out-Null
    # Qdrant reads QDRANT__SECTION__KEY environment variables; the child process inherits them.
    $env:QDRANT__SERVICE__HOST = '127.0.0.1'      # loopback only: never reachable from the LAN
    $env:QDRANT__SERVICE__HTTP_PORT = '6333'
    $env:QDRANT__SERVICE__GRPC_PORT = '6334'
    $env:QDRANT__STORAGE__STORAGE_PATH = "$data\storage"
    $env:QDRANT__STORAGE__SNAPSHOTS_PATH = "$data\snapshots"
    $env:QDRANT__TELEMETRY_DISABLED = 'true'
    Start-Service-Process 'qdrant' $exe @() $data
}
if ('backend' -in $Only) {
    # Newest jar wins: after a version bump an old nexus-backend-<old>.jar can remain in target/ and would
    # otherwise be picked first by name ("0.1.0-SNAPSHOT" sorts before "1.0.0").
    $jar = Get-ChildItem "$root\backend\target\nexus-backend-*.jar" -ErrorAction SilentlyContinue |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if ($Build -or -not $jar) {
        Write-Host 'building backend jar (tests are run separately with mvn verify)...'
        Push-Location "$root\backend"; try { mvn -q -B -DskipTests package } finally { Pop-Location }
        $jar = Get-ChildItem "$root\backend\target\nexus-backend-*.jar" | Sort-Object LastWriteTime -Descending |
            Select-Object -First 1
    }
    # Structured (ECS JSON) log file for Grafana Alloy -> Loki; the console log stays plain text in backend.log.
    # Not set by tests or `mvn spring-boot:run`, which therefore write no JSON file (docs/OBSERVABILITY.md).
    if (-not $env:NEXUS_LOG_FILE) { $env:NEXUS_LOG_FILE = Join-Path $logs 'backend.json' }
    # Same memory caps as `mvn spring-boot:run` (see backend/pom.xml).
    Start-Service-Process 'backend' 'java' @('-Xms128m', '-Xmx384m', '-XX:+UseSerialGC', '-jar', "`"$($jar.FullName)`"") "$root\backend"
}
if ('ai' -in $Only) {
    $py = "$root\ai-service\.venv\Scripts\python.exe"
    # The AI service's own variable: it must not write into the backend's file.
    if (-not $env:NEXUS_AI_LOG_FILE) { $env:NEXUS_AI_LOG_FILE = Join-Path $logs 'ai-service.json' }
    Start-Service-Process 'ai' $py @('-m', 'uvicorn', 'app.main:app', '--host', '127.0.0.1', '--port', '8000', '--workers', '1') "$root\ai-service"
}
if ('frontend' -in $Only) {
    Start-Service-Process 'frontend' 'cmd.exe' @('/c', 'npm', 'run', 'dev') "$root\frontend"
}
$pids | ConvertTo-Json | Set-Content -Encoding utf8 $pidFile

if ('qdrant' -in $Only)   { Wait-Http 'qdrant'   'http://127.0.0.1:6333/readyz' 60 }
# Readiness on the application port; Actuator itself is only on the loopback management port 8081.
if ('backend' -in $Only)  { Wait-Http 'backend'  'http://127.0.0.1:8080/readyz' 90 }
if ('ai' -in $Only)       { Wait-Http 'ai'       'http://127.0.0.1:8000/health' 30 }
if ('frontend' -in $Only) { Wait-Http 'frontend' 'http://127.0.0.1:3000/' 90 }

<#
.SYNOPSIS
  Downloads the native Windows builds of the monitoring stack into <repo>\tools\<component> (git-ignored) and
  verifies every download against a pinned SHA-256.
.DESCRIPTION
  Same approach as install-qdrant.ps1 (ADR-0009, ADR-0012): no Docker on this 8 GB laptop, so the official
  Windows binaries run as plain processes. Components:

    prometheus         metrics database + promtool             (required)
    grafana            dashboards                              (required)
    loki               log database                            (required)
    alloy              ships logs\*.json to Loki               (required for logs)
    tempo              trace database                          (optional: ~150 MB RAM)
    postgres-exporter  PostgreSQL metrics                      (optional: needs a monitoring role)

  Supply-chain safety: version, URL and SHA-256 of each asset are pinned below. The hashes are the ones the projects
  publish (GitHub release digests / SHA256SUMS; grafana.com download API for Grafana), checked on 2026-12-01.
  A mismatch discards the download before anything is extracted. To upgrade, change version, URL and hash together.
.PARAMETER Only
  Install only these components (default: all).
.EXAMPLE
  .\scripts\install-observability.ps1 -Only prometheus,grafana,loki,alloy
#>
param(
    [ValidateSet('prometheus', 'grafana', 'loki', 'alloy', 'tempo', 'postgres-exporter')]
    [string[]]$Only = @('prometheus', 'grafana', 'loki', 'alloy', 'tempo', 'postgres-exporter')
)
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'   # the progress bar makes Invoke-WebRequest very slow in Windows PowerShell

$components = [ordered]@{
    'prometheus' = @{
        Version = '3.16.0'
        Url     = 'https://github.com/prometheus/prometheus/releases/download/v3.16.0/prometheus-3.16.0.windows-amd64.zip'
        Sha256  = '89c03c2f24400fb58668440b6d7226f68564acda27d657e77acfbda42be32cb3'
        Exe     = 'prometheus.exe'
    }
    'grafana' = @{
        Version = '13.3.2'
        Url     = 'https://dl.grafana.com/grafana/release/13.3.2/grafana_13.3.2_44555861735_windows_amd64.tar.gz'
        Sha256  = '8545e8702b219220dddf687053ddfc0503f3acd5bb80a4a401daa2d5faae1056'
        Exe     = 'bin\grafana.exe'
    }
    'loki' = @{
        Version = '3.7.11'
        Url     = 'https://github.com/grafana/loki/releases/download/v3.7.11/loki-windows-amd64.exe.zip'
        Sha256  = '25614f6ac51ffc596a699a77a37ebf6a814587565ea23eb2d4c49e3b7a71efbb'
        Exe     = 'loki.exe'
        Rename  = @{ 'loki-windows-amd64.exe' = 'loki.exe' }
    }
    'alloy' = @{
        Version = '1.22.0'
        Url     = 'https://github.com/grafana/alloy/releases/download/v1.22.0/alloy-windows-amd64.exe.zip'
        Sha256  = 'ba0303f8aaa8f7b457015e1454aff509a18358ebe0b583b3b276c5652ca679a7'
        Exe     = 'alloy.exe'
        Rename  = @{ 'alloy-windows-amd64.exe' = 'alloy.exe' }
    }
    'tempo' = @{
        Version = '3.1.1'
        Url     = 'https://github.com/grafana/tempo/releases/download/v3.1.1/tempo_3.1.1_windows_amd64.tar.gz'
        Sha256  = 'f2a02679011daaaf9bf211d83766a4298a94b6306f777e4092b7af79213f3339'
        Exe     = 'tempo.exe'
    }
    'postgres-exporter' = @{
        Version = '0.21.1'
        Url     = 'https://github.com/prometheus-community/postgres_exporter/releases/download/v0.21.1/postgres_exporter-0.21.1.windows-amd64.zip'
        Sha256  = 'b5cf07925c236f7f5ee6123cc72786f5aacb1bda94ec64995f3b19ddaf8d67de'
        Exe     = 'postgres_exporter.exe'
    }
}

$root = Split-Path -Parent $PSScriptRoot

foreach ($name in $components.Keys) {
    if ($name -notin $Only) { continue }
    $c = $components[$name]
    $dir = Join-Path $root "tools\$name"
    $exe = Join-Path $dir $c.Exe
    $marker = Join-Path $dir '.version'
    if ((Test-Path $exe) -and (Test-Path $marker) -and ((Get-Content $marker -Raw).Trim() -eq $c.Version)) {
        Write-Host "$name $($c.Version) already installed"
        continue
    }
    if (Test-Path $dir) { Remove-Item -Recurse -Force $dir }   # an older version: replace it entirely

    # Download into a fresh, empty directory (never next to scripts or code).
    $download = Join-Path $root ('tools\download-' + [guid]::NewGuid().ToString('N').Substring(0, 8))
    New-Item -ItemType Directory -Force $download | Out-Null
    try {
        $file = Join-Path $download ([IO.Path]::GetFileName(([uri]$c.Url).AbsolutePath))
        Write-Host "Downloading $name $($c.Version) ..."
        Invoke-WebRequest -UseBasicParsing -Uri $c.Url -OutFile $file

        $actual = (Get-FileHash -Algorithm SHA256 $file).Hash.ToLowerInvariant()
        if ($actual -ne $c.Sha256) {
            throw "Checksum mismatch for $name (expected $($c.Sha256), got $actual). Download discarded."
        }

        $unpacked = Join-Path $download 'unpacked'
        New-Item -ItemType Directory -Force $unpacked | Out-Null
        if ($file.EndsWith('.zip')) {
            Expand-Archive -Path $file -DestinationPath $unpacked -Force
        } else {
            # tar.exe ships with Windows 10 1803+ and reads .tar.gz natively.
            & "$env:SystemRoot\System32\tar.exe" -xzf $file -C $unpacked
            if ($LASTEXITCODE -ne 0) { throw "tar failed for $name" }
        }
        # Archives either hold the files directly or one top-level folder (prometheus-3.16.0.windows-amd64\...).
        $content = Get-ChildItem $unpacked
        $source = if ($content.Count -eq 1 -and $content[0].PSIsContainer) { $content[0].FullName } else { $unpacked }
        New-Item -ItemType Directory -Force $dir | Out-Null
        Get-ChildItem $source | Move-Item -Destination $dir
        if ($c.Rename) {
            foreach ($from in $c.Rename.Keys) { Rename-Item (Join-Path $dir $from) $c.Rename[$from] }
        }
        if (-not (Test-Path $exe)) { throw "$($c.Exe) not found after extraction; did the archive layout change?" }
        Set-Content -Encoding ascii $marker $c.Version
        Write-Host "Installed $name $($c.Version) (checksum OK)" -ForegroundColor Green
    } finally {
        Remove-Item -Recurse -Force $download -ErrorAction SilentlyContinue
    }
}
Write-Host 'Start the stack with: .\scripts\start-observability.ps1'

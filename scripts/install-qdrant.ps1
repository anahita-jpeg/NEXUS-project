<#
.SYNOPSIS
  Downloads the native Windows build of Qdrant into <repo>\tools\qdrant (git-ignored) and verifies its checksum.
.DESCRIPTION
  Why native instead of Docker: Docker Desktop's WSL2 VM costs ~1.5 GB of RAM on this 8 GB laptop; the native
  Qdrant process needs ~100-200 MB for a personal-sized collection. See docs/adr/0009-native-qdrant.md.

  Supply-chain safety: the version AND the SHA-256 of the release asset are pinned below (taken from the GitHub
  release metadata). If the downloaded bytes do not match, nothing is extracted. To upgrade, change both values.
.EXAMPLE
  .\scripts\install-qdrant.ps1
#>
$ErrorActionPreference = 'Stop'
$Version = 'v1.20.2'
$Asset = 'qdrant-x86_64-pc-windows-msvc.zip'
$Sha256 = '7a5290b9ef1b204b250a1626ddafec580647ba3cc62ba1630b3a8efdc2718b32'

$root = Split-Path -Parent $PSScriptRoot
$dir = Join-Path $root 'tools\qdrant'
$bin = Join-Path $dir 'bin'
$exe = Join-Path $bin 'qdrant.exe'

if (Test-Path $exe) {
    Write-Host "Qdrant already installed at $exe"
    & $exe --version
    return
}

# Download into a fresh, empty directory (never next to scripts or code).
$download = Join-Path $dir ('download-' + [guid]::NewGuid().ToString('N').Substring(0, 8))
New-Item -ItemType Directory -Force $download | Out-Null
$zip = Join-Path $download $Asset
$url = "https://github.com/qdrant/qdrant/releases/download/$Version/$Asset"
Write-Host "Downloading $url ..."
$ProgressPreference = 'SilentlyContinue'   # the progress bar makes Invoke-WebRequest very slow in Windows PowerShell
Invoke-WebRequest -UseBasicParsing -Uri $url -OutFile $zip

$actual = (Get-FileHash -Algorithm SHA256 $zip).Hash.ToLowerInvariant()
if ($actual -ne $Sha256) {
    Remove-Item -Recurse -Force $download
    throw "Checksum mismatch for $Asset (expected $Sha256, got $actual). Download discarded."
}
Write-Host "Checksum OK ($actual)"

New-Item -ItemType Directory -Force $bin | Out-Null
Expand-Archive -Path $zip -DestinationPath $bin -Force
Remove-Item -Recurse -Force $download
if (-not (Test-Path $exe)) {
    throw "qdrant.exe not found after extraction; archive layout changed?"
}
& $exe --version
Write-Host "Installed. Start it with: .\scripts\start-nexus.ps1 -Only qdrant"

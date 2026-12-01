<#
.SYNOPSIS
  Verifies the local tool chain and current resources before working on Nexus.
.DESCRIPTION
  Read-only: installs and changes nothing. Run it from any directory.
  The Python check uses the project venv, not whatever `python` resolves to on PATH
  (on this machine PATH finds MSYS2 Python 3.12 first).
#>
$root = Split-Path -Parent $PSScriptRoot

function Show-Check($name, [scriptblock]$probe) {
    try { $value = (& $probe 2>&1 | Out-String).Trim().Split("`n")[0] } catch { $value = "NOT FOUND ($($_.Exception.Message))" }
    '{0,-22} {1}' -f $name, $value
}

Write-Host '== Tools ==' -ForegroundColor Cyan
Show-Check 'Java'          { cmd /c 'java -version 2>&1' }
Show-Check 'Maven'         { mvn -v }
Show-Check 'Node'          { node -v }
Show-Check 'npm'           { npm -v }
Show-Check 'Git'           { git --version }
Show-Check 'Python (venv)' { & "$root\ai-service\.venv\Scripts\python.exe" --version }
Show-Check 'PostgreSQL'    { & 'C:\Program Files\PostgreSQL\18\bin\pg_isready.exe' -h localhost -p 5432 }
Show-Check 'Docker CLI'    { docker --version }

Write-Host "`n== Resources ==" -ForegroundColor Cyan
$os = Get-CimInstance Win32_OperatingSystem
'{0,-22} {1:N2} GB free of {2:N2} GB' -f 'RAM', ($os.FreePhysicalMemory / 1MB), ($os.TotalVisibleMemorySize / 1MB)
'{0,-22} {1:N1} GB free' -f 'Disk C:', ((Get-PSDrive C).Free / 1GB)
$docker = Get-Process 'Docker Desktop' -ErrorAction SilentlyContinue
'{0,-22} {1}' -f 'Docker Desktop', $(if ($docker) { 'RUNNING (not needed: Qdrant runs natively; close it to free ~1.5 GB)' } else { 'not running' })

Write-Host "`n== Configuration ==" -ForegroundColor Cyan
'{0,-22} {1}' -f '.env present', (Test-Path "$root\.env")
'{0,-22} {1}' -f 'AI venv present', (Test-Path "$root\ai-service\.venv\Scripts\python.exe")
'{0,-22} {1}' -f 'node_modules present', (Test-Path "$root\frontend\node_modules")

Write-Host "`n== Ports ==" -ForegroundColor Cyan
& "$PSScriptRoot\check-ports.ps1"

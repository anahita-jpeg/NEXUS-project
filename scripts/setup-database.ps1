<#
.SYNOPSIS
  One-time creation of the Nexus database and its least-privilege runtime role on the native PostgreSQL 18.
.DESCRIPTION
  Run this YOURSELF in a PowerShell window (it prompts for the `postgres` superuser password, and that
  password never leaves this script: it is not saved, logged or written to disk).

  It creates:
    * role `nexus_app`: LOGIN only. Not a superuser; cannot create databases or roles.
    * database `nexus`: PUBLIC access revoked; only nexus_app may connect.
    * schema `nexus` owned by nexus_app. Flyway creates the tables there, and nexus_app's search_path points to it.
  The nexus_app password is generated randomly and written to NEXUS_DB_PASSWORD in <repo>/.env (git-ignored).

  Safe to re-run: existing objects are kept; the nexus_app password is re-applied from .env.
.EXAMPLE
  .\scripts\setup-database.ps1
#>
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$envFile = Join-Path $root '.env'
$psql = 'C:\Program Files\PostgreSQL\18\bin\psql.exe'
if (-not (Test-Path $envFile)) { throw "Missing $envFile. Copy .env.example to .env first." }

# ---- Ensure .env has a real random password for nexus_app ----
$lines = [Collections.Generic.List[string]](Get-Content $envFile)
$idx = $lines.FindIndex({ param($l) $l -like 'NEXUS_DB_PASSWORD=*' })
$current = if ($idx -ge 0) { ($lines[$idx] -split '=', 2)[1] } else { '' }
if ([string]::IsNullOrWhiteSpace($current) -or $current -eq 'change-me') {
    $bytes = New-Object byte[] 32
    [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
    $current = [Convert]::ToBase64String($bytes).Replace('+', '-').Replace('/', '_').TrimEnd('=')
    if ($idx -ge 0) { $lines[$idx] = "NEXUS_DB_PASSWORD=$current" } else { $lines.Add("NEXUS_DB_PASSWORD=$current") }
    [IO.File]::WriteAllLines($envFile, $lines, (New-Object Text.UTF8Encoding($false)))
    Write-Host 'Generated a new nexus_app password and stored it in .env'
}
if ($current -notmatch '^[A-Za-z0-9_-]+$') { throw 'NEXUS_DB_PASSWORD must contain only letters, digits, - and _' }

# ---- Ask for the superuser password (hidden input, kept only in this process) ----
$secure = Read-Host 'PostgreSQL superuser (postgres) password' -AsSecureString
$bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
try {
    $env:PGPASSWORD = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr)

    # SQL goes through stdin (not the command line), so the app password never appears in the process list.
    $serverSql = @"
SELECT 'CREATE ROLE nexus_app' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'nexus_app')\gexec
ALTER ROLE nexus_app WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS CONNECTION LIMIT 20 PASSWORD '$current';
SELECT 'CREATE DATABASE nexus ENCODING ''UTF8'' TEMPLATE template0' WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'nexus')\gexec
REVOKE ALL ON DATABASE nexus FROM PUBLIC;
GRANT CONNECT, TEMPORARY ON DATABASE nexus TO nexus_app;
"@
    $dbSql = @"
CREATE SCHEMA IF NOT EXISTS nexus AUTHORIZATION nexus_app;
REVOKE ALL ON SCHEMA public FROM PUBLIC;
ALTER ROLE nexus_app IN DATABASE nexus SET search_path = nexus;
"@
    $serverSql | & $psql -h localhost -U postgres -d postgres -v ON_ERROR_STOP=1 -q
    if ($LASTEXITCODE -ne 0) { throw 'Server-level setup failed (wrong password?)' }
    $dbSql | & $psql -h localhost -U postgres -d nexus -v ON_ERROR_STOP=1 -q
    if ($LASTEXITCODE -ne 0) { throw 'Database-level setup failed' }
} finally {
    [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
    Remove-Item Env:PGPASSWORD -ErrorAction SilentlyContinue
}

# ---- Verify as the app role, using the password from .env ----
$env:PGPASSWORD = $current
try {
    $who = & $psql -h localhost -U nexus_app -d nexus -tA -c 'select current_user || '' / '' || current_schema() || '' / superuser='' || usesuper from pg_user where usename = current_user'
    Write-Host "Connected as: $who" -ForegroundColor Green
} finally {
    Remove-Item Env:PGPASSWORD -ErrorAction SilentlyContinue
}
Write-Host 'Done. The backend will create its tables with Flyway on first start.'

<#
.SYNOPSIS
  Shows which Nexus ports are free or in use, and by which process.
.EXAMPLE
  .\scripts\check-ports.ps1
#>
# String keys on purpose: an [ordered] dictionary treats an integer index as a POSITION, not a key.
$ports = [ordered]@{
    '3000' = 'Next.js frontend'
    '5432' = 'PostgreSQL (native, expected IN USE)'
    '6333' = 'Qdrant HTTP (Phase 9)'
    '6334' = 'Qdrant gRPC (Phase 9)'
    '8000' = 'FastAPI AI service'
    '8080' = 'Spring Boot backend'
}

foreach ($port in $ports.Keys) {
    $conn = Get-NetTCPConnection -LocalPort ([int]$port) -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($conn) {
        $proc = Get-Process -Id $conn.OwningProcess -ErrorAction SilentlyContinue
        '{0,-5} IN USE  {1,-38} pid {2} ({3}) on {4}' -f $port, $ports[$port], $conn.OwningProcess, $proc.ProcessName, $conn.LocalAddress
    } else {
        '{0,-5} free    {1}' -f $port, $ports[$port]
    }
}

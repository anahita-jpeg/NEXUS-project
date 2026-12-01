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
    '6333' = 'Qdrant HTTP'
    '6334' = 'Qdrant gRPC (unused by Nexus)'
    '8000' = 'FastAPI AI service'
    '8080' = 'Spring Boot backend'
    '8081' = 'Spring Boot management (Actuator)'
    # Monitoring stack (scripts/start-observability.ps1)
    '3001' = 'Grafana'
    '3100' = 'Loki'
    '3200' = 'Tempo HTTP'
    '4317' = 'Tempo OTLP gRPC'
    '4318' = 'Tempo OTLP HTTP'
    '9090' = 'Prometheus'
    '9187' = 'postgres_exporter'
    '12345' = 'Grafana Alloy'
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

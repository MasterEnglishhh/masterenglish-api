param(
    [string]$Out = "build\benchmark\docker-stats.csv",
    [int]$IntervalSeconds = 2,
    [int]$DurationSeconds = 480
)

$ErrorActionPreference = "Stop"
$dir = Split-Path -Parent $Out
if ($dir -and -not (Test-Path $dir)) {
    New-Item -ItemType Directory -Path $dir -Force | Out-Null
}

"timestamp,container,mem_usage,mem_perc,cpu_perc" | Set-Content -Path $Out -Encoding utf8
$deadline = (Get-Date).AddSeconds($DurationSeconds)

while ((Get-Date) -lt $deadline) {
    $ts = (Get-Date).ToUniversalTime().ToString("yyyy-MM-ddTHH:mm:ssZ")
    $lines = docker stats --no-stream --format "{{.Name}},{{.MemUsage}},{{.MemPerc}},{{.CPUPerc}}" masterenglish-bench-postgres-1 masterenglish-bench-api-1 masterenglish-bench-web-1 2>$null
    foreach ($line in $lines) {
        if ($line -and $line.Trim().Length -gt 0) {
            "$ts,$line" | Add-Content -Path $Out -Encoding utf8
        }
    }
    Start-Sleep -Seconds $IntervalSeconds
}

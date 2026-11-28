param(
    [string]$WebBaseUrl = "http://127.0.0.1:23000",
    [string]$ApiBaseUrl = "http://127.0.0.1:28080",
    [string]$Email = "bench-admin@bench.invalid",
    [Parameter(Mandatory = $true)][string]$Password,
    [string]$EnvFile = ".env.benchmark",
    [string]$Out = "build\benchmark\metrics.json"
)

$ErrorActionPreference = "Stop"
$utf8NoBom = [System.Text.UTF8Encoding]::new($false)
$dir = Split-Path -Parent $Out
if ($dir -and -not (Test-Path $dir)) {
    New-Item -ItemType Directory -Path $dir -Force | Out-Null
}

$tmpDir = Join-Path $env:TEMP ("m05-met-" + [guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory -Path $tmpDir -Force | Out-Null

function Get-Metric([string]$cookieJar, [string]$url) {
    $out = Join-Path $tmpDir "metric.json"
    $code = curl.exe -sS -b $cookieJar -o $out -w "%{http_code}" $url
    if ($code -ne "200") {
        return [ordered]@{ http_status = [int]$code; error = (Get-Content $out -Raw) }
    }
    return (Get-Content $out -Raw | ConvertFrom-Json)
}

try {
    $cookieJar = Join-Path $tmpDir "cookies.txt"
    $csrfFile = Join-Path $tmpDir "csrf.json"
    $loginPayloadFile = Join-Path $tmpDir "login-payload.json"
    $loginFile = Join-Path $tmpDir "login.json"

    curl.exe -sf -c $cookieJar -o $csrfFile "$WebBaseUrl/api/v1/auth/csrf" | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "Failed GET /api/v1/auth/csrf" }
    $csrf = Get-Content $csrfFile -Raw | ConvertFrom-Json
    $xsrfLine = Get-Content $cookieJar | Where-Object { $_ -match "\tXSRF-TOKEN\t" } | Select-Object -First 1
    $xsrfToken = if ($xsrfLine) { ($xsrfLine -split "\t")[-1] } else { $csrf.token }

    $loginBody = @{ email = $Email; password = $Password } | ConvertTo-Json -Compress
    [System.IO.File]::WriteAllText($loginPayloadFile, $loginBody, $utf8NoBom)
    $loginCode = curl.exe -sS -c $cookieJar -b $cookieJar -H "Content-Type: application/json" -H "$($csrf.headerName): $xsrfToken" -d "@$loginPayloadFile" -o $loginFile -w "%{http_code}" "$WebBaseUrl/api/v1/auth/login"
    if ($loginCode -ne "200") { throw "Actuator auth login failed HTTP $loginCode" }

    $containers = @("masterenglish-bench-postgres-1", "masterenglish-bench-api-1", "masterenglish-bench-web-1")
    $oom = [ordered]@{}
    foreach ($c in $containers) {
        $oom[$c] = (docker inspect -f "{{.State.OOMKilled}}" $c 2>$null | Out-String).Trim()
    }

    $sharedBuffers = (docker compose -f compose.benchmark.yaml --env-file $EnvFile exec -T postgres psql -U masterenglish -d masterenglish -t -A -c "SHOW shared_buffers;" | Out-String).Trim()
    $pgFatalLines = @(docker compose -f compose.benchmark.yaml --env-file $EnvFile logs postgres 2>&1 | Select-String -Pattern "FATAL|out of memory" | ForEach-Object { $_.Line })

    $payload = [ordered]@{
        collected_at = (Get-Date).ToUniversalTime().ToString("yyyy-MM-ddTHH:mm:ssZ")
        postgres_shared_buffers = $sharedBuffers
        postgres_fatal_or_oom_logs = $pgFatalLines
        containers_oom_killed = $oom
        metrics = [ordered]@{
            hikaricp_connections_timeout = Get-Metric $cookieJar "$ApiBaseUrl/api/actuator/metrics/hikaricp.connections.timeout"
            hikaricp_connections_active = Get-Metric $cookieJar "$ApiBaseUrl/api/actuator/metrics/hikaricp.connections.active"
            hikaricp_connections_pending = Get-Metric $cookieJar "$ApiBaseUrl/api/actuator/metrics/hikaricp.connections.pending"
            hikaricp_connections_max = Get-Metric $cookieJar "$ApiBaseUrl/api/actuator/metrics/hikaricp.connections.max"
            jvm_memory_used_heap = Get-Metric $cookieJar "$ApiBaseUrl/api/actuator/metrics/jvm.memory.used?tag=area:heap"
            jvm_gc_pause = Get-Metric $cookieJar "$ApiBaseUrl/api/actuator/metrics/jvm.gc.pause"
            http_server_requests_attempts = Get-Metric $cookieJar "$ApiBaseUrl/api/actuator/metrics/http.server.requests?tag=uri:/api/v1/attempts"
        }
    }

    $jsonText = $payload | ConvertTo-Json -Depth 8
    [System.IO.File]::WriteAllText((Resolve-Path (Split-Path -Parent $Out)).Path + "\" + (Split-Path -Leaf $Out), $jsonText, $utf8NoBom)
    Write-Host $jsonText
} finally {
    Remove-Item -Recurse -Force -ErrorAction SilentlyContinue $tmpDir
}

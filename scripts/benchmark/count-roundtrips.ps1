param(
    [string]$WebBaseUrl = "http://127.0.0.1:23000",
    [string]$Email = "bench-25@bench.invalid",
    [Parameter(Mandatory = $true)][string]$Password,
    [string]$EnvFile = ".env.benchmark",
    [string]$Out = "build\benchmark\roundtrips.json"
)

$ErrorActionPreference = "Stop"
$utf8NoBom = [System.Text.UTF8Encoding]::new($false)
$dir = Split-Path -Parent $Out
if ($dir -and -not (Test-Path $dir)) {
    New-Item -ItemType Directory -Path $dir -Force | Out-Null
}
$outFullPath = Join-Path (Resolve-Path $dir).Path (Split-Path -Leaf $Out)

$tmpDir = Join-Path $env:TEMP ("m05-rt-" + [guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory -Path $tmpDir -Force | Out-Null

function Invoke-PsqlScalar([string]$sql) {
    $res = docker compose -f compose.benchmark.yaml --env-file $EnvFile exec -T postgres psql -U masterenglish -d masterenglish -t -A -c $sql
    if ($LASTEXITCODE -ne 0) {
        throw "psql failed for: $sql"
    }
    return ($res | Out-String).Trim()
}

function Get-DbCalls() {
    $raw = Invoke-PsqlScalar @"
SELECT COALESCE(sum(calls), 0)
FROM pg_stat_statements
WHERE query NOT ILIKE '%pg_stat_statements%'
  AND query NOT ILIKE '%pg_catalog%'
  AND query NOT ILIKE '%event_publication%'
"@
    $all = Invoke-PsqlScalar @"
SELECT COALESCE(sum(calls), 0)
FROM pg_stat_statements
WHERE query NOT ILIKE '%pg_stat_statements%'
"@
    return @{ filtered = [int]$raw; total = [int]$all }
}

function Median([int[]]$values) {
    $sorted = $values | Sort-Object
    return $sorted[[int][Math]::Floor($sorted.Count / 2)]
}

try {
    $cookieJar = Join-Path $tmpDir "cookies.txt"
    $csrfFile = Join-Path $tmpDir "csrf.json"
    $loginFile = Join-Path $tmpDir "login.json"
    $loginPayloadFile = Join-Path $tmpDir "login-payload.json"

    curl.exe -sf -c $cookieJar -o $csrfFile "$WebBaseUrl/api/v1/auth/csrf" | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "Failed GET /api/v1/auth/csrf" }
    $csrf = Get-Content $csrfFile -Raw | ConvertFrom-Json
    $xsrfCookieLine = Get-Content $cookieJar | Where-Object { $_ -match "\tXSRF-TOKEN\t" } | Select-Object -First 1
    $xsrfToken = if ($xsrfCookieLine) { ($xsrfCookieLine -split "\t")[-1] } else { $csrf.token }

    $loginBody = @{ email = $Email; password = $Password } | ConvertTo-Json -Compress
    [System.IO.File]::WriteAllText($loginPayloadFile, $loginBody, $utf8NoBom)
    $loginCode = curl.exe -sS -c $cookieJar -b $cookieJar -H "Content-Type: application/json" -H "$($csrf.headerName): $xsrfToken" -d "@$loginPayloadFile" -o $loginFile -w "%{http_code}" "$WebBaseUrl/api/v1/auth/login"
    if ($loginCode -ne "200") { throw "Login failed HTTP $loginCode" }

    Invoke-PsqlScalar "CREATE EXTENSION IF NOT EXISTS pg_stat_statements;" | Out-Null

    # Measure auth baseline 3 times via GET /api/v1/users/me
    $baselineFiltered = @()
    $baselineTotal = @()
    for ($r = 1; $r -le 3; $r++) {
        Invoke-PsqlScalar "SELECT pg_stat_statements_reset();" | Out-Null
        $meOut = Join-Path $tmpDir "me-$r.json"
        $code = curl.exe -sS -b $cookieJar -H "Accept-Encoding: gzip" --compressed -o $meOut -w "%{http_code}" "$WebBaseUrl/api/v1/users/me"
        if ($code -ne "200") { throw "GET /users/me failed HTTP $code" }
        $calls = Get-DbCalls
        $baselineFiltered += $calls.filtered
        $baselineTotal += $calls.total
    }
    $authBase = Median $baselineFiltered
    $authBaseTotal = Median $baselineTotal

    $benchFullId = "e5100000-0030-4000-8000-000000000001"
    $startRuns = @(); $getRuns = @(); $putRuns = @(); $submitRuns = @(); $listenerRuns = @(); $resultsRuns = @()
    $gzipBytes = 0; $rawBytes = 0; $getContentEncoding = ""

    for ($round = 1; $round -le 3; $round++) {
        # 1. POST /attempts
        $startPayloadFile = Join-Path $tmpDir "start-$round.json"
        $startBody = @{ source = @{ type = "PRACTICE_SET"; practiceSetId = $benchFullId }; mode = "PRACTICE" } | ConvertTo-Json -Compress
        [System.IO.File]::WriteAllText($startPayloadFile, $startBody, $utf8NoBom)
        $startRespFile = Join-Path $tmpDir "start-resp-$round.json"
        Invoke-PsqlScalar "SELECT pg_stat_statements_reset();" | Out-Null
        $sc = curl.exe -sS -b $cookieJar -H "Content-Type: application/json" -H "Accept-Encoding: gzip" -H "$($csrf.headerName): $xsrfToken" -H "Idempotency-Key: $([guid]::NewGuid())" --compressed -d "@$startPayloadFile" -o $startRespFile -w "%{http_code}" "$WebBaseUrl/api/v1/attempts"
        if ($sc -notin @("200", "201")) { throw "start failed HTTP $sc" }
        $startCalls = Get-DbCalls
        $startRuns += $startCalls.filtered

        $attemptJson = Get-Content $startRespFile -Raw | ConvertFrom-Json
        $attemptId = $attemptJson.id
        $snapId = $attemptJson.questions[0].snapshotId
        $optId = $attemptJson.questions[0].options[0].optionId

        # 2. GET /attempts/{id} (+ gzip vs raw body sizes)
        $getHdrFile = Join-Path $tmpDir "get-hdr-$round.txt"
        $getRawFile = Join-Path $tmpDir "get-raw-$round.json"
        $getRespFile = Join-Path $tmpDir "get-wire-$round.bin"
        Invoke-PsqlScalar "SELECT pg_stat_statements_reset();" | Out-Null
        $gw = curl.exe -sS -D $getHdrFile -b $cookieJar -H "Accept-Encoding: gzip" -o $getRespFile -w "%{http_code} %{size_download}" "$WebBaseUrl/api/v1/attempts/$attemptId"
        $parts = $gw -split " "
        if ($parts[0] -ne "200") { throw "get_full failed HTTP $($parts[0])" }
        $getCalls = Get-DbCalls
        $getRuns += $getCalls.filtered
        if ($round -eq 1) {
            $gzipBytes = [int]$parts[1]
            $hdrLine = Get-Content $getHdrFile | Where-Object { $_ -match "(?i)^Content-Encoding:" } | Select-Object -First 1
            $getContentEncoding = if ($hdrLine) { ($hdrLine -split ":", 2)[1].Trim() } else { "" }
            curl.exe -sS -b $cookieJar -H "Accept-Encoding: gzip" --compressed -o $getRawFile "$WebBaseUrl/api/v1/attempts/$attemptId" | Out-Null
            $rawBytes = (Get-Item $getRawFile).Length
        }

        # 3. PUT /answers/{snapshotId}
        $putPayloadFile = Join-Path $tmpDir "put-$round.json"
        $putBody = @{ selectedOptionId = $optId; expectedVersion = 0 } | ConvertTo-Json -Compress
        [System.IO.File]::WriteAllText($putPayloadFile, $putBody, $utf8NoBom)
        $putRespFile = Join-Path $tmpDir "put-resp-$round.json"
        Invoke-PsqlScalar "SELECT pg_stat_statements_reset();" | Out-Null
        $pc = curl.exe -sS -b $cookieJar -X PUT -H "Content-Type: application/json" -H "Accept-Encoding: gzip" -H "$($csrf.headerName): $xsrfToken" -H "Idempotency-Key: $([guid]::NewGuid())" --compressed -d "@$putPayloadFile" -o $putRespFile -w "%{http_code}" "$WebBaseUrl/api/v1/attempts/$attemptId/answers/$snapId"
        if ($pc -ne "200") { throw "put failed HTTP $pc" }
        $putCalls = Get-DbCalls
        $putRuns += $putCalls.filtered

        # 4. POST /submit
        $subRespFile = Join-Path $tmpDir "sub-resp-$round.json"
        Invoke-PsqlScalar "SELECT pg_stat_statements_reset();" | Out-Null
        $subCode = curl.exe -sS -b $cookieJar -X POST -H "Accept-Encoding: gzip" -H "$($csrf.headerName): $xsrfToken" --compressed -o $subRespFile -w "%{http_code}" "$WebBaseUrl/api/v1/attempts/$attemptId/submit"
        if ($subCode -ne "200") { throw "submit failed HTTP $subCode" }
        $subImmediate = Invoke-PsqlScalar @"
SELECT COALESCE(sum(calls), 0)
FROM pg_stat_statements
WHERE query NOT ILIKE '%pg_stat_statements%'
  AND query NOT ILIKE '%pg_catalog%'
  AND query NOT ILIKE '%mistake_processed_attempts%'
  AND query NOT ILIKE '%UPDATE event_publication%'
  AND query NOT ILIKE '%DELETE FROM event_publication%'
  AND query NOT ILIKE '%SELECT %event_publication%'
"@
        $submitRuns += [int]$subImmediate
        Start-Sleep -Seconds 5
        $listenerCalls = Invoke-PsqlScalar @"
SELECT COALESCE(sum(calls), 0)
FROM pg_stat_statements
WHERE query NOT ILIKE '%pg_stat_statements%'
  AND (query ILIKE '%mistake_processed_attempts%'
       OR query ILIKE '%UPDATE event_publication%')
"@
        $listenerRuns += [int]$listenerCalls

        # 5. GET /results
        $resRespFile = Join-Path $tmpDir "results-resp-$round.json"
        Invoke-PsqlScalar "SELECT pg_stat_statements_reset();" | Out-Null
        $rc = curl.exe -sS -b $cookieJar -H "Accept-Encoding: gzip" --compressed -o $resRespFile -w "%{http_code}" "$WebBaseUrl/api/v1/attempts/$attemptId/results"
        if ($rc -ne "200") { throw "results failed HTTP $rc" }
        $resCalls = Get-DbCalls
        $resultsRuns += $resCalls.filtered
    }

    $startMed = Median $startRuns
    $getMed = Median $getRuns
    $putMed = Median $putRuns
    $submitMed = Median $submitRuns
    $listenerMed = Median $listenerRuns
    $resultsMed = Median $resultsRuns

    $report = [ordered]@{
        auth_baseline = [ordered]@{
            filtered_median = $authBase
            total_median = $authBaseTotal
            total_runs = $baselineTotal
        }
        start_full = [ordered]@{ measured_median = $startMed; minus_auth = ($startMed - $authBase); runs = $startRuns; budget = 15 }
        get_full = [ordered]@{ measured_median = $getMed; minus_auth = ($getMed - $authBase); runs = $getRuns; budget = 5 }
        autosave = [ordered]@{ measured_median = $putMed; minus_auth = ($putMed - $authBase); runs = $putRuns; budget = 4 }
        submit_full = [ordered]@{ measured_median = $submitMed; minus_auth = ($submitMed - $authBase); runs = $submitRuns; budget = 4 }
        listener_async = [ordered]@{ measured_median = $listenerMed; runs = $listenerRuns; budget = 3 }
        results = [ordered]@{ measured_median = $resultsMed; minus_auth = ($resultsMed - $authBase); runs = $resultsRuns; budget = 5 }
        get_full_payload = [ordered]@{
            content_encoding = $getContentEncoding
            wire_gzip_bytes = $gzipBytes
            uncompressed_bytes = $rawBytes
        }
    }

    $jsonOut = $report | ConvertTo-Json -Depth 5
    [System.IO.File]::WriteAllText($outFullPath, $jsonOut, $utf8NoBom)
    Write-Host $jsonOut
} finally {
    Remove-Item -Recurse -Force -ErrorAction SilentlyContinue $tmpDir
}

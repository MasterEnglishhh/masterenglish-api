# Benchmark cho M05 & tải 50–100 người dùng đồng thời (ADR-13, T7 §3.M3)

Cấu hình mặc định trong `compose.benchmark.yaml` nhắm tới **1 instance API (2 vCPU / 2 GiB RAM / Hikari max=12)** và **PostgreSQL (`max_connections=50`)** để chịu tải 50–100 VU đồng thời. Với k6 có thể truyền thêm `BENCH_BURST_VUS`, `BENCH_STEADY_VUS` (mặc định `10`/`15`) và `BENCH_STEADY_DURATION` qua biến môi trường.

Yêu cầu:
- JDK 21, Docker đang chạy (`docker info`).
- Repo `../masterenglish-web` nằm cạnh `masterenglish-api`.
- Tệp `.env.benchmark` cục bộ (bị ignore bởi Git) sao chép từ `.env.benchmark.example` với mật khẩu/secret thật cục bộ (không chứa trong git).

## Quy trình chạy (PowerShell từ gốc `masterenglish-api`)

```powershell
.\gradlew.bat bootJar
docker compose -f compose.benchmark.yaml --env-file .env.benchmark down -v
docker compose -f compose.benchmark.yaml --env-file .env.benchmark up -d --build postgres api web
```

Đợi `/api/actuator/health` trả `UP`:

```powershell
do { Start-Sleep -Seconds 2; $h = curl.exe -sf http://127.0.0.1:28080/api/actuator/health } until ($h -match '"status":"UP"')
```

Nạp fixture Full Test (200 câu) và 25 người dùng benchmark (`$env:BENCH_PASSWORD` đọc từ `.env.benchmark` trong shell):

```powershell
Get-Content -Raw -Encoding UTF8 src\test\resources\db\m05-bench\m05_fulltest_seed.sql | docker compose -f compose.benchmark.yaml --env-file .env.benchmark exec -T postgres psql -v ON_ERROR_STOP=1 -U masterenglish -d masterenglish
Get-Content -Raw -Encoding UTF8 scripts\benchmark\seed_users.sql | docker compose -f compose.benchmark.yaml --env-file .env.benchmark exec -T postgres psql -v ON_ERROR_STOP=1 -v bench_password="$env:BENCH_PASSWORD" -U masterenglish -d masterenglish
```

Đo SQL round-trip qua `pg_stat_statements` + kích thước gzip/raw:

```powershell
.\scripts\benchmark\count-roundtrips.ps1 -Password $env:BENCH_PASSWORD
```

Chạy `sample-stats.ps1` ở cửa sổ nền rồi chạy k6 (`burst` + `steady`), sau đó thu metrics actuator và dừng stack:

```powershell
$statsJob = Start-Job -ScriptBlock { Set-Location $using:PWD; .\scripts\benchmark\sample-stats.ps1 -Out build\benchmark\docker-stats.csv }
docker compose -f compose.benchmark.yaml --env-file .env.benchmark --profile load run --rm k6
Stop-Job $statsJob; Remove-Job $statsJob
.\scripts\benchmark\collect-metrics.ps1 -Password $env:BENCH_PASSWORD -Out build\benchmark\metrics.json
docker compose -f compose.benchmark.yaml --env-file .env.benchmark down -v
```

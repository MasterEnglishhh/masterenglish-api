param(
    [Parameter(Mandatory = $true)]
    [string]$InputJson,
    [Parameter(Mandatory = $true)]
    [string]$OutputDir
)

$ErrorActionPreference = 'Stop'
$inputFull = (Resolve-Path $InputJson).Path
$outFull = [System.IO.Path]::GetFullPath($OutputDir)
New-Item -ItemType Directory -Path $outFull -Force | Out-Null

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$sharedModelCache = Join-Path $repoRoot 'build/pronunciations/model'
New-Item -ItemType Directory -Path $sharedModelCache -Force | Out-Null

Copy-Item $inputFull (Join-Path $outFull 'input.json') -Force
Copy-Item (Join-Path $PSScriptRoot 'generate_enrichment.py') (Join-Path $outFull 'generate_enrichment.py') -Force

docker build -t masterenglish-pronunciation:piper-1.8.0 $PSScriptRoot
if ($LASTEXITCODE -ne 0) { throw 'Cannot ensure Piper Docker image.' }

docker run --rm `
    --cpus 4 --memory 3g `
    --entrypoint python `
    --mount "type=bind,source=$outFull,target=/work" `
    --mount "type=bind,source=$sharedModelCache,target=/model-cache" `
    masterenglish-pronunciation:piper-1.8.0 `
    /work/generate_enrichment.py --input /work/input.json --output /work --model-dir /model-cache

if ($LASTEXITCODE -ne 0) { throw 'Enrichment audio/manifest generation failed.' }
Remove-Item (Join-Path $outFull 'generate_enrichment.py') -Force -ErrorAction SilentlyContinue
Write-Output "Enrichment manifest and MP3 files ready at: $outFull\manifest.json"

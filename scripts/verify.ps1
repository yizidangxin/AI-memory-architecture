[CmdletBinding()]
param(
    [switch]$SkipInspect,
    [switch]$Backup
)

# Fast local gate: compile + unit/contract tests + static inspection.
# Full release gate (coverage, performance, acceptance.json) is scripts/acceptance.ps1.
# Native tools (mvn/javac/java) log to stderr; Stop would treat that as a script failure.
# Keep Continue and gate on $LASTEXITCODE explicitly, same convention as acceptance.ps1.
$ErrorActionPreference = 'Continue'
$root = Split-Path -Parent $PSScriptRoot
Push-Location $root
try {
    $reportsDir = Join-Path $root 'build/reports'
    New-Item -ItemType Directory -Force $reportsDir | Out-Null

    if ($Backup) {
        & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot 'backup.ps1')
        if ($LASTEXITCODE -ne 0) { Write-Host 'backup failed; aborting verify.' -ForegroundColor Red; exit 1 }
    }

    $mvnCommand = Get-Command mvn -ErrorAction SilentlyContinue
    if (-not $mvnCommand) { throw 'Maven 3.9+ not found on PATH.' }
    $mvn = $mvnCommand.Source

    $log = Join-Path $reportsDir 'mvn-quick.log'
    & $mvn -q clean verify *> $log
    if ($LASTEXITCODE -ne 0) {
        Write-Host "mvn clean verify failed; see $log" -ForegroundColor Red
        exit 1
    }

    $tests = 0
    foreach ($file in Get-ChildItem (Join-Path $root 'target/surefire-reports') -Filter 'TEST-*.xml' -ErrorAction SilentlyContinue) {
        [xml]$xml = Get-Content -LiteralPath $file.FullName -Raw
        $tests += [int]$xml.testsuite.tests
    }
    Write-Host "mvn clean verify passed; tests=$tests" -ForegroundColor Green

    if (-not $SkipInspect) {
        $inspect = Join-Path $PSScriptRoot 'inspect.ps1'
        & powershell -NoProfile -ExecutionPolicy Bypass -File $inspect
        if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    }
    exit 0
} finally {
    Pop-Location
}

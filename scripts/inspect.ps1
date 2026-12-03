[CmdletBinding()]
param(
    [switch]$SkipCompile,
    [string]$JarPath = 'target/memory-library-3.0.0.jar'
)

# Static inspection for the memory library. No Maven required; uses javac + the bundled gson jar.
# Exit codes: 0 = no errors (warnings allowed), 1 = at least one error.
# Native javac may write warnings to stderr; do not let that abort the inspection.
$ErrorActionPreference = 'Continue'
$root = Split-Path -Parent $PSScriptRoot
Push-Location $root

$errors = New-Object System.Collections.ArrayList
$warnings = New-Object System.Collections.ArrayList
$checks = New-Object System.Collections.ArrayList

function Add-Check([string]$name, [string]$status, [string]$detail) {
    [void]$checks.Add([ordered]@{ name = $name; status = $status; detail = $detail })
}
function Add-Error([string]$message) {
    [void]$errors.Add($message)
    Add-Check $message 'error' ''
}
function Add-Warning([string]$message) {
    [void]$warnings.Add($message)
    Add-Check $message 'warning' ''
}

try {
    # 1. Required layout
    $required = @(
        'pom.xml', 'config/memory.properties',
        'src/core', 'integration', 'test', 'scripts',
        'README.md', 'ARCHITECTURE.md', 'INTEGRATION.md', 'CONFIG.md',
        'KNOWN-LIMITS.md', 'CHANGELOG.md'
    )
    foreach ($item in $required) {
        if (Test-Path (Join-Path $root $item)) {
            Add-Check "required:$item" 'ok' ''
        } else {
            Add-Error "missing required path: $item"
        }
    }

    # 2. The library must expose a single `core` package; anything else is out of place
    $unexpected = @(Get-ChildItem (Join-Path $root 'src') -Directory -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -ne 'core' })
    if ($unexpected.Count -gt 0) {
        Add-Error "unexpected top-level package(s) under src: $($unexpected.Name -join ', ')"
    } else {
        Add-Check 'single-core-package' 'ok' ''
    }

    # 3. Compile every source file, resolving gson from the local Maven repository
    $classCount = 0
    if (-not $SkipCompile) {
        $javac = Get-Command javac -ErrorAction SilentlyContinue
        $gson = Join-Path $env:USERPROFILE '.m2/repository/com/google/code/gson/gson/2.15.0/gson-2.15.0.jar'
        if (-not (Test-Path $gson)) {
            $gson = Get-ChildItem (Join-Path $env:USERPROFILE '.m2/repository') -Recurse -Filter 'gson-2.15.0.jar' -ErrorAction SilentlyContinue |
                Select-Object -First 1 -ExpandProperty FullName
        }
        if (-not $javac) {
            Add-Error 'javac not found on PATH'
        } elseif (-not $gson) {
            Add-Error 'gson-2.15.0.jar not found in the local Maven repository; run mvn clean verify first'
        } else {
            $temp = Join-Path $root ('build/inspect-tmp-' + [DateTimeOffset]::Now.ToUnixTimeMilliseconds())
            New-Item -ItemType Directory -Force $temp | Out-Null
            $sources = @(Get-ChildItem (Join-Path $root 'src') -Recurse -Filter '*.java' |
                ForEach-Object { $_.FullName })
            & $javac.Source '-encoding' 'UTF-8' '-d' $temp '-cp' $gson $sources 2>&1 | Out-Null
            if ($LASTEXITCODE -ne 0) {
                Add-Error 'javac failed; run javac manually for details'
            } else {
                $classCount = @(Get-ChildItem $temp -Recurse -Filter '*.class').Count
                Add-Check 'source-compiles' 'ok' "$classCount class files"
            }
        }
    }

    # 4. Jar exists, matches source count, is newer than source, has no legacy classes
    $jar = Join-Path $root $JarPath
    if (-not (Test-Path $jar)) {
        Add-Warning "jar not found: $JarPath (run scripts/verify.ps1)"
    } else {
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        $zip = [System.IO.Compression.ZipFile]::OpenRead($jar)
        try {
            $jarClasses = @($zip.Entries | Where-Object { $_.FullName -match '^core/.*\.class$' }).Count
            $outsideCore = @($zip.Entries | Where-Object {
                $_.FullName -match '\.class$' -and $_.FullName -notmatch '^core/' }).Count
        } finally {
            $zip.Dispose()
        }
        if ($outsideCore -gt 0) { Add-Error "jar contains $outsideCore class entr(ies) outside core/" }
        if ($classCount -gt 0 -and $jarClasses -ne $classCount) {
            Add-Error "jar/source class mismatch: jar=$jarClasses source=$classCount"
        } else {
            Add-Check 'jar-class-count' 'ok' "$jarClasses core classes"
        }

        $jarTime = (Get-Item $jar).LastWriteTimeUtc
        $newestSource = Get-ChildItem (Join-Path $root 'src') -Recurse -Filter '*.java' |
            Sort-Object LastWriteTimeUtc -Descending | Select-Object -First 1
        if ($newestSource -and $jarTime -lt $newestSource.LastWriteTimeUtc) {
            Add-Warning "jar is older than src/$($newestSource.Name); rebuild before handing off"
        } else {
            Add-Check 'jar-freshness' 'ok' ''
        }
    }

    # 5. Test inventory
    $testCount = 0
    foreach ($file in Get-ChildItem (Join-Path $root 'test') -Filter '*.java') {
        $text = Get-Content -LiteralPath $file.FullName -Raw
        $testCount += ([regex]::Matches($text, '@Test')).Count
    }
    if ($testCount -lt 17) {
        Add-Warning "only $testCount @Test methods; delivery baseline expects at least 17"
    } else {
        Add-Check 'test-inventory' 'ok' "$testCount @Test methods"
    }

    # 6. Acceptance report consistency (external blockers are warnings, not errors)
    $acceptancePath = Join-Path $root 'build/reports/acceptance.json'
    if (-not (Test-Path $acceptancePath)) {
        Add-Warning 'build/reports/acceptance.json not found; run scripts/acceptance.ps1'
    } else {
        $acceptance = Get-Content $acceptancePath -Raw | ConvertFrom-Json
        Add-Check 'acceptance-status' 'info' "status=$($acceptance.status)"
        if ($acceptance.status -ne 'pass') {
            Add-Warning "acceptance status is $($acceptance.status); check notAccepted"
        }
        if ($testCount -gt 0 -and $acceptance.tests.count -ne $testCount) {
            Add-Warning "acceptance.json tests=$($acceptance.tests.count) but source has $testCount @Test methods"
        }
        try {
            $generated = [DateTimeOffset]::Parse($acceptance.generatedAt).UtcDateTime
            if (Test-Path $jar) {
                $jarTime = (Get-Item $jar).LastWriteTimeUtc
                if ($generated -lt $jarTime) {
                    Add-Warning 'acceptance.json is older than the jar; rerun scripts/acceptance.ps1'
                }
            }
        } catch {
            Add-Warning 'acceptance.json has an unparseable generatedAt'
        }
    }

    # 7. Config keys
    $configPath = Join-Path $root 'config/memory.properties'
    if (Test-Path $configPath) {
        $keys = @{}
        foreach ($line in Get-Content $configPath) {
            if ($line -match '^\s*([A-Za-z0-9_.]+)\s*=') { $keys[$matches[1]] = $true }
        }
        $requiredKeys = @(
            'decay.l8.baseSeconds', 'retrieval.minimumRelevance',
            'expression.urgeThreshold', 'expression.cooldownSeconds',
            'context.totalBudgetChars'
        )
        foreach ($key in $requiredKeys) {
            if (-not $keys.ContainsKey($key)) { Add-Error "config missing key: $key" }
        }
        Add-Check 'config-keys' 'ok' "$($keys.Count) keys"
    }

    # 8. Architecture smells
    $coreFiles = @(Get-ChildItem (Join-Path $root 'src/core') -Recurse -Filter '*.java')
    $clockHits = @($coreFiles | Select-String -Pattern 'System\.currentTimeMillis\s*\(')
    if ($clockHits.Count -gt 0) {
        Add-Warning "$($clockHits.Count) direct System.currentTimeMillis() call(s) in core; prefer injected Clock"
    }

    $storeWrites = @($coreFiles | Select-String -Pattern 'store\.add\s*\(' |
        Where-Object { $_.Path -notmatch '[\\/]core[\\/](store|api)[\\/]' })
    if ($storeWrites.Count -gt 0) {
        Add-Error "$($storeWrites.Count) store.add() call(s) outside core/store and core/api"
    }

    $gsonHits = @($coreFiles | Select-String -Pattern 'new\s+Gson\s*\(' |
        Where-Object { $_.Path -notmatch '[\\/]core[\\/]store[\\/]' })
    if ($gsonHits.Count -gt 0) {
        Add-Warning "$($gsonHits.Count) new Gson() outside core/store"
    }

    $todoHits = @($coreFiles | Select-String -Pattern '\b(TODO|FIXME)\b')
    if ($todoHits.Count -gt 0) {
        Add-Warning "$($todoHits.Count) TODO/FIXME marker(s) in core"
    }

    # 9. Report
    $reportDir = Join-Path $root 'build/reports'
    New-Item -ItemType Directory -Force $reportDir | Out-Null
    $result = [ordered]@{
        schemaVersion = 1
        generatedAt = [DateTimeOffset]::Now.ToString('o')
        root = $root
        errors = @($errors)
        warnings = @($warnings)
        checks = @($checks)
    }
    $result | ConvertTo-Json -Depth 6 | Set-Content -Encoding utf8 (Join-Path $reportDir 'inspection.json')

    Write-Host ''
    Write-Host '=== inspect summary ==='
    foreach ($check in $checks) {
        $line = '[{0,-7}] {1}' -f $check.status, $check.name
        if ($check.detail) { $line += " - $($check.detail)" }
        Write-Host $line
    }
    Write-Host ''
    Write-Host ("errors={0} warnings={1} report=build/reports/inspection.json" -f $errors.Count, $warnings.Count)
    if ($errors.Count -gt 0) { exit 1 }
    exit 0
} finally {
    Pop-Location
}


# Windows PowerShell 5 turns any native stderr line into a terminating error under 'Stop'.
# Native tools (mvn/javac/java) legitimately log to stderr, so we keep 'Continue' and gate on
# explicit $LASTEXITCODE checks below; script-level failures still use `throw`.
$ErrorActionPreference = 'Continue'
$root = Split-Path -Parent $PSScriptRoot
$previousTemp = $env:TEMP
$previousTmp = $env:TMP
$stableTemp = Join-Path $root 'build/test-tmp'
New-Item -ItemType Directory -Force $stableTemp | Out-Null
$env:TEMP = $stableTemp
$env:TMP = $stableTemp
Push-Location $root
$reportsDir = Join-Path $root 'build/reports'
try {
    New-Item -ItemType Directory -Force $reportsDir | Out-Null
    # Canonical test reports live under target/surefire-reports; drop any stale duplicate copy.
    Remove-Item -Recurse -Force (Join-Path $reportsDir 'surefire') -ErrorAction SilentlyContinue
    $mvnCommand = Get-Command mvn -ErrorAction SilentlyContinue
    if (-not $mvnCommand) { throw 'Maven 3.9+ is required (or place it on PATH).' }
    $mvn = $mvnCommand.Source
    & $mvn -q clean verify *> (Join-Path $reportsDir 'maven-verify.log')
    $mavenExit = $LASTEXITCODE
    if ($mavenExit -ne 0) { throw "mvn clean verify failed; see build/reports/maven-verify.log (exit $mavenExit)." }

    $repo = Join-Path $env:USERPROFILE '.m2/repository'
    $gson = Join-Path $repo 'com/google/code/gson/gson/2.15.0/gson-2.15.0.jar'
    $agent = Join-Path $repo 'org/jacoco/org.jacoco.agent/0.8.12/org.jacoco.agent-0.8.12-runtime.jar'
    if (-not (Test-Path $agent)) {
        # A clean verify does not resolve the JaCoCo runtime agent, so fetch it once (pinned version).
        New-Item -ItemType Directory -Force (Split-Path -Parent $agent) | Out-Null
        Invoke-WebRequest -Uri 'https://repo1.maven.org/maven2/org/jacoco/org.jacoco.agent/0.8.12/org.jacoco.agent-0.8.12-runtime.jar' -OutFile $agent -UseBasicParsing
    }
    $java = (Get-Command java -ErrorAction Stop).Source
    $allJars = Get-ChildItem $repo -Recurse -Filter '*.jar' | ForEach-Object { $_.FullName }
    $testClasspath = @((Join-Path $root 'target/classes'), (Join-Path $root 'target/test-classes')) + $allJars
    $testClasspathText = $testClasspath -join ';'
    $execFile = 'target/jacoco.exec'
    Remove-Item -LiteralPath $execFile -Force -ErrorAction SilentlyContinue
    foreach ($entry in @(
        @{ Class = 'core.api.AcceptanceContractTest'; Args = @() },
        @{ Class = 'RuleLifecycleTest'; Args = @() },
        @{ Class = 'StoreReliabilityTest'; Args = @() },
        @{ Class = 'core.api.MemoryTest'; Args = @('build/acceptance-data') }
    )) {
        # Use a relative destfile: Java's agent option parser on Windows mishandles a Unicode absolute path.
        $agentArg = "-javaagent:$agent=destfile=$execFile,append=true"
        & $java $agentArg '-XX:ActiveProcessorCount=4' '-Xmx256m' '-cp' $testClasspathText $entry.Class @($entry.Args) *> (Join-Path $reportsDir ("coverage-" + $entry.Class + '.log'))
        if ($LASTEXITCODE -ne 0) { throw "$($entry.Class) coverage harness failed; see build/reports/coverage-$($entry.Class).log." }
    }

    $integrationClasses = Join-Path $root 'target/integration-classes'
    New-Item -ItemType Directory -Force $integrationClasses | Out-Null
    & javac -encoding UTF-8 -cp "$(Join-Path $root 'target/classes');$gson" -d $integrationClasses integration/FakeServerAdapter.java integration/PerformanceBenchmark.java
    if ($LASTEXITCODE -ne 0) { throw 'Could not compile integration examples.' }
    & $java '-XX:ActiveProcessorCount=4' '-Xmx256m' '-cp' "$integrationClasses;$(Join-Path $root 'target/classes');$gson" integration.FakeServerAdapter *> (Join-Path $reportsDir 'fake-adapter.log')
    if ($LASTEXITCODE -ne 0) { throw 'FakeServerAdapter did not run; see build/reports/fake-adapter.log.' }
    & $java '-XX:ActiveProcessorCount=4' '-Xmx256m' '-cp' "$integrationClasses;$(Join-Path $root 'target/classes');$gson" integration.PerformanceBenchmark *> (Join-Path $reportsDir 'performance-run.log')
    if ($LASTEXITCODE -ne 0) { throw 'Performance benchmark failed; see build/reports/performance-run.log.' }

    & $mvn "-Dmaven.repo.local=$repo" -q jacoco:report *> (Join-Path $reportsDir 'coverage-report.log')
    if ($LASTEXITCODE -ne 0) { throw 'JaCoCo report generation failed; see build/reports/coverage-report.log.' }
    $csv = Import-Csv target/site/jacoco/jacoco.csv
    $coreRows = @($csv | Where-Object { $_.PACKAGE -like 'core*' })
    $coreLineMissed = [int](($coreRows | Measure-Object -Property LINE_MISSED -Sum).Sum)
    $coreLineCovered = [int](($coreRows | Measure-Object -Property LINE_COVERED -Sum).Sum)
    $ruleRows = @($csv | Where-Object { $_.PACKAGE -eq 'core.rules' })
    $ruleBranchMissed = [int](($ruleRows | Measure-Object -Property BRANCH_MISSED -Sum).Sum)
    $ruleBranchCovered = [int](($ruleRows | Measure-Object -Property BRANCH_COVERED -Sum).Sum)
    $coreLineRatio = if (($coreLineMissed + $coreLineCovered) -eq 0) { 0 } else { $coreLineCovered / ($coreLineMissed + $coreLineCovered) }
    $ruleBranchRatio = if (($ruleBranchMissed + $ruleBranchCovered) -eq 0) { 1 } else { $ruleBranchCovered / ($ruleBranchMissed + $ruleBranchCovered) }

    [xml]$surefire = '<testsuites/>'
    $reports = Get-ChildItem target/surefire-reports -Filter 'TEST-*.xml'
    $tests = 0; $failures = 0; $errors = 0; $skipped = 0
    foreach ($report in $reports) {
        [xml]$xml = Get-Content -LiteralPath $report.FullName -Raw
        $suite = $xml.testsuite
        $tests += [int]$suite.tests; $failures += [int]$suite.failures; $errors += [int]$suite.errors; $skipped += [int]$suite.skipped
    }
    $performance = Get-Content (Join-Path $reportsDir 'performance.json') -Raw | ConvertFrom-Json
    $perfPass = $performance.records -eq 10000 -and $performance.queriesPerOperation -eq 1000 `
        -and $performance.retrievalP95Ms -le 30 -and $performance.contextP95Ms -le 50 `
        -and $performance.coldLoadMs -le 300 -and $performance.sampledPeakHeapBytes -le 268435456 `
        -and $performance.deletionP95Ms -le 100

    # These are intentionally not inferred from passing unit tests; they require missing local functionality or the live server.
    $notAccepted = @('server-test-account-login-chat-reconnect-delete-smoke-test-not-run')
    $checksPass = $tests -gt 0 -and $failures -eq 0 -and $errors -eq 0 -and $skipped -eq 0 `
        -and $coreLineRatio -ge .70 -and $ruleBranchRatio -ge .80 -and $perfPass
    $status = if ($checksPass -and $notAccepted.Count -eq 0) { 'pass' } else { 'fail' }
    $result = [ordered]@{
        schemaVersion = 1; status = $status; generatedAt = [DateTimeOffset]::Now.ToString('o')
        build = [ordered]@{ command = 'mvn clean verify'; result = 'passed'; jar = 'target/memory-library-3.0.0.jar' }
        tests = [ordered]@{ count = $tests; failures = $failures; errors = $errors; skipped = $skipped }
        coverage = [ordered]@{ source = 'JaCoCo 0.8.12 current harness execution'; coreLine = [math]::Round($coreLineRatio, 4); rulesBranch = [math]::Round($ruleBranchRatio, 4); requiredCoreLine = .70; requiredRulesBranch = .80; passed = ($coreLineRatio -ge .70 -and $ruleBranchRatio -ge .80) }
        performance = [ordered]@{ source = 'build/reports/performance.json'; passed = $perfPass; measurements = $performance }
        integration = [ordered]@{ fakeAdapter = 'passed'; realServerSmoke = 'not-run' }
        notAccepted = $notAccepted
    }
    $result | ConvertTo-Json -Depth 8 | Set-Content -Encoding utf8 (Join-Path $reportsDir 'acceptance.json')
    if ($status -ne 'pass') { throw 'Acceptance status is fail; see build/reports/acceptance.json for exact unmet requirements.' }
} finally {
    Pop-Location
    if ($null -eq $previousTemp) { Remove-Item Env:TEMP -ErrorAction SilentlyContinue } else { $env:TEMP = $previousTemp }
    if ($null -eq $previousTmp) { Remove-Item Env:TMP -ErrorAction SilentlyContinue } else { $env:TMP = $previousTmp }
}

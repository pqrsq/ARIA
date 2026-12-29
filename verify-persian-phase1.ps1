# Owner-run helper for the Persian Phase 1 working tree.
# Run from Windows PowerShell with JDK 17 and the Android SDK configured.
# This script does not perform the spoken device protocol in
# docs/PHASE-PERSIAN-PHASE-1.md and does not claim device verification.

param(
    [int]$ExpectedJvmTests = 817
)

$ErrorActionPreference = "Stop"
Push-Location $PSScriptRoot
try {
    & .\gradlew :app:testDebugUnitTest --rerun-tasks
    if ($LASTEXITCODE -ne 0) { throw "STOP: testDebugUnitTest failed." }

    $xmlFiles = Get-ChildItem .\app\build\test-results\testDebugUnitTest\*.xml
    if ($xmlFiles.Count -eq 0) { throw "STOP: no JVM test XML files were produced." }

    $suites = $xmlFiles | ForEach-Object {
        [xml]$doc = Get-Content -Raw $_.FullName
        $doc.SelectNodes("//testsuite")
    }
    $tests = ($suites | Measure-Object -Property tests -Sum).Sum
    $failures = ($suites | Measure-Object -Property failures -Sum).Sum
    $errors = ($suites | Measure-Object -Property errors -Sum).Sum
    $skipped = ($suites | Measure-Object -Property skipped -Sum).Sum

    [PSCustomObject]@{
        Total    = $tests
        Failed   = $failures
        Errors   = $errors
        Skipped  = $skipped
        Expected = $ExpectedJvmTests
    } | Format-List

    if ($tests -ne $ExpectedJvmTests -or $failures -ne 0 -or $errors -ne 0 -or $skipped -ne 0) {
        throw "STOP: expected $ExpectedJvmTests JVM tests with 0 failures/errors/skipped; read the XML totals above."
    }

    & .\gradlew :app:connectedDebugAndroidTest
    if ($LASTEXITCODE -ne 0) { throw "STOP: connectedDebugAndroidTest failed; inspect its device results." }

    & .\gradlew :app:lintDebug --rerun-tasks
    if ($LASTEXITCODE -ne 0) { throw "STOP: lintDebug failed." }

    & .\gradlew :app:assembleRelease
    if ($LASTEXITCODE -ne 0) { throw "STOP: assembleRelease failed." }

    Write-Host "Gradle commands completed. The spoken A56/A51 protocol and instrumented XML totals still require owner review."
    Write-Host "verification pending — owner run"
} finally {
    Pop-Location
}

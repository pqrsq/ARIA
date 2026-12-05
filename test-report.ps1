[xml]$xml = Get-Content (Get-ChildItem .\app\build\test-results\testDebugUnitTest\*.xml).FullName

$tests = Get-ChildItem .\app\build\test-results\testDebugUnitTest\*.xml | ForEach-Object {
    [xml]$doc = Get-Content $_.FullName
    $doc.SelectNodes("//testsuite")
}

[PSCustomObject]@{
    Total    = ($tests | Measure-Object -Property tests -Sum).Sum
    Passed   = ($tests | Measure-Object -Property tests -Sum).Sum - ($tests | Measure-Object -Property failures -Sum).Sum - ($tests | Measure-Object -Property errors -Sum).Sum - ($tests | Measure-Object -Property skipped -Sum).Sum
    Failed   = ($tests | Measure-Object -Property failures -Sum).Sum
    Errors   = ($tests | Measure-Object -Property errors -Sum).Sum
    Skipped  = ($tests | Measure-Object -Property skipped -Sum).Sum
}
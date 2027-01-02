#!/usr/bin/env pwsh
# Validate the full debug JVM test run. A filtered test run is insufficient.
$ErrorActionPreference = 'Stop'
$expectedCount = 816
$grandTotal = 0
$unsuccessful = 0

foreach ($module in 'app', 'core/crypto', 'core/database', 'core/model', 'core/security') {
    $directory = Join-Path $PSScriptRoot "../$module/build/test-results/testDebugUnitTest"
    $reports = Get-ChildItem -Path $directory -Filter "TEST-*.xml" -File
    if (!$reports) { throw "Missing test results for $module" }
    $count = 0
    foreach ($report in $reports) {
        [xml]$document = Get-Content -LiteralPath $report.FullName -Raw
        $suite = $document.testsuite
        $count += [int]$suite.tests
        $unsuccessful += [int]$suite.failures + [int]$suite.errors + [int]$suite.skipped
    }
    if (!$count) { throw "No tests ran in $module" }
    Write-Host "$module ran $count tests"
    $grandTotal += $count
}

if ($unsuccessful) { throw "$unsuccessful tests failed, errored or were skipped" }
if ($grandTotal -ne $expectedCount) {
    throw "Expected $expectedCount tests and found $grandTotal. Check the full run against docs/TEST_COVERAGE.md."
}
Write-Host "All $grandTotal JVM tests passed."

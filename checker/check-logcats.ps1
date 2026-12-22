# Reads the logcat files of the emulator tests (CI) and fails if the app's own code broke a StrictMode rule: disk or network on the
# main thread, slow calls, resources never closed. The phone checker has the same rule (M02.fix.strictmode); here it is known earlier.
# Usage:  pwsh -File checker/check-logcats.ps1 -Folder app/build/outputs/androidTest-results
param([Parameter(Mandatory = $true)][string]$Folder)

. (Join-Path (Join-Path $PSScriptRoot 'lib') 'Common.ps1')

$files = @(Get-ChildItem -Path $Folder -Recurse -Filter 'logcat-*.txt' -ErrorAction SilentlyContinue)
if ($files.Count -eq 0) { Write-Host "STRICTMODE: no logcat files in $Folder"; exit 1 }
$count = 0
foreach ($file in $files) {
    $ours = @(Get-StrictModeViolations -Lines @(Get-Content -LiteralPath $file.FullName) | Where-Object { $_.FromApp })
    foreach ($v in $ours) {
        $count++
        Write-Host ('TEST FAILED: StrictMode in {0}: {1}' -f $file.BaseName.Replace('logcat-', ''), $v.Summary)
        $v.Frames | Select-Object -First 25 | ForEach-Object { Write-Host "    at $_" }
    }
}
Write-Host ('STRICTMODE: {0} violation(s) from app code in {1} logcat files' -f $count, $files.Count)
if ($count -gt 0) { exit 1 }
exit 0

<#
.SYNOPSIS
  Renames the app in one step: updates brand.properties (name, application id, repo name, log prefix) and the
  name in README/docs. Kotlin packages are neutral (dev.rrachitp.mtl) and never change.
  Warning: a new applicationId installs as a separate app on phones.

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File .\scripts\rename.ps1 -NewName "Lumen"
#>
param(
    [Parameter(Mandatory)][string]$NewName,
    [string]$NewApplicationId = ''
)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$brandPath = Join-Path $root 'brand.properties'
$text = [IO.File]::ReadAllText($brandPath)
$old = ([regex]::Match($text, '(?m)^appName=(.+)$')).Groups[1].Value.Trim()
$oldRepo = ([regex]::Match($text, '(?m)^repoName=(.+)$')).Groups[1].Value.Trim()
$slug = ($NewName.ToLowerInvariant() -replace '[^a-z0-9]+', '-').Trim('-')
if (-not $NewApplicationId) { $NewApplicationId = "dev.rrachitp.$($slug -replace '-', '')" }
$text = $text -replace '(?m)^appName=.*$', "appName=$NewName"
$text = $text -replace '(?m)^applicationId=.*$', "applicationId=$NewApplicationId"
$text = $text -replace '(?m)^repoName=.*$', "repoName=$slug"
$text = $text -replace '(?m)^logFilePrefix=.*$', "logFilePrefix=$slug"
$enc = New-Object System.Text.UTF8Encoding($false)
[IO.File]::WriteAllText($brandPath, $text, $enc)
$docs = @(Get-ChildItem -Path $root -Filter 'README.md') + @(Get-ChildItem -Path (Join-Path $root 'docs') -Recurse -Include '*.md', '*.txt')
foreach ($f in $docs) {
    $c = [IO.File]::ReadAllText($f.FullName)
    $c = $c -replace [regex]::Escape($old), $NewName -replace "rrachitp/$([regex]::Escape($oldRepo))\b", "rrachitp/$slug"
    [IO.File]::WriteAllText($f.FullName, $c, $enc)
}
Write-Host "Renamed '$old' -> '$NewName' (id $NewApplicationId, repo $slug)." -ForegroundColor Green
Write-Host "Next: rename the GitHub repo (gh repo rename $slug) and the local folder, then rebuild." -ForegroundColor Yellow

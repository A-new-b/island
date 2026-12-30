#Requires -Version 7.2
<#
.SYNOPSIS
Assemble an offline trial card from a Build-Pilot report and the reviewed device screenshots.
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory)] [string] $Checks,
    [Parameter(Mandatory)] [string] $Screenshots,
    [Parameter(Mandatory)] [string] $Destination
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$reportPath = (Resolve-Path -LiteralPath $Checks).Path
$images = (Resolve-Path -LiteralPath $Screenshots).Path
$folder = (Resolve-Path -LiteralPath $Destination).Path
$checksData = Get-Content -LiteralPath $reportPath -Raw -Encoding utf8 | ConvertFrom-Json
$version = [string]$checksData.version
$code = [int]$checksData.versionCode
if ($code -lt 1 -or $version -notmatch '^\d+\.\d+\.\d+$' -or
    $checksData.applicationId -ne 'app.island.plus' -or $checksData.lint -ne 'clean' -or
    $checksData.unit.tests -lt 1 -or $checksData.unit.failures -or $checksData.unit.skipped -or $checksData.unit.errors) {
    throw 'Invalid build or test report'
}
$name = "Island-v$code-$version.apk"
$package = Join-Path (Split-Path -Parent $reportPath) $name
if ($checksData.apk -cne $name -or (Get-FileHash -LiteralPath $package).Hash -ne $checksData.sha256) {
    throw 'APK does not match checks.json'
}

$source = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'pilot-guide.html.in') -Raw -Encoding utf8
$source = $source.Replace("`r`n", "`n").TrimEnd() + "`n"
if ($source -match 'https?://|<iframe|<form\b|\bfetch\s*\(|sendBeacon|localStorage|document\.cookie') {
    throw 'Guide must work offline without collecting personal data'
}
$source = $source.Replace('BUILD_LABEL', "V$code").Replace('VERSION_NAME', $version)
$source = $source.Replace('APK_HASH', $checksData.sha256.ToLowerInvariant()).Replace('APK_NAME', $name)
$hero = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..\..\frontend\assets\isle.webp')).Path
$source = $source.Replace('HERO_IMAGE', 'data:image/webp;base64,' + [Convert]::ToBase64String([IO.File]::ReadAllBytes($hero)))
$kinds = @('home','fallback','import','batch','similar')
if ($code -ge 19) { $kinds += 'wide' }
else { $source = $source -replace '(?s)<div id="wide-tip">.*?</div>\n', '' }
foreach ($kind in $kinds) {
    $label = if ($kind -eq 'wide') { 'rotate-landscape-at-return' } else { $kind }
    $file = Join-Path $images "v$code-$label.png"
    $bytes = [IO.File]::ReadAllBytes($file)
    # Verify orientation as well as the raw, unmodified screenshot dimensions.
    $size = if ($kind -eq 'wide') { '00000618000002D0' } else { '000002D000000618' }
    if ($bytes.Length -lt 24 -or [Convert]::ToHexString($bytes, 0, 24) -cne ('89504E470D0A1A0A0000000D49484452' + $size)) {
        throw "PNG size or orientation mismatch for $kind"
    }
    $marker = "SHOT_" + $kind.ToUpperInvariant()
    if (-not $source.Contains($marker)) { throw "Missing screenshot marker for $kind" }
    $source = $source.Replace($marker, 'data:image/png;base64,' + [Convert]::ToBase64String($bytes))
}
if ($source -match 'SHOT_[A-Z]|HERO_IMAGE|APK_HASH|APK_NAME|VERSION_NAME|BUILD_LABEL') { throw 'Unresolved template variable' }
$path = Join-Path $folder "Island-v$code-guide.html"
if (Test-Path -LiteralPath $path) { throw "Refusing to overwrite an existing guide in $folder" }
[IO.File]::WriteAllText($path, $source, [Text.UTF8Encoding]::new($false))
Write-Output $path

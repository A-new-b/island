#Requires -Version 7.2
<#
.SYNOPSIS
Build and verify one Island trial APK. No installation, publishing, API calls or Git writes.
#>
[CmdletBinding()]
param(
    [string] $ToolRoot = 'E:\IslandTools',
    [string] $OutputRoot,
    [string] $BaselineApk,
    [switch] $AllowDownloads
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$android = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
$repoRoot = Split-Path -Parent $android
if (-not $OutputRoot) { $OutputRoot = Join-Path $repoRoot 'project-work\android-personal-pilot\results' }
$OutputRoot = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputRoot)
if ($BaselineApk) { $BaselineApk = (Resolve-Path -LiteralPath $BaselineApk).Path }
$ToolRoot = (Resolve-Path -LiteralPath $ToolRoot).Path
$jdk = Join-Path $ToolRoot 'jdk17'
$homeDir = Join-Path $ToolRoot 'android-home'
$sdkDir = Join-Path $ToolRoot 'sdk'
$toolsDir = Join-Path $sdkDir 'build-tools\35.0.0'
$signer = Join-Path $toolsDir 'apksigner.bat'
$aapt = Join-Path $toolsDir 'aapt2.exe'
$gradle = Join-Path $ToolRoot 'gradle-8.11.1\bin\gradle.bat'
foreach ($path in @($signer, $aapt, $gradle, (Join-Path $jdk 'bin\java.exe'), (Join-Path $sdkDir 'platforms\android-35\android.jar'))) {
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { throw "Missing tool $path" }
}

function Get-IslandSigningInfo([string] $Apk) {
    $signLog = @(& $signer verify --verbose --print-certs $Apk 2>&1)
    if ($LASTEXITCODE -ne 0) { throw "Bad signature on $Apk" }
    $fingerprints = @($signLog | ForEach-Object {
        if ($_ -match '^Signer #\d+ certificate SHA-256 digest:\s*([0-9a-f]{64})\s*$') { $Matches[1].ToLowerInvariant() }
    })
    if ($fingerprints.Count -ne 1) { throw 'Exactly one signing certificate is expected' }
    if (-not ($signLog -match '^Verified using v2 scheme .*: true')) { throw 'APK v2 signature required' }
    $badging = @(& $aapt dump badging $Apk 2>&1)
    if ($LASTEXITCODE -ne 0) { throw 'Cannot read the packaged manifest' }
    $summary = $badging -join [Environment]::NewLine
    if ($summary -notmatch "(?m)^package: name='app\.island\.plus' versionCode='(\d+)' versionName='([^']+)'") {
        throw 'The output must be the Island trial app'
    }
    $code = [int]$Matches[1]
    $version = $Matches[2]
    if ($summary -match '(?m)^application-debuggable') { throw 'Refusing a debuggable APK' }
    if ($summary -notmatch "(?m)^(?:minSdkVersion|sdkVersion):'26'" -or $summary -notmatch "(?m)^targetSdkVersion:'35'") {
        throw 'Review API support and update verification before changing the target'
    }
    return [pscustomobject]@{ certificate = $fingerprints[0]; versionCode = $code; version = $version; log = $signLog }
}

$variables = @{
    JAVA_HOME = $jdk
    ANDROID_HOME = $sdkDir
    ANDROID_SDK_ROOT = $sdkDir
    ANDROID_USER_HOME = $homeDir
    ANDROID_AVD_HOME = (Join-Path $ToolRoot 'avd')
    GRADLE_USER_HOME = (Join-Path $ToolRoot 'gradle')
    GRADLE_OPTS = ('-Dfile.encoding=UTF-8 "-Duser.home=' + $homeDir.Replace('\', '/') + '"')
    Path = (Join-Path $jdk 'bin') + ';' + $env:Path
}
$original = @{}
Push-Location -LiteralPath $android
try {
    foreach ($name in $variables.Keys) {
        $original[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
        [Environment]::SetEnvironmentVariable($name, $variables[$name], 'Process')
    }
    $tasks = @(':app:testTrialUnitTest', ':app:assembleTrial', ':app:lintTrial', '--max-workers', '1', '--console=plain',
        '-Dorg.gradle.jvmargs=-Xmx2200m -XX:ActiveProcessorCount=4 -Dfile.encoding=UTF-8',
        '-Pkotlin.compiler.execution.strategy=in-process')
    if (-not $AllowDownloads) { $tasks += '--offline' }
    $buildLog = @(& $gradle @tasks 2>&1)
    $code = $LASTEXITCODE
    $buildLog | Select-Object -Last 5 | ForEach-Object { Write-Host $_ }
    if ($code -ne 0) {
        $buildLog | Select-Object -Last 90 | ForEach-Object { Write-Host $_ }
        throw "Gradle failed ($code)"
    }
    $testDir = Join-Path $android 'app\build\test-results\testTrialUnitTest'
    $lint = Join-Path $android 'app\build\reports\lint-results-trial.txt'
    $xml = @(Get-ChildItem -LiteralPath $testDir -File -Filter 'TEST-*.xml')
    $totals = [ordered]@{ tests = 0; failures = 0; errors = 0; skipped = 0 }
    foreach ($file in $xml) {
        $suite = ([xml](Get-Content -LiteralPath $file.FullName -Raw -Encoding utf8)).testsuite
        foreach ($metric in @($totals.Keys)) { $totals[$metric] += [int]$suite.$metric }
    }
    if ($totals.tests -lt 1 -or $totals.errors -or $totals.skipped -or $totals.failures) {
        throw "Unverified unit tests $($totals | ConvertTo-Json -Compress)"
    }
    if ((Get-Content -LiteralPath $lint -Raw).Trim() -ne 'No issues found.') { throw 'Review the Android Lint report first' }
    $packageDir = Join-Path $android 'app\build\outputs\apk\trial'
    $meta = Get-Content -LiteralPath (Join-Path $packageDir 'output-metadata.json') -Raw | ConvertFrom-Json
    if ($meta.applicationId -ne 'app.island.plus' -or $meta.variantName -ne 'trial' -or $meta.elements.Count -ne 1) {
        throw 'Expected one trial variant'
    }
    $variant = $meta.elements[0]
    if ($variant.outputFile -ne 'app-trial.apk') { throw 'Unexpected APK output' }
    $file = Join-Path $packageDir $variant.outputFile
    $checked = Get-IslandSigningInfo $file
    if ($variant.versionCode -ne $checked.versionCode -or $variant.versionName -ne $checked.version -or
        $checked.version -notmatch '^\d+\.\d+\.\d+$') { throw 'Packaged version is different from the output metadata' }
    $base = $null
    if ($BaselineApk) {
        $old = Get-IslandSigningInfo $BaselineApk
        if ($old.certificate -ne $checked.certificate -or $old.versionCode -ge $checked.versionCode) {
            throw 'Not a same-signer upgrade from the selected baseline'
        }
        $base = [ordered]@{ versionCode = $old.versionCode; sha256 = (Get-FileHash -LiteralPath $BaselineApk).Hash }
    }
    $slug = "v$($checked.versionCode)-$($checked.version)"
    $report = Join-Path $OutputRoot ($slug + '-' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff'))
    $null = New-Item -Path $report -ItemType Directory
    $copy = Join-Path $report "Island-$slug.apk"
    Copy-Item -LiteralPath $file -Destination $copy
    $digest = (Get-FileHash -LiteralPath $file).Hash
    if ((Get-FileHash -LiteralPath $copy).Hash -ne $digest) { throw 'Copy is different from the build output' }
    Copy-Item -LiteralPath $lint,(Join-Path $android 'app\build\outputs\mapping\trial\mapping.txt') -Destination $report
    foreach ($item in $xml) { Copy-Item -LiteralPath $item.FullName -Destination $report }
    $checked.log | Set-Content -LiteralPath (Join-Path $report 'signing.txt') -Encoding utf8
    $buildLog | Set-Content -LiteralPath (Join-Path $report 'gradle.log') -Encoding utf8
    $record = [ordered]@{
        builtUtc = [DateTime]::UtcNow.ToString('o')
        applicationId = $meta.applicationId
        versionCode = $checked.versionCode
        version = $checked.version
        apk = (Split-Path -Leaf $copy)
        bytes = (Get-Item -LiteralPath $copy).Length
        sha256 = $digest
        signerSha256 = $checked.certificate
        checkedUpgradeFrom = $base
        unit = $totals
        lint = 'clean'
        deviceRun = 'separate'
    }
    $record | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $report 'checks.json') -Encoding utf8
    Write-Output $copy
    Write-Output ("Verified {0} tests and APK SHA-256 {1}" -f $totals.tests, $digest)
} finally {
    foreach ($name in $original.Keys) {
        [Environment]::SetEnvironmentVariable($name, $original[$name], 'Process')
    }
    Pop-Location
}

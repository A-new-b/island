# Run only on the disposable AVD created for this project. Preselect a blog card in the demo feed.
param(
    [Parameter(Mandatory)][string]$Adb,
    [Parameter(Mandatory)][string]$Report,
    [ValidateRange(1,20)][int]$Count = 20
)
$ErrorActionPreference = 'Stop'
$device = 'emulator-5576'
function Invoke-IslandDevice([string[]]$Command) {
    $output = & $Adb -s $device @Command
    if ($LASTEXITCODE -ne 0) { throw "Emulator command failed" }
    return ($output -join [Environment]::NewLine)
}
if ((Invoke-IslandDevice @('shell','getprop','ro.boot.qemu.avd_name')).Trim() -ne 'Island_AOSP35') { throw 'Unexpected device' }
if ((Invoke-IslandDevice @('shell','wm','size')) -notmatch '720x1560' -or
    (Invoke-IslandDevice @('shell','wm','density')) -notmatch '300') { throw 'Unexpected display' }
function Get-IslandWindow {
    return Invoke-IslandDevice @('shell','dumpsys','window')
}
function Get-IslandScreen {
    $null = Invoke-IslandDevice @('shell','uiautomator','dump','/sdcard/island-ui.xml')
    [xml]$ui = Invoke-IslandDevice @('exec-out','cat','/sdcard/island-ui.xml')
    $rows = foreach ($node in $ui.SelectNodes('//node[@package="app.island.plus"]')) {
        if ($node.text -or $node.'content-desc') { $node.text + $node.'content-desc' + $node.bounds }
    }
    return ($rows -join '|')
}
$base = Get-IslandScreen
if ($base -notmatch '演示选集' -or $base -notmatch '博客' -or $base -notmatch '推荐理由') { throw 'Expected first demo blog card' }
$initial = (Invoke-IslandDevice @('shell','cmd','connectivity','airplane-mode')).Trim()
if ($initial -notin 'enabled','disabled') { throw 'Unknown initial mode' }
try {
    # The loop checks OS transitions only. Never refresh an external site twenty times.
    if ($initial -eq 'disabled') { $null = Invoke-IslandDevice @('shell','cmd','connectivity','airplane-mode','enable') }
    Start-Sleep -Seconds 2
    if ((Invoke-IslandDevice @('shell','cmd','connectivity','airplane-mode')).Trim() -ne 'enabled') { throw 'Offline test requires airplane mode' }
    $base | Set-Content -LiteralPath $Report -Encoding utf8
    for ($i = 1; $i -le $Count; $i++) {
        $null = Invoke-IslandDevice @('shell','input','tap','265','865')
        Start-Sleep -Milliseconds 950
        $outside = Get-IslandWindow
        if ($outside -notmatch 'mCurrentFocus=.*webview' -or $outside -notmatch '孤岛返回伙伴') { throw "Missing viewer or overlay at $i" }
        $null = Invoke-IslandDevice @('shell','input','tap','653','680')
        Start-Sleep -Milliseconds 770
        $inside = Get-IslandWindow
        if ($inside -notmatch 'mCurrentFocus=.*app\.island\.plus.*MainActivity' -or $inside -match '孤岛返回伙伴') { throw "Missing return or retained overlay at $i" }
        if ((Get-IslandScreen) -ne $base) { throw "Visible card, text or bounds changed at $i" }
        $line = "$i PASS external viewer, overlay, return, dismissal and visible text/bounds"
        $line | Add-Content -LiteralPath $Report -Encoding utf8
        Write-Output $line
    }
} finally {
    if ($initial -eq 'disabled') { $null = Invoke-IslandDevice @('shell','cmd','connectivity','airplane-mode','disable') }
}

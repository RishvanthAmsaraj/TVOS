<#
TV OS: puts TV OS on an Android TV, Google TV or Fire TV over your home network, from Windows.
Easiest: double-click "Install (Windows).bat". To take it off again: "Remove (Windows).bat".

It installs the app and asks before each thing it sets up on the TV. It switches nothing off: the TV's own home screen stays.
What it uses: Google's own "adb" program. If this computer has none, it offers to fetch it from Google (dl.google.com).
  -Address 192.168.1.50   the TV's address, if you don't want to be asked       -Remove   take TV OS off
#>
param([string]$Address = '', [switch]$Remove, [switch]$Yes)
$ErrorActionPreference = 'Continue'; $ProgressPreference = 'SilentlyContinue'
$here = $PSScriptRoot; $pkg = 'dev.tvos.launcher'; $service = "$pkg/$pkg.PowerService"
$env:ANDROID_ADB_SERVER_PORT = '5047'      # its own connection program, so it never gets in the way of another one

function Say($t, $c = 'Gray') { Write-Host "  $t" -ForegroundColor $c }
function Ask($t) { if ($Yes) { return $true }; (Read-Host "  $t [y/n]") -match '^\s*y' }
function Adb { $o = & $script:adb @args 2>&1 | ForEach-Object { "$_" }; ($o -join "`n").Trim() }
function Tv($c) { Adb -s $script:tv shell $c }
function End($t, $c = 'Yellow') { Write-Host ''; Say $t $c; [void](Adb kill-server); Write-Host ''; if (-not $Yes) { [void](Read-Host '  Enter closes this window') }; exit }

Write-Host ''; Say $(if ($Remove) { 'TV OS: take it off a TV' } else { 'TV OS for Android TV, Google TV and Fire TV' }) 'White'; Write-Host ''

# --- Google's adb
$adb = @((Join-Path $here 'platform-tools\adb.exe'), "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe", (Get-Command adb.exe -ErrorAction SilentlyContinue).Source) | Where-Object { $_ -and (Test-Path $_) } | Select-Object -First 1
if (-not $adb) {
    Say 'This needs a small program from Google called adb, which this computer does not have yet.'
    if (-not (Ask 'Fetch it from Google now (about 7 MB, kept in this folder)?')) { End 'Nothing was changed.' }
    $zip = Join-Path $env:TEMP 'tvos-platform-tools.zip'
    try { [Net.ServicePointManager]::SecurityProtocol = 'Tls12'; Invoke-WebRequest 'https://dl.google.com/android/repository/platform-tools-latest-windows.zip' -OutFile $zip -UseBasicParsing; Expand-Archive $zip $here -Force; Remove-Item $zip }
    catch { End "That didn't work: $($_.Exception.Message)" 'Red' }
    $adb = Join-Path $here 'platform-tools\adb.exe'
}

# --- the TV
if (-not $Address) {
    Say 'On the TV, once:' 'White'
    Say '  1. Settings, System, About: press OK seven times on "Android TV OS build" (Fire TV: Settings, My Fire TV, About, on the name).'
    Say '  2. Go back one step, open Developer options, and switch on "USB debugging" (Fire TV: "ADB debugging").'
    Say '     Some TVs have "Wireless debugging" there instead: then switch that on and open it.'
    Say '  3. The TV''s address is in Settings, Network, on the network you are connected to. It looks like 192.168.1.50.'
    Write-Host ''
    $Address = (Read-Host '  The TV''s address').Trim()
}
if ($Address -notmatch '^[\w.\-]+(:\d+)?$') { End 'That does not look like an address.' }
if (-not $Yes -and (Ask 'Does the TV show "Pair device with pairing code"?')) {
    Say 'Choose it on the TV. It shows a code of six numbers and an address with a second number after a colon.'
    $at = (Read-Host '  That address (like 192.168.1.50:37123)').Trim(); $code = (Read-Host '  The code').Trim()
    Say (Adb pair $at $code)
    $Address = (Read-Host '  Now the address on the "Wireless debugging" page itself (like 192.168.1.50:41234)').Trim()
}
$tv = if ($Address -match ':') { $Address } else { "${Address}:5555" }
[void](Adb start-server); $r = Adb connect $tv
Say 'Look at the TV now: if it asks, tick "Always allow from this computer" and choose Allow.' 'White'
for ($i = 0; $i -lt 40; $i++) { $state = Adb -s $tv get-state; if ($state -eq 'device') { break }; if ($i % 5 -eq 4) { [void](Adb connect $tv) }; Start-Sleep 2 }
if ($state -ne 'device') { End "The TV did not answer ($r). Is it on, on the same network, and is debugging switched on?" 'Red' }
$sdk = [int](Tv 'getprop ro.build.version.sdk'); $name = Tv 'getprop ro.product.model'; $fire = (Tv 'pm list features') -match 'amazon.hardware.fire_tv'
Say "Connected: $name, Android $(Tv 'getprop ro.build.version.release')$(if ($fire) { ' (Fire TV)' })" 'Green'

if ($Remove) {
    if (-not (Ask "Take TV OS off $name? Its own home screen takes over again")) { End 'Nothing was changed.' }
    $r = Adb -s $tv uninstall $pkg; [void](Adb disconnect $tv)
    End $(if ($r -match 'Success') { 'TV OS is off the TV. Press Home on the remote.' } else { "The TV said: $r" }) $(if ($r -match 'Success') { 'Green' } else { 'Red' })
}
if ($sdk -lt 21) { End "TV OS needs Android 5 or newer; this one is older." 'Red' }

# --- the app (with its speed guide, where Android takes one: then it is compiled at once instead of some nights later)
$apk = Join-Path $here 'TV OS.apk'; if (-not (Test-Path $apk)) { $apk = Join-Path (Split-Path $here) 'TV OS.apk' }
if (-not (Test-Path $apk)) {
    Say 'The app itself, TV OS.apk, is not in this folder.'
    if (Ask 'Fetch it from the TV OS releases page now (about 15 MB)?') {
        try { Invoke-WebRequest 'https://github.com/RishvanthAmsaraj/tvos-launcher/releases/download/v1.1.0/TV%20OS.apk' -OutFile (Join-Path $here 'TV OS.apk') -UseBasicParsing; $apk = Join-Path $here 'TV OS.apk' } catch { End "That didn't work: $($_.Exception.Message). Download TV OS.apk from github.com/RishvanthAmsaraj/tvos-launcher/releases and put it in this folder." 'Red' }
    } else { End 'Download TV OS.apk from the releases page and put it in this folder, then run this again.' }
}
Say 'Installing...'
$apk = Join-Path $here 'TV OS.apk'; if (-not (Test-Path $apk)) { $apk = Join-Path (Split-Path $here) 'TV OS.apk' }
$tmp = Join-Path $env:TEMP 'tvos-install'; New-Item -ItemType Directory -Force $tmp | Out-Null
Copy-Item $apk "$tmp\tvos.apk" -Force; Copy-Item (Join-Path $here 'speed-guide.dm') "$tmp\tvos.dm" -Force
$r = if ($sdk -ge 28) { Adb -s $tv install-multiple -r "$tmp\tvos.apk" "$tmp\tvos.dm" } else { '' }
if ($r -notmatch 'Success') { $r = Adb -s $tv install -r "$tmp\tvos.apk" }
Remove-Item $tmp -Recurse -Force
if ($r -notmatch 'Success') { End "The TV would not install it: $r" 'Red' }
Say 'Installed.' 'Green'; Write-Host ''

if ($fire) { Say 'On a Fire TV, TV OS opens like any other app: Amazon keeps the Home button for its own home screen.' }
else {
    if (Ask 'Make TV OS the home screen? (The TV''s own stays, in TV OS settings and in the TV''s settings)') {
        $r = if ($sdk -ge 29) { Tv "cmd role add-role-holder --user 0 android.app.role.HOME $pkg" } elseif ($sdk -ge 24) { Tv "cmd package set-home-activity $pkg/.MainActivity" } else { 'ask' }
        if ($r -eq 'ask') { Say 'Press Home on the remote, choose TV OS, then Always.' } elseif ($r -match 'rror|xception') { Say "The TV said: $r" 'Yellow' } else { Say 'Done.' 'Green' }
    }
    Say 'Some TVs (Google TV above all) keep the Home button for themselves. TV OS can take it over with a helper of its own, listed under'
    Say 'Accessibility in the TV''s settings. The same helper lets holding Back say goodbye and turn the TV off. It cannot read the screen.'
    if (Ask 'Switch that helper on?') {
        $on = Tv 'settings get secure enabled_accessibility_services'; if ($on -eq 'null') { $on = '' }
        if ($on -notmatch [regex]::Escape($service)) { [void](Tv "settings put secure enabled_accessibility_services '$((@($on, $service) | Where-Object { $_ }) -join ':')'") }
        [void](Tv 'settings put secure accessibility_enabled 1'); Say 'Done.' 'Green'
    }
}
[void](Tv "am start -n $pkg/.MainActivity"); [void](Adb disconnect $tv)
End 'TV OS is on the TV. The welcome there lets you pick a look: the lake or the photo.' 'Green'

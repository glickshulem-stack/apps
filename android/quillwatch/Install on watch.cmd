<# : Quillsong Watch installer
@echo off
title Install Quillsong on your watch
powershell -NoProfile -ExecutionPolicy Bypass -Command "$f='%~f0'; iex ((Get-Content -LiteralPath $f -Raw))"
echo.
pause
exit /b
#>
# Puts the Quillsong app on a Wear OS watch over Wi-Fi. Safe to run again for every new version.
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
[Net.ServicePointManager]::SecurityProtocol = 'Tls12'
$home2 = Join-Path $env:LOCALAPPDATA 'QuillsongWatch'
New-Item -ItemType Directory -Force -Path $home2 | Out-Null
$adb = Join-Path $home2 'platform-tools\adb.exe'

function Say($t, $c = 'White') { Write-Host $t -ForegroundColor $c }
Say ''
Say '  QUILLSONG WATCH INSTALLER' 'Yellow'
Say ''

try {
  # 1. Google's small "adb" tool (once, about 10 MB)
  if (-not (Test-Path $adb)) {
    Say 'Getting the watch connection tool from Google (one time only)...'
    $zip = Join-Path $home2 'pt.zip'
    Invoke-WebRequest 'https://dl.google.com/android/repository/platform-tools-latest-windows.zip' -OutFile $zip
    Expand-Archive $zip -DestinationPath $home2 -Force
    Remove-Item $zip
  }

  # 2. The app: the newest quillwatch*.apk next to this file, else the newest version from GitHub
  $apk = Get-ChildItem -Path (Split-Path $f) -Filter 'quillwatch*.apk' -ErrorAction SilentlyContinue | Sort-Object LastWriteTime -Descending | Select-Object -First 1 -ExpandProperty FullName
  if ($apk) { Say ('Using ' + (Split-Path $apk -Leaf)) 'Green' }
  else {
    Say 'Downloading the newest Quillsong Watch app...'
    $rel = Invoke-RestMethod 'https://api.github.com/repos/glickshulem-stack/apps/releases?per_page=100' -Headers @{ 'User-Agent' = 'QuillsongWatchInstaller' }
    $r = $rel | Where-Object { $_.tag_name -like 'quillwatch-v*' } | Select-Object -First 1
    if (-not $r) { throw 'No Quillsong Watch version found on GitHub yet.' }
    $apk = Join-Path $home2 'quillwatch.apk'
    Invoke-WebRequest ($r.assets | Where-Object { $_.name -eq 'quillwatch.apk' }).browser_download_url -OutFile $apk
    Say ('Got version ' + $r.tag_name.Substring(12)) 'Green'
  }

  & $adb start-server *> $null
  $serial = $null
  # the watch's name in adb (it can show up twice: by address and by its Wi-Fi name; any one of them works)
  function Watch { (& $adb devices) -split "`n" | Where-Object { $_ -match '\tdevice' } | ForEach-Object { ($_ -split '\s+')[0] } | Select-Object -First 1 }

  # 3. Connect (pairing is needed only the first time)
  Start-Sleep -Seconds 2
  if (-not (Watch)) {
    Say ''
    Say 'ON YOUR WATCH (same Wi-Fi as this PC):' 'Yellow'
    Say '  Settings > Developer options > Wireless debugging > ON'
    Say '  (No Developer options? Settings > About watch > Software information,'
    Say '   tap "Software version" 5 times. Also turn ADB debugging ON.)'
    Say ''
    $paired = Read-Host 'Have you paired this PC with the watch before? (y/n)'
    if ($paired -notmatch '^y') {
      Say ''
      Say 'On the watch tap "Pair new device". It shows a code and an address.' 'Yellow'
      $addr = (Read-Host 'Type the address shown there (like 192.168.1.20:37000)').Trim()
      $code = (Read-Host 'Type the 6-digit pairing code').Trim()
      & $adb pair $addr $code
      Start-Sleep -Seconds 4
    }
    if (-not (Watch)) {
      Say ''
      Say 'Now look at the Wireless debugging screen itself (not the pairing one).' 'Yellow'
      $addr = (Read-Host 'Type the "IP address & port" shown there (like 192.168.1.20:41000)').Trim()
      & $adb connect $addr
      Start-Sleep -Seconds 2
      if ((& $adb devices) -match [regex]::Escape($addr) + '\s+device') { $serial = $addr }
    }
  }
  if (-not $serial) { $serial = Watch }
  if (-not $serial) { throw 'Could not reach the watch. Check both are on the same Wi-Fi and Wireless debugging is ON, then run me again.' }

  # 4. Install (keeps your place in books and the approval)
  Say ''
  Say 'Installing on the watch... (the watch may ask you to allow it: tap Allow)'
  $out = & $adb -s $serial install -r $apk 2>&1 | Out-String
  if ($out -notmatch 'Success') { throw ('The watch said: ' + $out.Trim()) }
  Say ''
  Say 'DONE! Quillsong is on your watch. Find it in the apps list.' 'Green'
  Say 'Tip: turn Wireless debugging OFF again to save battery.' 'Yellow'
} catch {
  Say ''
  Say ('Problem: ' + $_.Exception.Message) 'Red'
}

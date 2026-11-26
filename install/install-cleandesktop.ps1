# ============================================================================
#  CleanDesktop auf einem Fire TV installieren und einrichten (Windows-PC)
# ============================================================================
#  Doppelklick auf "install.bat" - oder in PowerShell:
#     .\install-cleandesktop.ps1                 (fragt nach der IP)
#     .\install-cleandesktop.ps1 192.168.178.50
#
#  Vorher am Fire TV:
#    Einstellungen > Mein Fire TV > Entwickleroptionen > ADB-Debugging: AN
#    (Entwickleroptionen fehlen? Einstellungen > Mein Fire TV > Info > 7x auf den Gerätenamen klicken)
#  Die IP steht unter: Einstellungen > Mein Fire TV > Info > Netzwerk
#
#  Was das Skript macht:
#    1. adb besorgen (falls nicht vorhanden: Googles offizielle "platform-tools" herunterladen)
#    2. mit dem Fire TV verbinden (am Fernseher einmal "Zulassen" bestätigen)
#    3. CleanDesktop installieren bzw. aktualisieren
#    4. Rechte geben, damit die Home-Taste zu CleanDesktop führt
# ============================================================================
param([string]$Ip, [switch]$NoPause)

$ErrorActionPreference = "Stop"
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$pkg  = "com.cleandesktop.launcher"
$svc  = "$pkg/com.darkhome.launcher.HomeWatcherService"

function Write-Step($t) { Write-Host ""; Write-Host "==> $t" -ForegroundColor Cyan }
function Fail($t) { Write-Host ""; Write-Host "FEHLER: $t" -ForegroundColor Red; if (-not $NoPause) { Read-Host "Enter zum Beenden" }; exit 1 }

# ---- APK finden ---------------------------------------------------------------
$apk = @("$here\CleanDesktop.apk", "$here\..\release\CleanDesktop.apk") | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $apk) { Fail "CleanDesktop.apk nicht gefunden. Lege sie neben dieses Skript oder in ..\release\." }

# ---- adb finden oder herunterladen -------------------------------------------
Write-Step "Suche adb"
$adb = $null
foreach ($c in @("$here\platform-tools\adb.exe", "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe")) {
    if (Test-Path $c) { $adb = $c; break }
}
if (-not $adb) {
    $cmd = Get-Command adb.exe -ErrorAction SilentlyContinue
    if ($cmd) { $adb = $cmd.Source }
}
if (-not $adb) {
    Write-Host "adb ist nicht installiert. Lade Googles offizielle Android platform-tools (ca. 7 MB) ..."
    $zip = "$here\platform-tools.zip"
    try {
        [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
        Invoke-WebRequest "https://dl.google.com/android/repository/platform-tools-latest-windows.zip" -OutFile $zip -UseBasicParsing
        Expand-Archive $zip -DestinationPath $here -Force
        Remove-Item $zip
    } catch { Fail "Download fehlgeschlagen: $($_.Exception.Message)" }
    $adb = "$here\platform-tools\adb.exe"
}
Write-Host "adb: $adb"

# ---- verbinden ---------------------------------------------------------------
if (-not $Ip) { $Ip = Read-Host "IP-Adresse des Fire TV (z. B. 192.168.178.50)" }
$dev = if ($Ip -like "*:*") { $Ip } else { "${Ip}:5555" }

Write-Step "Verbinde mit $dev"
& $adb connect $dev | Out-Host
Write-Host "Falls am Fernseher 'USB-Debugging zulassen?' erscheint: 'Immer zulassen' anhaken und OK." -ForegroundColor Yellow
$ok = $false
for ($i = 0; $i -lt 60; $i++) {
    $state = (& $adb devices) -match [regex]::Escape($dev)
    if ($state -match "\sdevice$") { $ok = $true; break }
    if (-not $state -or $state -match "offline") { & $adb connect $dev | Out-Null }
    Start-Sleep 3
}
if (-not $ok) { Fail "Keine Verbindung. Ist ADB-Debugging an, die IP richtig und der Fernseher eingeschaltet?" }

$sdk = [int](& $adb -s $dev shell getprop ro.build.version.sdk).Trim()
if ($sdk -lt 28) { Fail "Dieses Gerät hat Android-API $sdk. CleanDesktop braucht Fire OS 7 oder neuer (Android 9+)." }

# ---- installieren -------------------------------------------------------------
Write-Step "Installiere CleanDesktop"
& $adb -s $dev install -r $apk | Out-Host
if ($LASTEXITCODE -ne 0) { Fail "Installation fehlgeschlagen." }

# ---- Rechte und Home-Taste ---------------------------------------------------
Write-Step "Richte die Home-Taste ein"
& $adb -s $dev shell pm grant $pkg android.permission.WRITE_SECURE_SETTINGS   # Dienst selbst wieder einschalten
& $adb -s $dev shell pm grant $pkg android.permission.READ_LOGS               # Home-Taste sofort erkennen
& $adb -s $dev shell appops set $pkg GET_USAGE_STATS allow                    # Dock = zuletzt benutzte Apps
& $adb -s $dev shell settings put secure enabled_accessibility_services $svc
& $adb -s $dev shell settings put secure accessibility_enabled 1
& $adb -s $dev shell am start -n "$pkg/com.darkhome.launcher.HomeActivity" | Out-Null

Start-Sleep 6
$bound = (& $adb -s $dev shell dumpsys accessibility) -match "CleanDesktop"
Write-Host ""
if ($bound) {
    Write-Host "Fertig! CleanDesktop ist installiert und die Home-Taste führt jetzt dorthin." -ForegroundColor Green
} else {
    Write-Host "CleanDesktop ist installiert. Damit die Home-Taste greift, den Fire TV einmal neu starten" -ForegroundColor Yellow
    Write-Host "(Einstellungen > Mein Fire TV > Neu starten)." -ForegroundColor Yellow
}
if (-not $NoPause) { Read-Host "Enter zum Beenden" }

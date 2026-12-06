param(
    [switch]$CaptureMobile,
    [switch]$CaptureWatch,
    [string]$AndroidSdk = $env:ANDROID_HOME,
    [string]$WatchSerial = 'emulator-5580'
)
$ErrorActionPreference = 'Stop'
$storeRoot = Split-Path -Parent $PSScriptRoot
$repositoryRoot = (Resolve-Path -LiteralPath (Join-Path $storeRoot '../../..')).Path
function Assert-CommandSuccess([string]$step) {
    if ($LASTEXITCODE -ne 0) { throw "$step failed (exit $LASTEXITCODE)" }
}
if ($CaptureMobile) {
    Push-Location (Join-Path $repositoryRoot 'apps/mobile')
    try {
        flutter test test/store_screenshots_test.dart --no-pub --dart-define=STORE_SCREENSHOTS=true
        Assert-CommandSuccess 'Mobile screen capture'
    } finally { Pop-Location }
}
if ($CaptureWatch) {
    if (-not $AndroidSdk) { throw 'Set ANDROID_HOME or supply -AndroidSdk.' }
    $env:ANDROID_HOME = $AndroidSdk
    Push-Location (Join-Path $repositoryRoot 'apps/watch')
    try {
        & './gradlew.bat' :app:assembleDebug
        Assert-CommandSuccess 'Watch debug build'
    } finally { Pop-Location }
    python (Join-Path $PSScriptRoot 'capture_watch.py') --adb (Join-Path $AndroidSdk 'platform-tools/adb.exe') --serial $WatchSerial
    Assert-CommandSuccess 'Watch screen capture'
}
python (Join-Path $PSScriptRoot 'build_artwork.py')
Assert-CommandSuccess 'Artwork build and verification'

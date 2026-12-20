[CmdletBinding()]
param(
    [string]$Apk = (Join-Path $PSScriptRoot '..\Wallpaper-App.apk'),
    [string]$Sdk = $env:ANDROID_HOME,
    [string]$BuildTools = '35.0.0'
)

$ErrorActionPreference = 'Stop'
$apkFile = Get-Item -LiteralPath $Apk
if (-not $Sdk) {
    $props = Join-Path $PSScriptRoot '..\local.properties'
    if (Test-Path -LiteralPath $props) {
        $sdkLine = Get-Content -LiteralPath $props | Where-Object { $_ -match '^sdk\.dir=' } | Select-Object -First 1
        if ($sdkLine) { $Sdk = ($sdkLine -replace '^sdk\.dir=', '').Replace('\\','\').Replace('\:',':') }
    }
}
if (-not $Sdk) { throw 'Set ANDROID_HOME or pass -Sdk with the path to the Android SDK.' }
$tools = Join-Path $Sdk "build-tools\$BuildTools"
$signer = Join-Path $tools 'apksigner.bat'
$aligner = Join-Path $tools 'zipalign.exe'
$aapt = Join-Path $tools 'aapt2.exe'
& $signer verify --verbose $apkFile.FullName
if ($LASTEXITCODE -ne 0) { throw 'APK signature verification failed.' }
& $aligner -c -P 16 4 $apkFile.FullName
if ($LASTEXITCODE -ne 0) { throw 'APK alignment check failed.' }

$manifest = & $aapt dump badging $apkFile.FullName
if ($LASTEXITCODE -ne 0) { throw 'Could not read the packaged manifest.' }
if (-not ($manifest -match "^package: name='studio.offline.wallpaper'") -or
    -not ($manifest -match "^(minSdkVersion|sdkVersion):'29'") -or
    -not ($manifest -match "^targetSdkVersion:'36'")) {
    throw 'Unexpected application ID or SDK level.'
}
if ($manifest -match '^application-debuggable') { throw 'The optimized build must have debugging disabled.' }
$allowed = @(
    'android.permission.SET_WALLPAPER'
    'android.permission.FOREGROUND_SERVICE'
    'android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK'
    'android.permission.WAKE_LOCK'
    'android.permission.RECEIVE_BOOT_COMPLETED'
    'studio.offline.wallpaper.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION'
)
$permissions = foreach ($line in $manifest) {
    if ($line -match "^uses-permission[^:]*: name='([^']+)'") { $Matches[1] }
}
if ('android.permission.SET_WALLPAPER' -notin $permissions) { throw 'Missing wallpaper permissions.' }
foreach ($permission in $permissions) {
    if ($permission -notin $allowed) { throw "Review unexpected permission $permission" }
}
Add-Type -AssemblyName System.IO.Compression.FileSystem
$archive = [System.IO.Compression.ZipFile]::OpenRead($apkFile.FullName)
try {
    if ($archive.Entries.FullName -match '(^|/)fixture\.mp4$') { throw 'A test clip was packaged with the app.' }
} finally { $archive.Dispose() }

$manifest | Where-Object { $_ -match '^(package:|minSdkVersion:|sdkVersion:|targetSdkVersion:|uses-permission)' }
$hash = Get-FileHash -Algorithm SHA256 -LiteralPath $apkFile.FullName
Write-Output "Verified $($apkFile.FullName)"
Write-Output "$($apkFile.Length) bytes"
Write-Output "SHA-256 $($hash.Hash)"

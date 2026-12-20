[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidatePattern('^emulator-[0-9]+$')][string]$Serial,
    [Parameter(Mandatory)][ValidateNotNullOrEmpty()][string]$AvdName,
    [string]$Adb = 'adb',
    [ValidateRange(1, 40)][int]$Cycles = 3,
    [ValidateRange(31, 3600)][int]$FirstSleepSeconds = 40,
    [switch]$ExpectSilent
)

# Run only on a prepared, disposable Android emulator. The user has already
# assigned a looping video to Lock only. This script never selects a file,
# sets wallpaper, dismisses the keyguard or changes the volume.
$ErrorActionPreference = 'Stop'
function Invoke-LabCommand {
    $result = & $Adb -s $Serial @args
    if ($LASTEXITCODE -ne 0) { throw 'Emulator command failed' }
    return ($result -join [Environment]::NewLine).Trim()
}
function Assert-WakeDevice {
    $name = (Invoke-LabCommand emu avd name) -split '[\r\n]' | Select-Object -First 1
    if ($name -cne $AvdName -or (Invoke-LabCommand shell getprop ro.kernel.qemu) -ne '1' -or
        [int](Invoke-LabCommand shell getprop ro.build.version.sdk) -lt 34) {
        throw 'Select the named disposable Android 14+ emulator'
    }
}
function Read-Assignment {
    $info = Invoke-LabCommand shell 'dumpsys wallpaper | grep -e mWhich= -e mWallpaperComponent= | head -4'
    if ($info -notmatch 'id=\d+: mWhich=1' -or $info -notmatch 'id=\d+: mWhich=2' -or
        $info -notmatch 'mWhich=2[^\r\n]*[\r\n]+\s*mWallpaperComponent=.*studio\.offline\.wallpaper\.live\.WallpaperHost' -or
        ([regex]::Matches($info,'studio\.offline\.wallpaper\.live\.WallpaperHost')).Count -ne 1) {
        throw 'Apply a video to Lock only before running the check'
    }
    return $info
}
function Read-Engine {
    $report = Invoke-LabCommand shell 'dumpsys activity service studio.offline.wallpaper/.live.WallpaperHost | grep "preview=false" | head -1'
    if ($report -notmatch 'preview=false flags=2 videoFrames=(\d+) sessionAudio=(\w+)') {
        throw 'Expected a single real Lock engine'
    }
    return [pscustomobject]@{ Frames = [long]$Matches[1]; Audio = $Matches[2] }
}
function Read-MediaLevel {
    $report = Invoke-LabCommand shell 'dumpsys audio | grep -A 5 "^- STREAM_MUSIC:" | grep streamVolume | head -1'
    if ($report -notmatch 'streamVolume:(\d+)') { throw 'No media volume reading' }
    return [int]$Matches[1]
}
function Read-Playback {
    $id = Invoke-LabCommand shell pidof studio.offline.wallpaper
    if ($id -notmatch '^\d+$') { throw 'Wallpaper process missing' }
    $tracks = Invoke-LabCommand shell 'dumpsys audio | grep -F AudioPlaybackConfiguration | grep "state:started" || true'
    $services = Invoke-LabCommand shell 'dumpsys activity services studio.offline.wallpaper | grep -e SoundService -e isForeground || true'
    return [pscustomobject]@{
        Playing = $tracks -match "AudioTrack u/pid:\d+/$id state:started"
        Foreground = $services -match 'isForeground=true'
        Service = $services -match '\.live\.SoundService'
    }
}
function Assert-Idle {
    $engine = Read-Engine
    $out = Read-Playback
    if ($engine.Audio -ne 'NONE' -or $out.Playing -or $out.Service) {
        throw 'Wallpaper audio or its service remained active during sleep'
    }
}

Assert-WakeDevice
$before = Read-Assignment
$level = Read-MediaLevel
if ($level -le 0 -and !$ExpectSilent) { throw 'Audible test requires nonzero emulator media volume' }
for ($i=1; $i -le $Cycles; $i++) {
    Assert-WakeDevice
    $seconds = if ($i -eq 1) { $FirstSleepSeconds } else { 1 }
    Write-Output "Cycle $i of $Cycles. Screen off for at least $seconds s."
    Invoke-LabCommand shell input keyevent KEYCODE_SLEEP | Out-Null
    $clock = [Diagnostics.Stopwatch]::StartNew()
    try {
        Start-Sleep -Milliseconds 950
        Assert-Idle
        $left = $seconds * 1000 - $clock.ElapsedMilliseconds
        if ($left -gt 0) { Start-Sleep -Milliseconds $left }
        if ((Invoke-LabCommand shell 'dumpsys power | grep mWakefulness= | head -1') -notmatch 'Asleep|Dozing') {
            throw 'The emulator woke early'
        }
        Assert-Idle
    } finally {
        Assert-WakeDevice
        Invoke-LabCommand shell input keyevent KEYCODE_WAKEUP | Out-Null
    }
    $slept = [math]::Round($clock.Elapsed.TotalSeconds,1)
    $clock.Restart()
    $ok = $false
    do {
        Start-Sleep -Milliseconds 380
        $a = Read-Engine
        $out = Read-Playback
        $b = Read-Engine
        $playing = $out.Playing -and $out.Foreground -and $a.Audio -eq 'LOCK' -and $b.Audio -eq 'LOCK'
        $silent = !$out.Playing -and !$out.Service -and $a.Audio -eq 'NONE' -and $b.Audio -eq 'NONE'
        if ($ExpectSilent -and ($out.Playing -or $a.Audio -eq 'LOCK' -or $b.Audio -eq 'LOCK')) {
            throw 'Unexpected playback during a silent wake'
        }
        $ok = $b.Frames -gt $a.Frames -and $(if ($ExpectSilent) { $silent -and $clock.ElapsedMilliseconds -ge 2000 } else { $playing })
    } while (!$ok -and $clock.Elapsed.TotalSeconds -lt 10)
    if (!$ok) { throw "Cycle $i failed. Frames $($a.Frames) to $($b.Frames), audio $($b.Audio)." }
    $window = Invoke-LabCommand shell 'dumpsys window policy | grep -e showing= -e occluded= | head -2'
    if ($window -notmatch 'showing=true' -or $window -notmatch 'occluded=false') { throw 'Lock screen hidden' }
    if ((Read-Assignment) -ne $before -or (Read-MediaLevel) -ne $level) { throw 'Assignment or volume changed' }
    Write-Output "PASS after $slept s. Frames $($a.Frames) to $($b.Frames), audio $($b.Audio), volume $level."
}

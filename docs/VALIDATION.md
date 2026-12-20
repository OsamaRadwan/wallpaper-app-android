# Test record for Wallpaper App 0.1.6

[Build and installation](../README.md) · [Repeat the checks](#repeat-the-checks) · [Earlier emulator results](#earlier-tests-of-010)

## Current build

| Check | Result |
| --- | --- |
| Installable APK | 0.1.6 (7), 4,525,540 bytes. Optimized, locally test-signed, APK v2 signature, 16 KiB alignment. Android 10 and later, target API 36. |
| JVM | 47 passed without failures or skips, including five new tests for automatic Lock audio. |
| Lint | 0 errors. The 18 existing warnings concern dependency versions and an empty version-specific icon directory. |
| Permissions | The APK passed the existing allowlist. No internet, microphone, overlay or new permissions. No test clip is packaged in the app. |
| Android 15 | 16 tests passed in 60.852 seconds with no skips. |
| Android 10 | 16 tests passed in 48.323 seconds with no skips. On a fresh installation of the optimized APK, Settings and Wallpaper sound opened normally. The unsupported automatic Lock option stayed hidden. |

SHA-256 `CB1C697CFA80BAE167E66567D0759CC801CB967709617EF692A1DA4FBBAB03EA`

### Play on every wake

[Setup instructions](../README.md#play-sound-on-lock) · [Sound settings](screenshots/lock-wake.png) · [Emulator check](../tools/Check-LockWake.ps1)

The new option applies only to an explicitly selected, verified live Lock wallpaper on Android 14 and later. Enabling it authorizes a fresh playback session when the engine shows the Lock video. Screen off or unlock releases the automatic session. Nothing counts down between wakes. The original 30-second idle policy remains for manual controls. This new opt-in changes the manual-resume rule in section 10.3 of the original specification.

An upgrade preserves the old choices without opting anyone into automatic sound. The option follows an in-place video update. Replacing the live assignment gives the new wallpaper a different identity. Exporting or importing preferences strips both manual and automatic playback consent.

### Physical phone

On the HMD Skyline running Android 15, the installed APK matched the SHA-256 above. We upgraded the existing app, selected the quiet 1080p AVC and AAC clip through a temporary local provider and used Android’s **Lock screen** choice. The app’s volume was 12%. The phone’s media level stayed at 2. Turning on **Play on every wake** was the only sound action. There was no tile or manual resume between wakes.

| Wake | Time asleep | Evidence on the visible, secure Lock screen |
| --- | --- | --- |
| 1 | 33.9 seconds | The Lock video advanced from frame 1 to 12. Android reported a playing media session, active AVC and AAC decoders and a started, unmuted audio track. |
| 2 | 33.8 seconds | The Lock video advanced from frame 22 to 38. Android showed a fresh, unmuted audio track and another playing session with both decoders active. |

Before each wake and after the second sleep, the app had no active sound session, started audio track or foreground playback service. These checks read Android playback state. They do not measure acoustic output from the phone’s speaker.

Home kept the original static wallpaper and ID throughout. The original 2160 × 2640 Lock image was saved locally on the phone and restored after the two wakes. Repeated byte comparisons matched the original. The test helper, its private backup, the temporary clip, its URI grant and the test settings were removed. The updated app is installed with its initial settings. Neither wallpaper currently plays video or sound.

### Android 15 wake tests

The offline emulator used a 1080 × 1920 AVC clip with a 48 kHz AAC track. Android assigned the live wallpaper to Lock only. The display went to sleep with the video and audio decoders released. Wake checks sampled Android’s real wallpaper engine, frame counter, playback service and audio track. No microphone was used.

#### Upgrade and playback with the revised settings screen

| Scenario | Observation |
| --- | --- |
| Upgrade from 0.1.5 | A manual Lock session in 0.1.5 expired after 30 silent seconds. After 38 seconds asleep, the video moved silently. Updating in place to the packaged 0.1.6 kept both wallpaper IDs and the manual Lock preference. A wake after 34.7 seconds stayed silent. We then enabled **Play on every wake**. |
| PIN-protected Lock screen | The optimized APK matched the installable package byte for byte. Six wakes passed with the emulator locked. The first followed 156.5 seconds asleep. Frames advanced from 255 to 267 on that wake. The other five each confirmed motion and audio again. The media level stayed at 5. |
| Status in Settings | Confirmed that both Settings and the sound page display **Ready on every wake** with the feature enabled and the sound service stopped. Checked English and [Arabic](screenshots/lock-wake-ar.png). |
| Continuous playback | Kept the secure Lock screen visible with occasional Shift key events on the emulator. Over 48.2 seconds the same unmuted Android audio track stayed active at each sample. Video advanced from frame 626 to 1911. The playback service stopped on screen off. |

#### Additional tests during 0.1.6 development

The following results include development builds and the optimized build before the Settings summary was corrected.

| Scenario | Observation |
| --- | --- |
| Old timeout | With no service waiting, a wake after more than 36 seconds started a new playing media session. Another wake worked after 117 seconds. Android recorded a visible UID with no temporary exception. |
| Rapid wake and sleep | After fixing a frozen-frame issue, the development build passed 10 consecutive cycles. The first followed 41 seconds of sleep. All 10 had increasing frame counts, a started audio track and an unchanged media level. |
| Unlock | Eight more cycles each ended with unlock. Frames advanced in all eight. Four normal wakes had sound. Two quiet-hours wakes and two headphones-only wakes without headphones stayed silent. Unlock released the sound service every time. |
| User controls | Android’s media pause kept the next wake silent. The optional Quick Settings tile paused automatic sound and resumed it from the locked emulator. |
| Deep idle | Simulated unplugged power and forced Android’s deep idle mode for 70.2 seconds. Immediately before wake Android reported `IDLE` with no wallpaper audio or playback service. With forced idle released, waking started Lock audio and the frame counter went from 1868 to 1874. |
| Restart | The PIN-protected emulator reported `RUNNING_LOCKED` and no sound service at startup. After the first unlock, with the app still closed, wakes after 46.7 seconds and 1.9 seconds both played video and sound. |
| Quick wake from the editor | With preview sound already playing, the screen went off for less than one second. Android started a new audio track for Lock. Frames increased from 21 to 28 and unlocking ended playback. |
| Other music | A second local player kept its music track. The Lock video advanced from frame 76 to 82 without a wallpaper audio track or foreground playback service. |

The automatic path listens for a real, visible Lock video and checks the system wallpaper IDs. It skips competing media and calls, obeys quiet hours and headphones-only mode, and handles a denied start by leaving the video silent. Android can restrict [foreground service starts](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start) and [audio focus](https://developer.android.com/media/optimize/audio-focus). The app makes a single automatic request per wake. It does not use a boot receiver to start playback, keep a silent audio track running, hold a custom wake lock or change device volume.

## Earlier tests of 0.1.5

| Check | Result |
| --- | --- |
| APK | 0.1.5 (6), 4,509,160 bytes. Minimum API 29, target 36, locally test-signed, optimized, v2 signature and 16 KiB alignment. |
| JVM | 42 tests passed with no failures or skips. |
| Android 15 | 16 emulator tests passed in 58.129 seconds with no skips. |
| Android 10 | 16 emulator tests passed in 61.547 seconds with no skips. |
| Lint | 0 errors, 18 warnings. Seventeen concern dependency versions and one concerns an empty version-specific icon directory. |
| Privacy | The APK permission allowlist is unchanged. The tile requires Android’s system binding permission. No microphone, network, overlay or general notification permission was added. |

SHA-256 `4DBD85F5B335F6971865A0CAD28C8E2053A8A0E1AB75A60963F90740899A2697`

### Lock audio

[How to enable sound](../README.md#play-sound-on-lock) · [Optional Quick Settings control](../README.md#resume-from-quick-settings)

On a physical HMD Skyline running Android 15, the optimized APK matched the packaged file byte for byte. The Google system preview was silent. We applied the test clip to **Lock screen** only, opened **Wallpaper sound** in Studio, set app volume to 12%, then enabled **Lock screen sound**. The system media level remained at 2.

With the display off, the actual engine reported zero video frames and no audio. On wake the keyguard was showing and unobscured. The active engine reported `preview=false flags=2 sessionAudio=LOCK`. The frame count advanced from 1 to 8 to 35. Android reported a started media AudioTrack, a playing media session, a Qualcomm AVC video decoder and an AAC audio decoder. We ended the brief test by turning the display off.

Home retained its original static wallpaper ID 33 throughout. Lock changed from static ID 36 to live ID 37, then to static ID 38 on restoration. Multiple on-device comparisons verified that the restored 2160 × 2640 image matched the original byte for byte. The test grant, clip, helper, private backup and temporary data were removed. The app remained installed with sound off. No Quick Settings tile was added to the phone.

On an offline Android 15 emulator we applied a synthetic six-second 1080 × 1920 H.264 clip with a 48 kHz AAC track to Lock. Android retained the separate Home wallpaper. The clip had a quiet tone every two seconds.

| Check | Observation |
| --- | --- |
| Before Lock opt-in | The actual Lock engine advanced from 7 to 28 video frames with `sessionAudio=NONE`. No audio decoder ran. |
| Enable from Studio | Android reported `AudioTrack` started, media state `PLAYING`, an active foreground media service, one AAC decoder and one video decoder. The active Lock engine showed `preview=false flags=2 sessionAudio=LOCK`. |
| Screen off | Audio focus and the decoders were released. The sound session was still available for the brief interruption window. |
| Wake and unlock | A quick wake brought audio back. Unlocking hid the Lock engine and stopped playback. |
| Session expiry | After more than 30 seconds of inactivity, wake resumed video alone. The app did not restart the media service. |
| Quick Settings | Adding the optional **Lock sound** tile prompted for Android confirmation. A tap on the locked device resumed sound after expiry. The next tap stopped the session and left video running. |
| Volume and privacy | The emulator media level stayed at 5. The player tests also covered mute, pause, preview handling, audio focus loss, and zero gain on an unauthorized destination. |

A second Android 15 test used a PIN on a disposable emulator. With the keyguard both secure and visible, we tapped **Lock sound**. Android kept the device locked, the foreground audio track started, and the Lock frame counter advanced from 929 to 947. The device volume stayed at 5. The tile was tested only on the Android 15 emulator. Setup remained optional on the physical phone.

These checks use Android’s output state. They do not measure acoustic volume or fidelity. Lockscreen controls can vary by manufacturer and device policy. The app checks [wallpaper engine flags](https://developer.android.com/reference/android/service/wallpaper/WallpaperService.Engine#getWallpaperFlags()) alongside visibility, power and [keyguard state](https://developer.android.com/reference/android/app/KeyguardManager#isKeyguardLocked()). It uses a user-started [media playback service](https://developer.android.com/media/media3/session/background-playback) and requests [audio focus](https://developer.android.com/media/optimize/audio-focus) only for eligible playback. The 30-second timeout is an app policy. On compatible phones the user can explicitly add a [Quick Settings tile](https://developer.android.com/develop/ui/views/quicksettings-tiles).

## Earlier tests of 0.1.4

| Check | Result |
| --- | --- |
| Installable APK | Version 0.1.4 (5), 4,492,096 bytes. Android 10 or later, target API 36. |
| Package | `studio.offline.wallpaper`, optimized and locally test-signed. APK Signature Scheme v2, 16 KiB alignment, no internet permission and no bundled sample clip. |
| JVM | 35 tests passed without skips. Lock setup tests cover wrong screens, a changed Home, cancellation, a shared still, serialization, timeout and reboot. |
| Android 15 emulator | 16 tests passed in 80.259 seconds. No failures or skips. |
| Android 10 emulator | 16 tests passed in 47.684 seconds. No failures or skips. |
| Lint | 0 errors, 18 warnings. Seventeen cover dependency versions and one covers an empty version-specific icon directory. |
| Phone | HMD Skyline, Android 15. The installed file matched the APK below. |

SHA-256 `ACBA36E72B0421C1BA64E8FED421DC69DF42BB7F2E29501867E5260D64AC762A`

### Video on Lock only

The HMD Skyline’s standard live preview offered Home and the shared destination. Its separate **Live wallpapers** collection exposed **Lock screen**. The app opened the latter through **Open Live wallpapers**. We tested with a six-second synthetic AVC clip at 1080 × 1920 and 30 fps with no audio track.

| Stage on the Skyline | Home | Lock |
| --- | --- | --- |
| Starting state and canceled picker | Original static image, ID 33 | Original static image, ID 34 |
| Selected **Lock screen** | Same static image, ID 33 | Wallpaper App live service, ID 35 |
| Used **Update wallpaper** in Studio | Same static image, ID 33 | Same live service, ID 35 |
| Restored original Lock image | Same static image, ID 33 | Original image verified byte for byte, new ID 36 |

The system preview used the Qualcomm AVC decoder. After waking the phone, Android reported the keyguard visible and unobscured. The actual Lock engine reported `preview=false flags=2` and advanced from 0 to 18 frames while the preview stayed at 0. Once Lock was hidden again, the live count held at 30 and the decoder was released. The phone’s media volume stayed at 2. No app audio service ran. The clip itself had no audio track, so this run only establishes silent video playback.

The Lock backup stayed on the device in a temporary helper’s private storage. The helper could write only Lock and checked the original Home ID and active test component before restoring. The restored 2160 × 2640 file matched the original on repeated readback. We removed the temporary grant, test data, sample provider and backup after verification. The app opened on its original starter landscape. No personal wallpaper files were copied into this project.

Google’s wallpaper collection is opened using an explicit package-scoped link on Android 14 and newer when available. The app stages the selection for up to 30 minutes on the same boot. It checks the new Lock assignment and unchanged Home ID before accepting the video. The system picker still controls the destination. [Setup instructions](../README.md#play-a-video-on-lock-only).

On the offline Android 15 emulator, both previews were selected initially. Canceling preserved the previous two IDs. After deselecting Home, applying replaced only Lock. Updating from Studio kept both IDs unchanged. Updating the package while locked preserved that assignment and restored video playback after process restart. The active Lock engine counted 41 then 99 frames. On returning to Home it held at 237 frames and released the decoder.

To check motion without recording the screen, run `adb -s <device> shell dumpsys activity service studio.offline.wallpaper/.live.WallpaperHost` twice while Lock is visible. Look for `preview=false flags=2` with increasing `videoFrames`. The per-surface counter advances after a new video buffer is drawn and swapped. It excludes poster and resize redraws. Check the separate Home and Lock entries with `dumpsys wallpaper`. Device picker layouts and firmware can vary.

## Earlier tests of 0.1.3

| Check | Result |
| --- | --- |
| Installable APK | Version 0.1.3 (4), 4,492,064 bytes, minimum API 29, target API 36 |
| Package | `studio.offline.wallpaper`, optimized and locally test-signed, debugging off |
| Distribution checks | Verified APK Signature Scheme v2, 16 KiB alignment and the permission allowlist. The APK omits test media and internet access. |
| JVM tests | 30 passed, no failures or skips |
| Android 15 emulator | 15 passed in 54.782 seconds, no failures or skips. The three tests covering replacement, repair and media controls passed again in 8.856 seconds. |
| Android 10 emulator | 15 passed in 45.327 seconds, no failures or skips. The same three tests passed again in 4.668 seconds. |
| Android lint | 0 errors, 18 warnings in the working tree. Seventeen concern dependency versions and one concerns an empty version-specific icon directory. The archive contains files only. |
| HMD Skyline | Android 15, API 35, 1080 × 2400. The installed APK matched the file in the project byte for byte. |

SHA-256 `80D02E93E729519B467DD5913857A8B016365809ADD1FE6720BFBBDF06AE3B76`

The first 0.1.3 Android 15 run reported two failures. A system activity relaunch overlapped a simulated source repair following a wallpaper change. In the playback test, the media session began playing before Android finished assigning the media buttons to it. The revised tests keep catalog fixtures independent of activity events and check that Android routes media buttons to this app before sending Play/Pause. The installed APK remained unchanged during these test adjustments.

### Phone tests through 0.1.3

The Skyline ran the optimized 0.1.0 through 0.1.3 test builds. The test media came from a temporary local Android document provider containing synthetic clips and images. The two emulators ran the debug instrumentation suite in airplane mode with no active default network and host audio disabled. The phone kept its own network and system volume settings.

| Test | Observed result |
| --- | --- |
| Still images | Setting Home kept the original Lock image byte-identical. Setting a different Lock image left the newly selected Home image in place. A native video poster also replaced only Home and released the live service. |
| File selection | A folder with two clips and a folder with one visible image gave three items. Enabling nested folders added a second, distinct `reference.png`. Selecting the two clips again as individual files kept the total at four. A separate 4K clip raised it to five. |
| Live picker | The live picker offered Home or both screens. Choosing Home linked both screens. The app detected this and offered to restore a previous still that it had set. Cancel returned to the choices. Confirming restored the separate Lock image and kept the Home video selected in Studio. |
| Changing a video | Replacing a verified Home video in the app kept the Android wallpaper identifiers for both screens. No picker reopened. An unverified or different target still uses the system picker. |
| App upgrades | The first upgrade exposed a false “Changed outside the app” label. An update recovered the active video and its paused state from the same Android assignment. The tests also cover rejecting a different ID or destination. |
| Motion and power | The 1080 × 1920 AVC clip ran on the Qualcomm hardware decoder. A 4K clip displayed a poster with an explanation. Hiding or pausing the live video released the decoder in the observed samples. |
| Rotation | A 30-second ordered Home rotation changed video, then showed a 4K poster. After the app covered Home for several intervals, the next Home visit advanced once to a still image. With the preview cache cleared, Studio in 0.1.3 showed the correct poster after a still changed to a video and again after that video changed to another clip. The earlier test build had left the second preview empty. |
| Sound | One brief test used 10% app gain with system media volume at 2 of 15. Android reported an active, unmuted audio track, audio focus and a playing media session. Turning sound off ended the session. The new control explains why sound cannot start on a paused video. |

On an intermediate optimized build, one pair of memory samples measured 64,470 KiB total PSS while a test video played on Home and 52,269 KiB after the app covered it. These are snapshots. They do not establish a memory ceiling or a battery-use estimate.

### Phone cleanup

Both original 2160 × 2640 images matched their on-device backups byte for byte after restoration. The two screens remained separate. Reopening Wallpaper App detected both external changes. The app left the originals in place and released the live engine. After clearing the fresh installation’s test data, a second comparison also matched. The temporary document provider and its backups were then removed. The original wallpaper files stayed on the phone. The app reopened to the default Studio preview with sound off.

The temporary helper could compare the two original files locally during this test. The distributed app has no permission to read arbitrary existing wallpapers. Its normal **Restore previous Lock image** command requires a still previously applied through this app and an accessible source.

### Coverage limits

The test verified Android audio output state without listening to the speaker. Headphone routing, prolonged power and thermal behavior, timing under Doze, physical screen-off and reboot before first unlock still need device testing. The full instrumentation suite changes system wallpaper and settings, so run it only on a disposable emulator. The [acceptance checklist](../Offline_Wallpaper_App_Requirements_and_Implementation.md#21-acceptance-scenarios) covers additional release checks.

## Earlier tests of 0.1.0

The measurements, APK hash and screenshots below describe 0.1.0. The instructions for repeating the tests apply to the current project.

The table below identifies the packaged APK and the final automated runs. Manual observations were collected across development builds of 0.1.0. The final optimized APK was installed and opened on both emulator versions. It completed the Android 10 native rotation and Android 15 mixed video and poster tests. Screenshots and memory samples describe the individual runs shown.

## Build and automated checks

| Check | Result |
| --- | --- |
| Optimized test APK | 4,475,680 bytes, version 0.1.0, minimum API 29, target API 36 |
| Signing | Verified with Android Build Tools 35.0.0, APK Signature Scheme v2, local test certificate |
| Alignment | Passed `zipalign -c -P 16 4` |
| Manifest | Wallpaper, media foreground service, WorkManager wake/boot and app-private receiver permissions only |
| Android Lint | 0 errors, 18 warnings. Seventeen dependency version notices and one unused version qualifier on an empty icon directory in the local working tree. |
| JVM | 26 tests passed |
| Android 15 | 12 instrumentation tests passed in 64.012 seconds with the full lab argument |
| Android 10 | 12 instrumentation tests passed in 41.770 seconds with the full lab argument |
| Android 10 optimized APK | Installed over the debug build. Four existing items loaded. Applying a video poster created a native Home image that survived a force-stop and relaunch. Android reported no running app services. |

SHA-256 `A96119520D8D043AC7EA4F90DD8EE59528FEFF89B3ABF099CF7C29A702B02A2E`

Two Android 10 `dumpsys meminfo` samples after cold reopening the optimized app on the selected AVC poster reported 34,601 and 30,222 KiB total PSS. The emulator reported zero for graphics in the first sample. These snapshots do not measure physical GPU allocations or establish a power or memory threshold.

The Android 10 test device had no eligible hardware AVC decoder. Selecting **Use still frame** applied the video poster as a native image. The launcher still showed it while the application was force-stopped. On reopening, the app identified the selection as **Still frame · Fixed**.

| Fallback choice | Home after force-stop | Reopened studio |
| --- | --- | --- |
| ![Use still frame](screenshots/poster-choice.png) | ![Native poster on Home](screenshots/poster-home.png) | ![Saved fixed selection](screenshots/poster-retained.png) |

### Portable source check

Extracting the project archive into a new directory and running `testDebugUnitTest assembleDebug assembleDebugAndroidTest` succeeded without `local.properties` or a build-output junction. The check used JDK 21, a local SDK and cached Gradle dependencies in offline mode. All 70 Gradle tasks ran, the 26 JVM tests passed and both debug APKs were produced. A first build on a different computer still needs an appropriate SDK and dependencies.

## Scope

The test device was a disposable Android 10 emulator, API 29, x86, build `QSR1.210820.001/7663313`, with a 720 × 1560 display at 300 dpi. Testing used local fixtures, airplane mode, no active default network and no host audio. No personal phone, account or user photos were involved.

The media set included the six built-in illustrations, two different PNGs with the same display name, and a three-second 320 × 480 AVC test pattern at 24 fps with an AAC track. The video belongs to `androidTest` and is packaged only in the separate instrumentation APK. The installable `Wallpaper-App.apk` excludes the fixture.

The second device was a fresh [Android 15 emulator](screenshots/android-15.png), API 35, x86_64, build `AE3A.240806.036/12592187` at 720 × 1560 and 300 dpi. Wi-Fi and mobile data were disabled and Android reported no default network. The optimized app ran on this emulator with its normal decoder policy.

### Android 15 video and audio observation

The screen showed different frames of the test clip several seconds apart. Android reported one `c2.goldfish.h264.decoder` instance. Enabling sound added one AAC decoder, audio focus and a foreground media session with two notification actions. Android's audio service reported an unmuted 44.1 kHz AudioTrack in the started state. The system music volume stayed at 5 of 15. The emulator ran without host audio, so listening quality and physical speaker output remain unverified.

The test put the emulator to sleep during playback. One second later, the media resource manager listed no active decoders for the app. Android recorded audio focus release. After the idle timeout, the sound service was absent and the live wallpaper host remained bound. This observation covers screen-off in the emulator. AOD and sub-second timing targets still need physical testing.

A single process sample during the 320 × 480 video preview with sound reported 56,669 KiB total PSS. A sample after screen-off and sound-session teardown reported 51,222 KiB. Both came from the optimized development build on the API 35 emulator. They are snapshots of the whole process.

### Cold boot and screen-off limitations

After an Android 15 emulator reboot, Android retained separate Home and Lock IDs 15 and 16. The launcher initially showed a plain background. Once the local video loaded, only the H.264 decoder was active. The [restored wallpaper](screenshots/reboot.png) had no sound service or AAC decoder. This test used an unlocked emulator. It cannot establish media access before a secure first unlock.

In a separate sleep test during heavy host build activity, the one-second check still listed H.264. The follow-up check about six seconds later found the emulator asleep with no decoder. This observation includes Android event delivery, emulator load and command latency. The 250 ms audio and 500 ms video shutdown targets remain unverified.

### Full HD and 4K

The Android 15 system picker granted access to two additional locally generated AVC files in one selection. The six-second 1080 × 1920 clip at 30 fps carried 44.1 kHz mono AAC. The one-second 3840 × 2160 clip at 24 fps had no audio. Both appeared in the existing collection. The 4K preview explained the motion limit, offered a still and had no active decoder after the poster loaded.

The optimized APK retained those media grants across installation. Applying the 1080p clip to Home and restoring a separate Lock image left one active H.264 decoder on the launcher. At an app volume of 40%, Android reported a started, unmuted audio track. Pressing the combined play/pause button removed the AAC decoder and published **Paused** while the picture kept moving. A second press restored AAC and **Playing**. The system music volume stayed at 5 of 15 throughout. Total process PSS across these three checks was 55,706, 57,831 and 57,423 KiB.

In three sleep/wake cycles, the one-second sleep samples had no audio or video decoder. Each wake sample showed one H.264 and one AAC instance. Total PSS at those wake samples was 56,709, 60,496 and 56,868 KiB. After 33 seconds of uninterrupted sleep the foreground sound service was gone and total PSS was 53,015 KiB. A later unlock resumed H.264 alone. This short test cannot establish sustained battery use, output latency or long-run memory behavior.

| Two new selections | Oversized video | Playing on Home | After audio resumed |
| --- | --- | --- | --- |
| ![Three separate clips in the collection](screenshots/three-clips.png) | ![Poster above the motion limit](screenshots/large-poster.png) | ![Full HD clip on the launcher](screenshots/playing.png) | ![The next frame after resuming](screenshots/resumed.png) |

### Rotation between video and poster

On the optimized Android 15 build, setting the three clips in date-added order at 30 seconds each and choosing Both produced one live assignment. Snapshots taken during playback showed one H.264 decoder for each moving clip, none for the over-limit poster and one after wrapping to the first clip. No audio session started. The times below identify samples during the cycle.

| 08:11:53 · small video | 08:12:13 · 4K poster | 08:12:40 · full HD | 08:13:11 · wrap |
| --- | --- | --- | --- |
| ![First clip](screenshots/mix-clip.png) | ![4K poster](screenshots/mix-poster.png) | ![Full HD clip](screenshots/mix-full.png) | ![Back to first clip](screenshots/mix-repeat.png) |

### Native background rotation

The Android 10 test selected **In order**, **Images** and **15 min** for Home. Android first reported Home ID 25 and Lock ID 22. A stale job from an earlier assignment was still in the scheduler. On installing and launching the updated build during the interval, WorkManager marked the stale request canceled, preserved the current work UUID and kept the original due time. No foreground wallpaper service ran between native writes.

At 10:14:58 the lab ended the background app process with `am kill`. Android retained the active job. At 10:18:39.850 the system started a new process for WorkManager. The worker reported success at 10:18:40.066. The launcher changed from Sunlit peaks to Tidal blue. Home advanced once to ID 26, and Lock stayed at ID 22. Studio showed Tidal blue and the next approximate change at 10:33. Pausing removed the scheduled job and the pause survived a force-stop and relaunch. Resuming created one new job about 15 minutes out. Actual scheduling can vary with device power restrictions.

| Initial Home | App update | Next Home | Reopened app |
| --- | --- | --- | --- |
| ![First image at 10:03](screenshots/m15-sunrise.png) | ![Original time preserved at 10:09](screenshots/m15-updated.png) | ![Tidal blue at 10:18](screenshots/m15-after.png) | ![Tidal blue in Studio](screenshots/stored-tidal.png) |

[Pause persisted on relaunch](screenshots/pause-return.png) · [Scheduling resumed](screenshots/m15-resume.png)

## Evidence by feature

| Scenarios | Evidence | Remaining coverage |
| --- | --- | --- |
| A01–A04, A31 | Applied a native Home image, applied a different Lock image and checked Android’s IDs. Replacing Home externally stopped further writes to that destination. Canceling the live picker kept the previous assignment. Accepted live Home and observed successive pictures on the launcher. | The API 29 picker offered Home or Home and Lock. Lock-only live support and manufacturer-specific combinations need physical tests. |
| A05–A08, A28 | The first folder returned two entries. Enabling recursion added a third. Adding another clip and refreshing brought the total to four. Adding the nested folder and two overlapping file grants left four unique entries. Both different files named `reference.png` remained. A partial index retained earlier items. The five-file failure limit paused further changes until explicit continuation. | Test removable storage, a slow provider, grant revocation and cancellation during a long provider query. |
| A09–A11, A24, A29–A30, A34 | Unit tests exercise shuffle beyond the 100-entry history, membership changes, pins and pauses, forward/back navigation, visible timing, overdue changes, DST and overnight profiles. The library and four saved grants survived an emulator reboot. | Verify long Doze delays, state before first unlock, process death during commit and clock jumps on a phone. |
| A12–A18, A23 | The app detected the emulator's lack of a hardware AVC decoder, explained it and showed a poster. A separate instrumented test injected Android’s available decoder for a local clip. It read changing pixels from the EGL surface, switched preview and applied owners, checked segment bounds and gain, muted and resumed, and simulated competing audio focus. System media volume stayed unchanged. | Check hardware decoding, actual speaker and headphone output, media controls and sustained playback on real devices. |
| A19–A22, A26 | Tests cover the visibility and battery gates, hysteresis, a 30-second idle session shutdown, focus loss, unmuting and decoder release. A stored sound preference alone does not create a session. | Measure physical screen-off and AOD behavior, power use, headset removal and event latency. |
| A25 | Native rotation completed a 15-minute interval with an app update and a background process kill. The intended destination changed once. Pausing removed the job and resuming re-enqueued it. | Check delays under prolonged Doze and manufacturer background restrictions. |
| A27, A32–A33 | Checked sampling bounds, image placement, cache clearing with an import present, invalid backup rejection and draft-only restore. Exported a settings JSON using the Android picker. Imported it with missing grants and disabled schedules. | Stress several media formats, full disk, large collections and transfers between devices. |
| A35–A38 | Opened the app offline, used Android’s document picker, previewed stills, rotated live artwork, exported and imported settings, and switched languages. Inspected Arabic portrait and landscape layouts and enlarged text. | Complete accessibility review with TalkBack, repeated leak measurements and long power trials. |

One early Android 10 run ended when the emulator kernel reported a fault in `goldfish_sync_run_hostcmd`. That incomplete run was discarded. The rerun completed without a reboot. During the sound test, Android reported a foreground media session with two notification controls. The idle session ended after 30 seconds.

### Linked destinations

On the Android 15 emulator the picker offered Home or both screens. Choosing Home resulted in a live assignment with Android flags `3`, covering both screens. The app reported the link, retained the prior still and offered recovery. After explicit confirmation in the optimized build, the live Home kept wallpaper ID 15 with flags `1`, and the Lock image received a separate ID of 16 with flags `2`. This recovery can reuse an accessible still previously set through the app. It cannot recover arbitrary third-party Lock content.

| System choices | After applying | Confirming recovery |
| --- | --- | --- |
| ![Destinations offered by the system](screenshots/destinations.png) | ![Warning that Android linked Home and Lock](screenshots/linked.png) | ![Reviewing the prior Lock image](screenshots/restore-lock.png) |

### Power and audio checks

In a forced Android 15 emulator battery test at 80%, 19%, 22%, 25%, 26% and 19%, the H.264 decoder was present only at 80% and 26%. The test restored the emulated battery to its normal state. A separate System UI error surfaced during simulated battery changes. Its crash log identified the system's low-power warning handler and missing `com.google.android.flipendo.api` provider. Repeat this check on physical hardware before relying on its timing.

| Video on Android 15 | Poster on Android 10 | Sound controls |
| --- | --- | --- |
| ![Playing video on Android 15](screenshots/video.png) | ![Still poster fallback](screenshots/poster.png) | ![Active session and independent volume](screenshots/audio.png) |

### Screens captured during testing

| Selection | Editing | Android picker |
| --- | --- | --- |
| ![Offline folder and four unique files](screenshots/library.png) | ![Placement controls](screenshots/edit.png) | ![Android live preview](screenshots/system-preview.png) |

| Recursive folder | Backup preview | Settings |
| --- | --- | --- |
| ![Three indexed items](screenshots/folder.png) | ![Imported collections and preferences option](screenshots/restore.png) | ![Language and motion settings](screenshots/settings.png) |

The following launcher frames were captured 34 seconds apart during 30-second shuffle on the API 29 emulator.

| 09:09:52 | 09:10:26 |
| --- | --- |
| ![Eclipse on Home](screenshots/home-eclipse.png) | ![Sunlit peaks on Home](screenshots/home-peaks.png) |

## Repeat the checks

From the project root, use the Android SDK and Gradle versions in the [build guide](../README.md#build).

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest
.\gradlew.bat -PwallpaperTestSigning=true :app:packageTestApk
.\tools\Check-Apk.ps1
```

Run the device suite only on a disposable emulator. It creates test data, changes preferences, replaces system wallpapers and exercises Android audio focus. Specify the emulator serial explicitly. Replace the example serial with the dedicated test device. For the local output override used here, replace `app\build` with `.local-output\app` in the two install paths.

```powershell
$serial = 'emulator-5584'
if ($serial -notmatch '^emulator-\d+$' -or (adb -s $serial shell getprop ro.kernel.qemu) -ne '1') {
    throw 'Select a disposable Android emulator.'
}
adb -s $serial emu avd name
adb -s $serial install -r -t 'app\build\outputs\apk\debug\app-debug.apk'
adb -s $serial install -r -t 'app\build\outputs\apk\androidTest\debug\app-debug-androidTest.apk'
adb -s $serial shell am instrument -w -e wallpaperLab yes studio.offline.wallpaper.test/androidx.test.runner.AndroidJUnitRunner
```

The system-writing and audio tests require both the explicit lab argument and recognized emulator hardware. On 0.1.6, look for `OK (16 tests)` and verify that the run skipped no tests. A successful process exit alone cannot establish success.

### Repeat the wake test

Prepare a disposable Android 14 or newer emulator with a working Lock screen, hardware AVC decoding and an audible media setting. Apply a looping local video with an audio track to Lock only, enable **Play on every wake**, and return to Home. Substitute the emulator serial and AVD name below. Run this separately from the device suite, which changes the wallpaper.

```powershell
.\tools\Check-LockWake.ps1 -Serial 'emulator-5584' -AvdName 'WallpaperLab35' -FirstSleepSeconds 45 -Cycles 5
```

The check requires a visible, unobscured keyguard, advancing video frames, a started audio track, a foreground playback service on wake, no audio service in sleep, stable wallpaper assignments and unchanged media volume. To verify a silent policy, turn on quiet hours for the current time and run the same command with `-ExpectSilent`. The test leaves the virtual phone on the Lock screen.

## Release boundaries

Before a public release, use a separate private signing identity and test Android behavior boundaries including API 30, 34, 35, 36 and 37 where available. Cover at least two physical manufacturers. Check thermal restrictions, interruptions by other players, Bluetooth routing, missing SD cards, background delays, device restart and first unlock. Profile the same 1080p30 fixture under consistent brightness and refresh settings. Compare native still, live still and visible video against screen-off and hidden operation. App-level memory caps do not include all graphics and codec allocations.

The optional Lock sound tile is included on Android 14 and later. Rotation tiles, widgets, crossfades, animated image playback and launcher parallax are outside this build.

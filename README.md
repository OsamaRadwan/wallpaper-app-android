# Wallpaper App

Android 10 and later · English and العربية · Version 0.1.6

A local wallpaper studio for photos, videos, gradients and rotating collections. Six original landscapes are ready to use on first launch. The app works in airplane mode without an account.

[Build the APK](#build) · [دليل الاستخدام](docs/AR.md) · [Test results](docs/VALIDATION.md) · [Original requirements](Offline_Wallpaper_App_Requirements_and_Implementation.md)

| Studio | Rotation | Arabic |
| --- | --- | --- |
| ![Studio with Sunlit peaks selected](docs/screenshots/studio.png) | ![Shuffle and media policy](docs/screenshots/rotation.png) | ![Right-to-left Studio](docs/screenshots/arabic.png) |

## Try it

From a Git checkout, [build the test APK](#build). If you have the separately packaged `Wallpaper-App.zip`, extract it and use the included `Wallpaper-App.apk`. Copy the APK to an Android 10 or newer device, open it from Files and review Android’s installation prompt. The original media stays on the device.

1. Open **Studio** and select a landscape. Choose **Home**, **Lock** or **Both**, then **Set wallpaper**. Applying replaces the current wallpaper on the chosen screen. Android can adjust the crop.
2. Tap **Add** to select individual files, follow a folder, import a private copy or create a color. Repeat **Add folder** to combine folders in one collection. **Library → folder icon** controls refresh, recursion, filters and reconnection.
3. Open **Edit** to zoom, position, mirror, rotate or dim the image. Turn the device to edit placement for the other orientation. For video, choose a loop segment and a poster. Closing the preview discards pending edits.
4. Under **Rotation**, choose shuffle or ordered changes. Image-only rotation at 15 minutes or longer uses Android background scheduling and can run late. Shorter intervals and collections that allow video use live wallpaper. Android decides which destinations its picker offers.
5. For a video with an audio track, open **Wallpaper sound** in Studio or Settings. Enable sound for the screen you want, then show that screen. Pausing rotation, pausing video and muting audio are separate controls.
6. Under **Settings → Backup and diagnostics**, export a local settings file. It contains source references and collection names. Keep it private. Media files are excluded. Import creates drafts with inactive schedules. Reconnect files and folders through the system picker.

## Play a video on Lock only

On the HMD Skyline, use the **Live wallpapers** collection in Google’s **Wallpaper & style**. The app opens it directly when the phone supports this shortcut.

1. In **Studio**, tap **Select media**, pick a local video and choose **Lock**. On small screens, find **Select media** under **Add**.
2. Tap **Set wallpaper → Open Live wallpapers**. Select the **Wallpaper App** tile to preview your video.
3. Tap **Set wallpaper** in Android and choose **Lock screen**. If Android shows two selected previews, deselect **Home screen**, check that only **Lock screen** remains selected, then confirm. **Cancel** if you cannot select Lock by itself.
4. Reopen Wallpaper App if Android returns to Home. The app checks that Android assigned the video to Lock and that the Home wallpaper ID stayed the same. To change the clip later, select another video for **Lock** and use **Set wallpaper → Update wallpaper**.

The first setup replaces the current Lock wallpaper. Keep your original image if you want to switch back. If the shortcut is unavailable, check Android’s picker for **Lock screen**. A still frame is also available from the app. The live destination choices depend on the device.

## Play sound on Lock

1. [Apply a video to Lock](#play-a-video-on-lock-only) with an audio track. An MP4 with H.264 video and AAC audio works well on the tested phone.
2. In **Studio**, tap **Wallpaper sound** under **Set wallpaper**. You can also reach it from **Settings**.
3. Adjust **Wallpaper volume**, then turn on **Play on every wake**. This also enables **Lock screen sound**. Home audio has its own switch. All sound options start off.
4. Lock the phone and wake it whenever you like. The app starts a new session when the Lock video is visible. Turning the screen off or unlocking ends that session. The next wake works even after a long sleep.

The phone’s screen timeout stays the same. After restarting the phone, unlock it once. Future wakes can then play sound without reopening Wallpaper App.

The choice applies to the current live wallpaper. **Update wallpaper** keeps it when you change a clip in place. If you replace the wallpaper in Android, enable the option again for the new assignment. Wake sound skips calls and other active media. **Mute** or **Stop** pauses future wakes. Tap **Resume on every wake** to turn it back on. Quiet hours, headphones-only mode, battery limits and per-video settings still apply.

For occasional playback, use **Lock screen sound** with **Play on every wake** off. Manual sessions expire after 30 silent seconds. Tap **Resume sound** for another session. If Android blocks an automatic start, the app keeps the video playing silently and offers this manual control.

### Resume from Quick Settings

On supported phones, scroll down in **Wallpaper sound** and choose **Add Lock sound tile**. Confirm in Android. Swipe down to Quick Settings and tap **Lock sound**. Close the panel to see the video. In automatic mode the tile pauses or resumes future wakes. In manual mode it starts or stops one session. The tile is optional.

Anyone who can open Quick Settings on your locked phone can use this control to play the Lock video’s audio. To disable it, switch off **Allow Lock sound tile**. If your device limits Quick Settings while locked, use **Resume sound** inside the app.

| Wallpaper sound | Quick Settings during playback |
| --- | --- |
| ![Play on every wake and app volume](docs/screenshots/lock-wake.png) | ![Lock sound tile in the Android 15 emulator](docs/screenshots/lock-tile.png) |

## Device limits

- On Android 14 and newer, open **Set wallpaper → Update wallpaper** to change a live wallpaper on the same screen when the app can verify the current assignment. This keeps the other screen as it is. A new destination still opens Android’s picker.
- If Android omits the requested live destination, cancel the picker and choose **Use still frame** or **Use fixed image**. Confirm the destination in Android when the app cannot verify it.
- On the tested HMD Skyline the standard live preview offered **Home** and **Home and Lock**. Choosing **Home** linked both screens. To keep a particular Lock image when setting a Home video, have its original file available and set it through this app first. If Android links the screens, choose **Restore previous Lock image** and confirm the image. For a Lock video, follow [Play a video on Lock only](#play-a-video-on-lock-only).
- Video motion requires an eligible hardware decoder. Balanced mode allows up to 1080p at 30 fps, and Eco allows up to 720p at 30 fps. An unsupported clip can display its poster. Reduce motion, low battery and thermal limits can also suspend video.
- Lock audio needs Android 14 or newer, a verified live wallpaper and a visible Lock screen. Wallpaper volume defaults to 25%. The phone’s media volume, per-video mute, quiet hours, headphones-only setting and battery limits still apply. Losing audio focus or disconnecting headphones ends the session. Resume a paused video before enabling sound. Preview audio has its own opt-in.
- On Android 10–13 the app keeps shared Home and Lock video silent when it cannot verify the visible destination. For sound, try a separate Home video and Lock image. **Headphones only** stays silent on Android 10–12 and whenever the app cannot confirm a private output route.
- The app requests local results from Android’s picker. A third-party document provider can use its own network connection. For dependable offline use, select downloaded files or use **Keep an offline copy**. Clear cache preserves these copies. Removing the final private copy requires confirmation.
- This is a test build signed with a local Android debug certificate. It uses the same application ID as a development build. Back up configuration and keep original files before removing the app. Production distribution requires a private release signing key.

## Build

Open this folder in Android Studio or use the Gradle wrapper with JDK 17 or 21. Install Android SDK Platform 36 and Build Tools 35.0.0. Point `ANDROID_HOME` or `sdk.dir` in `local.properties` at the SDK. The first Gradle sync needs the dependencies in the local cache or a development connection.

```powershell
.\gradlew.bat assembleDebug testDebugUnitTest lintDebug
.\gradlew.bat -PwallpaperTestSigning=true :app:packageTestApk
.\tools\Check-Apk.ps1
```

The second command writes `Wallpaper-App.apk` at the project root. The normal `assembleRelease` task leaves signing to the publisher. The PowerShell check validates signing, alignment, the package name, SDK levels, permissions and exclusion of the test clip. Use `./gradlew` in a Unix shell.

The pinned build uses Gradle 8.11.1, Android Gradle Plugin 8.9.1, Kotlin 2.1.20, Compose, Media3, Room, DataStore and WorkManager. Leave `wallpaper.output` unset to use the standard build directories. To relocate build outputs, set this optional property in `local.properties`.

## Project map

| Area | Responsibility |
| --- | --- |
| [domain](app/src/main/kotlin/studio/offline/wallpaper/domain) | Selection, history, shuffle cycles, playback gates, clocks and profiles |
| [data](app/src/main/kotlin/studio/offline/wallpaper/data) | Room catalog, DataStore, Android document grants, image sampling, generated artwork, cache and JSON import |
| [Controller](app/src/main/kotlin/studio/offline/wallpaper/Controller.kt) | Pending and committed assignments, native writes, wallpaper ownership and rotation |
| [live](app/src/main/kotlin/studio/offline/wallpaper/live) | Wallpaper engines, EGL composition, a single shared decoder lease, Media3 and the sound service |
| [ui](app/src/main/kotlin/studio/offline/wallpaper/ui) | English and Arabic screens, system pickers and editing |
| [Unit tests](app/src/test) and [Android tests](app/src/androidTest) | Repeatable logic, storage, rendering, audio and device checks |

The original Markdown file is preserved as the design specification. The [validation record](docs/VALIDATION.md) distinguishes tested paths from work that still requires physical devices.

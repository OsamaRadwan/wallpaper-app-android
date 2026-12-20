# Offline Wallpaper App — Requirements and Implementation Specification

**Version:** 1.0  
**Prepared:** 19 December 2026  
**Platform assumption:** Android phones and tablets. The request did not explicitly name a platform; this specification assumes Android.  
**Status:** Proposed product requirements and implementation plan. No application has been built or device-tested as part of this document.

## 1. Product goal

Create an offline wallpaper app for the **home screen and lock screen**, supporting images and videos, optional video sound with an independent volume control, selection from one or several folders, individual file selection, and either one fixed wallpaper or automatic rotation.

The app should offer many useful controls while keeping background CPU activity, battery consumption, memory, storage, and installation size modest. Features should run in response to user actions, media changes, or relevant system events. Continuous work is justified only while a video wallpaper is actually visible.

### 1.1 Required outcomes

| ID | Requirement |
| --- | --- |
| R01 | Set wallpapers for Home, Lock, or Both, with clear handling of device restrictions. |
| R02 | Display still images and local videos. |
| R03 | Play a video's existing audio when the user enables sound and Android permits playback. |
| R04 | Provide a persistent wallpaper volume setting independent of the system media-volume setting. |
| R05 | Select one folder, multiple folders, specific files within a folder, or a mixture of these sources. |
| R06 | Keep one selected item indefinitely or change items automatically at a configurable interval. |
| R07 | Operate without accounts, servers, internet access, streaming, advertisements, or online activation. |
| R08 | Stop unnecessary rendering, decoding, scanning, and sound when they provide no visible benefit. |
| R09 | Preserve configuration and recover predictably from missing files, revoked access, process death, and unsupported media. |
| R10 | Provide a practical implementation architecture, defaults, milestones, and acceptance criteria. |

### 1.2 Proposed technical baseline

- Native Android application using Kotlin.
- Minimum Android 10 / API 29 as a design choice that simplifies storage and decoder capability handling.
- Compile and target the newest stable Android SDK supported by the implementation toolchain; pin the actual versions when development starts.
- Use stable AndroidX libraries, with Media3 for local video playback, Room for structured data, DataStore for preferences, and WorkManager for infrequent background work.
- Use a small Compose interface or conventional Views for configuration. The settings UI must not run as the wallpaper renderer.
- Support portrait and landscape layouts, tablets, and changing display sizes. Optimize the first release for one interactive display at a time.
- Keep the source project modular by responsibility without creating a large framework or plugin architecture.

## 2. Separate destination, selection, and playback

These are independent choices and must remain distinct in the UI and data model.

| Choice | Options | Meaning |
| --- | --- | --- |
| Destination | Home / Lock / Both | Where the wallpaper is requested. |
| Selection | Fixed item / Rotating collection | Whether the selected image or video changes over time. |
| Media | Still image / Video / Mixed collection | What the selected item contains. |
| Rendering | Native still wallpaper / Live wallpaper | Which Android rendering mechanism is used. |
| Sound | Off / On when allowed | Whether the selected video's audio is audible. |

A **fixed video** remains the selected wallpaper and can loop. It does not become a still image just because automatic rotation is disabled.

**Pause rotation**, **Pause video**, and **Mute sound** must be separate controls. Pausing rotation should not unexpectedly stop the current video. Muting should not change the selection or playback position.

### 2.1 Rendering modes

| Mode | Intended use | Resource strategy |
| --- | --- | --- |
| Fixed native image | One image retained indefinitely | Apply once; no app service is needed to keep it displayed. |
| Native image rotation | Images changing roughly every 15 minutes or longer | Apply an image during a scheduled job; let Android display it between changes. |
| Live image slideshow | Shorter intervals or controlled image transitions | Draw on change; retain the displayed frame without a continuous render loop. |
| Live video | One looping video or a rotating video/mixed collection | Hardware video decoding while visible; poster frame when motion is suspended. |

Choose the appropriate mode automatically from the user's settings and explain a material change before applying it. For example, changing an image interval from one hour to one minute requires the live wallpaper path.

For dynamic folders, choose the mode from the collection's allowed media policy, not merely the files found in its first scan. A collection permitting video playback uses live mode even if it currently contains only images. Native rotation is explicitly image-only, unless the user chooses to use videos as still posters. Newly discovered videos must never silently trigger a switch to live mode; changing that policy requires explicit reapplication.

Switching between native and live modes can require the system wallpaper picker. Do not claim that a profile can silently install a different live wallpaper component.

## 3. Android capability boundaries

### 3.1 Destination support

Native still images use WallpaperManager with FLAG_SYSTEM, FLAG_LOCK, or both. Check isWallpaperSupported and isSetWallpaperAllowed before applying. Live wallpapers use ACTION_CHANGE_LIVE_WALLPAPER with EXTRA_LIVE_WALLPAPER_COMPONENT and the system confirmation flow; use the system live-wallpaper chooser as a fallback. [S01]

| Requested arrangement | Product behavior |
| --- | --- |
| Different images on Home and Lock | Baseline feature where wallpaper changes are allowed. |
| Same image on both | Baseline feature. |
| Video on Home, image on Lock | Offer when the device preserves that arrangement. |
| Image on Home, video on Lock | Conditional on the device and system picker. |
| Same live wallpaper on both | Offer when the system picker supports it. |
| Different live content on Home and Lock | Offer only after the device's supported application flow and instance routing are established. |
| Animated always-on display | Outside the product promise; Android and the manufacturer control AOD presentation. |

There is no assumption that an Android version number alone proves all live-lock-screen combinations work. Record capability as **supported**, **unsupported**, or **not yet verified**. Do not mark an arrangement supported merely because an intent launched successfully.

If the requested combination is unavailable, offer a still image or a selected video poster for the affected destination. Explain any system-imposed coupling before the user confirms. Never silently replace the other screen's configured wallpaper as a workaround.

### 3.2 Relevant API behavior

- API 34 adds engine destination flags and a callback when they change. These describe assignment to Home, Lock, or Both. A shared assignment is not, by itself, proof of which screen is currently visible. [S02]
- API 36 adds an apply callback and per-instance WallpaperDescription support. Store a stable configuration ID in the description when this path is available; keep the actual settings in app storage. [S02][S04]
- The system can create several engines, including an active wallpaper and a preview. Their configuration and lifecycle must remain independent. [S03]
- Use public engine visibility, display state, and device interactivity signals. Do not rely on hidden ambient-mode APIs or promise access to proprietary AOD behavior. [S02][S05][S06]

On older APIs or unverified devices, use a shared live configuration where separate instance identity cannot be established safely. Independent native images remain available.

### 3.3 Respect changes made outside this app

Keep a record of the destinations and wallpaper identities last applied by the app where public APIs expose sufficient information. Before a native rotation job writes again, confirm that its destination is still managed by this app's selected configuration.

If the user chooses another wallpaper through Android or another app, suspend automatic writes for that destination. If ownership cannot be established reliably, pause and ask the user to reapply from the app. Do not repeatedly reclaim the screen.

Undo restores a previous configuration created by this app. It must not promise to recover arbitrary wallpapers previously installed by other apps; reading existing system wallpaper imagery is restricted on newer Android versions. [S01]

## 4. Media sources and exact selection behavior

### 4.1 Supported source types

1. **Folder:** include all eligible files directly inside a chosen folder.
2. **Folder with subfolders:** include eligible files recursively; this is an explicit per-source option.
3. **Several folders:** repeat Add folder and combine their contents.
4. **Selected files:** select specific images or videos from a folder or file picker.
5. **Mixed sources:** combine folders and individual files in one collection.
6. **Imported offline files:** keep an app-managed copy when the original cannot provide dependable local access.

Use ACTION_OPEN_DOCUMENT_TREE for folders. A single tree-picker operation should not be assumed to select several directories. Use ACTION_OPEN_DOCUMENT with multiple selection and image/video MIME filters for individual files. Retain only the persistable read access that the provider grants. Store content URIs rather than attempting to convert them into filesystem paths. [S07][S08]

If persistent access cannot be retained, use an existing suitable folder grant or offer an explicit local copy. Do not present a transient permission as dependable access after restart.

### 4.2 Membership rules

The eligible collection is the union of enabled folder sources and explicitly selected files, with explicit exclusions and active filters applied afterward.

- A folder source is dynamic: newly discovered eligible files join after refresh.
- A selected-file source is an allowlist: new neighboring files do not join automatically.
- **Select all current items** creates a snapshot unless the user explicitly chooses **Follow this folder**.
- Exclusions win over inclusion, even when a file appears through several sources.
- Removing a source does not remove an item still included by another source.
- Deduplicate using reliable provider authority and document identity where available. Overlapping parent/child folders must not duplicate entries.
- Treat separate copies as separate files unless identity can be established cheaply. Do not hash the entire library in the background to look for visually identical images.
- Do not use a filename alone as identity. Two folders can contain different files with the same name.
- Removing media from a collection never deletes, renames, or edits the user's original file.

### 4.3 Folder controls

Each source has an enabled switch, readable name, include-subfolders option, media-type filter, scan status, last refresh time, and repair-access action.

Provide optional exclusion of selected subfolders and hidden files. Default subfolder recursion to off. Treat provider-supported metadata as optional; missing modification time or dimensions must not crash scanning.

Android 11 and later restrict tree access to storage roots, the Download root, and protected Android directories. The interface must guide the user to an allowed subfolder or individual file selection instead of requesting all-files access. Persisted access can still fail if a file is moved or deleted. [S07]

### 4.4 Refresh and indexing

- Scan after adding a source, on explicit Refresh, and after supported provider change notifications.
- Refresh an outdated source when the collection is opened; coalesce repeated refresh requests.
- Use provider notifications as an optimization. Do not assume reliable recursive notifications from every provider.
- Keep existing valid items usable while a refresh is in progress.
- Discover metadata in batches; load thumbnails only for visible grid items and a small adjacent window.
- Make long scans cancellable and resumable. A partial scan must display a partial status and must not remove unseen entries as though the scan completed.
- For very large folders, allow a scan budget and Continue scan action. Do not silently treat the first batch as the entire folder.
- Do not run a continuous filesystem poller. Optional background refresh must be infrequent, coalesced, and disabled by default.
- Validate the selected item when opening it so stale metadata cannot cause an endless playback retry.

### 4.5 Offline availability and copies

Request local-only results from the picker. SAF can expose cloud providers, and its local-only flag is a provider request; it is not proof that an external provider never uses a network. Omitting this app's INTERNET permission does not control another provider's network activity. [S07][S09]

The supported core sources are local device storage, accessible local SD-card folders, and completed app-managed imports. Do not accept web URLs or build cloud synchronization into the app.

For uncertain provider-backed files, offer **Keep an offline copy**. The user selects already-downloaded content; the app must not depend on fetching missing cloud media. Copy to a temporary local file, verify a complete successful read and usable format, then commit the import atomically. If the content is unavailable offline, explain that it needs to be downloaded outside the app first.

Imported media is persistent user content, separate from disposable caches. Show its storage cost, allow explicit removal, and warn before deleting the last app-managed copy. Do not duplicate entire folders automatically. Test imports and referenced local files in airplane mode after a cold restart.

## 5. Media compatibility

The app must inspect actual media, rather than accept a file solely because its extension looks familiar. ExoPlayer container support and the device's available sample decoders are different capabilities. [S10][S11]

| Media | Proposed support policy |
| --- | --- |
| JPEG, PNG, static WebP, BMP | Core still-image formats through platform decoding. |
| HEIF/HEIC and AVIF | Enable when the installed platform decoder accepts the actual file. |
| GIF, animated WebP, APNG | Use a decodable still/poster frame in the baseline. Clearly label that animation is not being played. |
| MP4 with H.264 video and AAC audio | Preferred video compatibility profile; validate dimensions, codec profile, and playback on the device. |
| WebM, Matroska, HEVC, VP9, AV1 | Allow only combinations supported efficiently by the installed decoder and selected resource policy. |
| Videos without an audio track | Fully supported; disable sound controls for that item with a clear explanation. |
| HDR video or unusual color formats | Conditional on a verified rendering path; use a suitable SDR fallback or explain incompatibility. |
| DRM-protected, incomplete, or corrupt content | Do not play; skip safely and retain an explanatory status. |
| RAW photos, PDF, SVG, remote playlists | Excluded from the lightweight baseline. |

Use a poster or still fallback for unsupported motion. Do not silently bundle a large software decoder to claim universal format support.

For each item, show filename, source, type, dimensions, duration where relevant, audio presence, local availability, and any compatibility limitation. Obtain expensive details on demand and cache them.

## 6. Collection and library features

Provide these offline features without background analysis:

- Named collections with rename, duplicate, enable, and delete actions.
- Favorites and a Favorites-only filter.
- Manual labels/tags, filename search, and filters for images, videos, orientation, duration, and compatibility when metadata is known.
- Explicit exclusions that can be reviewed and reversed.
- Sort by filename, modification time, date added to the collection, or manual order.
- Stable tie-breaking by item identity when names or dates are equal.
- Collection count separated into usable, still scanning, unsupported, and unavailable items.
- A preview grid with cached thumbnails and a list view for large libraries.
- Per-item settings, with a Reset to collection defaults action.
- Duplicate collection settings without copying the source media.
- A short history of displayed items, with clear handling when an old item is no longer available.
- A bundled plain-color fallback and simple offline solid-color or two-color gradient wallpapers.

Deleting a collection removes its configuration. It does not delete original media. Release a source grant only when no remaining collection, item, or active configuration depends on it.

## 7. Rotation and timing

### 7.1 Selection modes

| Mode | Behavior |
| --- | --- |
| Fixed item | Retain one selected image or video until the user changes it. |
| Ordered rotation | Follow the configured sort order. |
| Shuffle without repeats | Visit each eligible item once per cycle before beginning another cycle. |
| Manual browsing | Next and Previous without an automatic interval. |

For shuffle, persist the remaining bag, current cycle, and a set of item identities already consumed in that cycle. Avoid the last item of one cycle becoming the first item of the next when at least two eligible items exist. Newly added identities join the remaining cycle; removed files leave it. A removed and reintroduced identity that was already consumed waits until the next cycle. The seen set is independent of the bounded display history. Do not restart the whole shuffle on every settings change.

Previous traverses display history. Next after Previous follows the existing forward history before generating a new item. Explicit history navigation is permitted to revisit an item; the no-repeat rule applies to automatic selection.

Entering older history temporarily suspends the automatic interval without changing the shuffle bag. Returning to the newest history entry restores the prior rotation state and starts a fresh interval. Resume rotation while browsing history returns to that newest entry before restarting the timer. History navigation changes the displayed cursor without appending duplicate history entries. Manual Next/Previous clears a pin, but preserves a separately chosen Pause rotation setting; fixed-selection mode remains fixed when its item is changed manually.

If only one usable item remains, keep it without repeatedly reloading it. If none remains, use the configured fallback and preserve the collection for repair.

### 7.2 Intervals

| Rendering mode | Available intervals | Timing promise |
| --- | --- | --- |
| Live image/video collection | 30 seconds, 1, 5, 15, 30 minutes, 1 hour, or custom values of at least 30 seconds | Timer runs while the wallpaper is visible and eligible. |
| Native image rotation | 15, 30 minutes, 1, 3, 6, 12, 24 hours, or custom values of at least 15 minutes | Approximate background timing, subject to Android scheduling. |
| Fixed item | No interval | Selection remains unchanged. |

Periodic WorkManager jobs have a 15-minute minimum and can be delayed by battery optimizations, Doze, and constraints. A shorter interval is not achieved by chaining background jobs or requesting exact alarms. [S12]

Default collection interval: **15 minutes**. The app may recommend a longer interval for native images when the user prioritizes battery life.

### 7.3 Time semantics

Offer two live-wallpaper timing choices:

1. **Elapsed interval, update when visible — default.** If the interval expires while hidden, advance once when next visible. Start a fresh interval from the committed change. Do not replay or decode every missed item.
2. **Visible time only.** Count time only while the destination is visible and eligible. Preserve the remaining duration when hidden.

Use monotonic time for intervals during a boot. Persist enough state to recover after reboot without subtracting unrelated monotonic timestamps from different boots. Reconcile wall-clock deadlines conservatively after a clock change.

For native rotation, a delayed worker applies at most one due update. The interface shows **Next change: approximately ...**, not an exact guarantee.

### 7.4 Per-item duration and video completion

- Allow an optional per-item duration override, respecting the selected rendering mode's minimum interval.
- Short videos loop until the item's display time expires.
- By default, advance at the interval even if a longer clip has not finished.
- Optional **Finish current segment before changing** delays a due change until the current segment boundary, with a maximum extra wait of 30 seconds. Longer remaining segments advance when that cap is reached.
- Allow **Play once, then hold poster** for a fixed video or until the next scheduled item change.
- Skipping manually takes effect promptly and is not delayed by Finish current segment.
- When moving from one item to another, stop the outgoing item's sound before starting the incoming one.

### 7.5 Manual controls

Provide Next, Previous, Pause rotation, Resume rotation, and Pin this item. A pin lasts until manually released or until a selected local expiry time. An expired pin is resolved at the next eligible update; it does not wake the device.

Optional **Change on next unlock** is a live-mode convenience where supported public events can be observed. Debounce it and coalesce it with an overdue interval so one unlock produces at most one selection change. Do not promise an unlock callback will start a dormant native-wallpaper process.

## 8. Image appearance and placement

### 8.1 Image controls

- **Fill:** preserve aspect ratio and crop to fill the screen.
- **Fit:** show the full image with a chosen solid background.
- Adjustable crop, pan, zoom, focal point, 90-degree rotation, and horizontal/vertical flip.
- Separate saved placement for Home and Lock where distinct destinations are supported.
- Separate portrait and landscape crops in live mode; select the appropriate saved placement on surface size changes without stretching.
- Respect image orientation metadata.
- Flatten transparency against the chosen background before applying a native still wallpaper.
- Optional dimming, grayscale, and a simple tint for icon readability.
- Optional blurred letterbox background, computed once at reduced resolution and cached.
- Undo/redo for editing settings, with a small bounded history.

All edits are non-destructive configuration. Generate a display-sized result when necessary; do not alter the source file.

For native still wallpaper, Android displays/crops the last prepared image until the next explicit or scheduled application. Do not promise automatic switching between separately rendered portrait/landscape crops while the app is dormant; expose richer native crop hints only through a verified supported platform path.

### 8.2 Preview

Show a realistic full-screen preview with optional generic guides for clock, icons, and navigation areas. Explain that the actual launcher, lock-screen layout, zoom, and crop can differ.

Preview edits must not change an already applied configuration until the user selects Apply. Cancel discards the pending edit. Preview sound starts muted unless the user explicitly enables it.

### 8.3 Transitions and scrolling

- Default to an immediate cut.
- Offer a short still-image crossfade of 150–300 milliseconds if both display-sized frames fit the memory budget.
- Disable crossfades in Battery Saver, under memory pressure, or when Reduce motion is enabled.
- Use a cut or poster transition for videos; do not decode two videos for a crossfade.
- Optional launcher-driven horizontal wallpaper scrolling can use supplied offset events. Keep it off by default, and do not add a sensor loop or continuous parallax animation.
- Compute wallpaper colors from a cached still/poster when needed. Do not analyze every video frame or repeatedly trigger system color updates during playback.

## 9. Video behavior

### 9.1 Core controls

- Loop the full video or a selected start/end segment.
- Save segment boundaries as timestamps; do not export or re-encode a new video.
- Validate that start is before end and both are within the available duration.
- Provide a small scrubber and poster-frame selection using bounded thumbnail extraction.
- Default to normal playback speed.
- Default to restart at the segment start after returning from a hidden-state decoder release; optionally resume the saved position within the segment.
- Preserve item, segment, position, and play/pause state across sound enable/disable or playback-owner changes. Those changes do not invoke the hidden-state restart preference.
- Use basic fit/fill and orientation handling in the minimal rendering path described in Section 14.4.
- Display a cached poster while preparing, when motion is paused, and when playback is unavailable.
- If an audio track is unsupported but the video is usable, allow silent playback with an explanation.
- Permit selection among a video's available audio tracks without extracting or duplicating them.

A segment boundary or loop may have a device-dependent discontinuity. Do not advertise guaranteed seamless looping for arbitrary files.

### 9.2 Resource policy for video

Prefer platform hardware decoding. API 29 provides hardware/software decoder information, but manufacturer-reported capability is not a substitute for actual playback validation. [S13]

Recommended source profiles are **720p at up to 30 fps for Eco** and **1080p at up to 30 fps for Balanced**, with portrait equivalents. These are selection recommendations and admission limits, not an assertion that every device plays them equally efficiently.

Inspect resolution, frame rate, codec, and bitrate where available. If a clip is beyond policy, offer its poster or ask for a smaller local file. Do not silently fall back to sustained software video decoding.

**Reducing surface size does not convert a fixed 4K video into a 720p video.** Media3 track constraints select available tracks; they do not create a cheaper encoded source. This design therefore uses suitable source files or a poster fallback, rather than claiming automatic decode savings from a smaller output surface. [S14]

Do not include automatic transcoding in the baseline. A future explicit, one-time local optimization feature would require its own processing, cancellation, storage, and power specification.

### 9.3 Optional visual polish

The mixed-media renderer already needs one simple GPU composition pass to support images, videos, and posters safely. Implement optional video focal-point movement or tint/dimming in that same pass where practical and measured. Do not add a chain of effects or repeated full-resolution blur. Include the composition cost in all video measurements.

Animated-image playback and alternate playback speeds are optional later additions. They must not weaken the one-decoder policy, supported-file handling, or battery controls.

## 10. Optional sound and independent volume

Here, **sound/voice** means audio already present in the selected video. Recording, speech generation, and voice recognition are outside the scope.

### 10.1 User controls

| Setting | Required behavior |
| --- | --- |
| Wallpaper sound | Separate On/Off control, initially Off. |
| Wallpaper volume | 0–100%, initially 25% when sound is first enabled. |
| Per-item volume | Optional override of the collection volume. |
| Mute this item | Overrides every volume setting. |
| Home sound | Eligible only while the applicable wallpaper is visible and the sound session is active. |
| Lock sound | Separate opt-in, initially Off; offered only with reliable screen-state handling. |
| Quiet hours | Mute within selected local-time windows. |
| Headphones only | Optional route restriction; mute before playback can move to the speaker. |
| Resume sound | Explicit action when Android or the app has ended the sound session. |

Use Player.setVolume for the wallpaper's stream, mapping the chosen percentage to a gain between 0 and 1. Do not use global device-volume APIs for this slider. The system media volume still limits audible output; a muted system stream remains silent. [S15]

Volume precedence is: item override, otherwise collection value, otherwise global default. The master sound switch, per-item mute, quiet hours, output-route restrictions, and lifecycle restrictions can all force the effective gain to zero. Changing the slider must not override those restrictions.

Disable audio-track decoding when sound is intentionally off for an extended period, rather than continuously decoding audio at zero volume. Do not request audio focus for silent video. Track-type disabling is available through Media3. [S14]

### 10.2 Platform requirements

For apps targeting API 35 or higher, requesting audio focus requires the app to be the top app or to run a foreground service. A visible wallpaper must not be assumed to make its application the top app. [S16]

Android's documented API 37-era background-audio rules further require a visible activity or an eligible foreground service, with additional user-initiated/while-in-use requirements for apps targeting API 37. Some invalid playback attempts can be silently suppressed. [S17]

Consequently, audible wallpaper playback must use a **user-started MediaSessionService with the mediaPlayback foreground-service type**, started while the app is visible or through another documented permitted user action. Provide the required media notification and Stop/Mute controls. The silent wallpaper path does not need this service. [S18][S19]

This is a concrete shipping feature, not a promise that wallpaper audio can restart automatically after every reboot or long period of inactivity.

### 10.3 Sound lifecycle

1. The user enables sound from the app or another permitted explicit control. Begin a legitimate playback session, with a preview if the app is open.
2. The playback coordinator assigns audio to exactly one eligible surface and requests audio focus immediately before audible playback.
3. If focus or service eligibility is unavailable, keep video functional without sound and show a useful local status.
4. Pause/mute promptly when hidden, noninteractive, on an unavailable surface, outside the permitted output route, or disallowed by the selected screen policy.
5. Allow a brief, bounded interruption window of up to 30 seconds for a continuing user-started session. Keep decoding stopped while hidden; retain only necessary session state.
6. End the sound session after that idle window, on explicit Stop, permanent audio-focus loss, unrecoverable playback failure, or removal of the active wallpaper.
7. After the session ends, video can continue silently. Require an explicit Resume sound action instead of restarting a foreground service on every visibility event.

The 30-second interruption window is a proposed app policy, not an Android guarantee. Media3's own service behavior must also be respected; it does not preserve a paused foreground session indefinitely. [S18]

Start that idle deadline whenever audible playback becomes ineligible or stops, including a still-image item, quiet hours, persistent muting, or playback pause. Do not reset it on rotation ticks or incidental callbacks. Resume within it only if the continuing session is still eligible; otherwise end the audio session while the image or silent video remains usable. Brief slider adjustments do not recreate the player or become an excuse to keep an indefinitely inaudible service running.

Do not start sound at boot. Apps targeting API 35 or higher cannot start a mediaPlayback foreground service from BOOT_COMPLETED. [S19]

### 10.4 Interruptions and privacy

- Use media audio attributes and one coherent focus-handling implementation; do not combine conflicting manual and automatic focus managers.
- If automatic focus handling suppresses the whole player, transition to an audio-disabled silent playback path before continuing video. Do not force playback with an audible track still enabled or immediately reacquire lost focus.
- Yield to other media and calls through supported focus behavior. Do not repeatedly request focus to interrupt another app.
- Default to muting/pausing after headphone or Bluetooth-route disconnection. Require a fresh user action before switching audible output to the speaker.
- When Home/Lock attribution is uncertain, remain muted. A Both assignment alone is insufficient to override the default lock-screen mute.
- Keep sound off in the system wallpaper preview unless explicitly requested through an eligible user flow.
- Never play audio in AOD, with the screen off, or solely to keep a service alive.
- Do not change system brightness, ringer mode, Do Not Disturb, or system media volume.
- Do not promise universal call detection or detection of every noncompliant third-party player without the required platform signals.

## 11. Profiles and offline schedules

A profile groups destination preferences, collection/fixed item, rotation, appearance, sound, and power settings. Offer user-named profiles such as Day, Night, Work, or Minimal without requiring preset content downloads.

### 11.1 Useful schedule features

- Manual profile switching.
- Local start/end time windows, including windows crossing midnight.
- Day-of-week selection.
- Day/night collections at user-chosen times.
- Quiet hours independent of the visual profile.
- Optional response to the system's light/dark theme while relevant state is observable.
- Temporary profile override until a local time or until manually cleared.
- Optional videos only while charging.

No location, weather, online sunrise service, or calendar account is needed. Show schedule changes as approximate when they require background native-wallpaper work.

For overlapping schedules, choose the matching rule with the highest explicit priority; equal priorities use the oldest creation timestamp, then stable ID as the final tie-breaker. Selected weekdays refer to the window's start day: Monday 22:00–02:00 ends on Tuesday at 02:00. Show the winning rule in the status screen.

### 11.2 Rule priority

Apply rules in this order:

1. Device policy, unavailable surface, screen-off/AOD state, and platform eligibility.
2. Severe thermal state, memory pressure, and enabled battery safeguards.
3. Explicit Stop, Mute, Pause, or user pin/temporary override.
4. Quiet hours and output-route restrictions for audio.
5. Scheduled profile.
6. Normal collection defaults.

A user pin retains the selected item while resource safeguards may still replace its motion with a poster. Quiet hours must not be bypassed by a per-item sound preference.

Schedules may change content inside an already applied live engine. They must not silently switch between native and live components. If a scheduled profile needs a different rendering mechanism, require application through the supported system flow before it becomes active.

Recompute time-window decisions after timezone or wall-clock changes and at the next app/engine activation. Do not replay missed schedule transitions.

While the wallpaper is active, maintain one cancellable, non-wakeup callback for the next relevant profile, quiet-hours, or pin-expiry boundary. Reevaluate and schedule the next boundary when it fires, even for a fixed video. Cancel it when hidden and reconcile on return. Native wallpaper boundaries use approximate scheduled work. Handle skipped or repeated local clock times by reevaluating the current window once, without replaying a transition.

## 12. Battery, thermal, and memory safeguards

### 12.1 Presets

| Preset | Behavior |
| --- | --- |
| Eco | Prefer native images for suitable intervals; recommend up to 720p30 videos; use posters whenever a power restriction applies. |
| Balanced — default | Permit validated up to 1080p30 videos; stop work when hidden; bounded caches and one video decoder. |
| Custom | Expose the same individual controls without an unrestricted software-decoding or always-running mode. |

### 12.2 Safeguards

- Enable respect for Android Battery Saver by default.
- Default low-battery threshold: 20%; resume normal eligibility only above 25% to avoid repeated switching near the threshold.
- When a restriction applies, display the current video's poster or a chosen still fallback.
- At severe thermal status, stop motion and sound. Resume only after the device has cooled and normal eligibility is restored; do not repeatedly restart the decoder.
- Use public callbacks/state checks while the process is active. Do not poll thermal or battery status every second.
- Pause video immediately when the engine loses visibility. Stop recurring render and rotation callbacks while hidden.
- Release decoder resources after a short hidden transition, with a proposed maximum of two seconds; release promptly on surface destruction or memory pressure.
- Do not hold custom partial wake locks merely to preserve wallpapers or intervals.
- Do not keep the display awake or force a high refresh rate.
- Do not request battery-optimization exemptions during normal setup.

Android distinguishes device interactivity from individual display state. Check both, especially for dozing displays; a doze-suspended display must not be driven as a normal active wallpaper surface. [S05][S06]

Restoring eligibility does not automatically recreate an expired sound session. Silent motion may resume where permitted; audio still follows Section 10.

## 13. App screens and user flows

### 13.1 Main screens

| Screen | Main contents |
| --- | --- |
| Dashboard | Home/Lock status, current item, active profile, approximate next change, Apply, Next, Pause rotation, Sound. |
| Collections | Collections, source counts, usable-item counts, favorites, add/duplicate actions. |
| Source manager | Folders/files, include-subfolders, refresh, scan results, access repair, offline-copy management. |
| Media browser | Search, filters, multi-select, exclusions, thumbnails, item details. |
| Preview and appearance | Destination, crop/fit, image adjustments, video segment and poster, pending changes. |
| Rotation and schedules | Selection mode, ordering, interval, per-item timing, profiles, quiet hours. |
| Sound | Enable/disable, independent volume, per-screen policy, route restriction, current playback status. |
| Performance and storage | Power preset, video restrictions, cache limit, imported media size, safe cache clearing. |
| Diagnostics and backup | Local status, bounded error history, export/import settings, reset options. |

Keep primary choices easy to reach. Put technical details such as decoder name or Android API level in Diagnostics, not the ordinary wallpaper setup flow.

### 13.2 First-use flow

1. Choose Add folder or Select media.
2. Build a collection or select one fixed item.
3. Choose Home, Lock, or Both.
4. Preview placement and choose fixed/automatic selection.
5. Keep sound Off or explicitly configure it.
6. Apply through the appropriate native or system live-wallpaper flow.
7. Show the confirmed state, or clearly show that application was canceled or could not be verified.

Do not require a tutorial, sign-in, broad storage permission, or notification permission to set a silent image wallpaper.

### 13.3 Convenience and accessibility

- Optional user-added Quick Settings tiles for Next and Pause rotation.
- Optional home-screen widget or app shortcuts for opening the current collection and changing wallpaper.
- Sound controls remain explicit and follow foreground-service rules; a tile must not become a hidden auto-start mechanism.
- Require unlocking before browsing private media or editing sensitive source settings from a locked device.
- Support TalkBack labels, scalable text, adequate contrast, and reduced motion.
- Use internationalized resources and an RTL-compatible layout; include English and Arabic in the planned interface.
- Keep thumbnails and playback titles private on the lock-screen media notification by default; use a generic app title and user-selectable disclosure.

## 14. Implementation architecture

### 14.1 Components

| Component | Responsibility |
| --- | --- |
| Settings UI | Editing, preview controls, source selection, and explicit user actions. |
| Media repository | Persisted sources, URI grants, item identity, metadata, availability, and local imports. |
| Collection resolver | Membership, exclusions, filters, sorting, and incremental indexing. |
| Selection coordinator | Fixed/rotation state, shuffle bag, history, due times, pins, and per-destination current item. |
| Policy evaluator | Screen/display state, power restrictions, profile schedules, and sound eligibility. |
| Native wallpaper applier | Prepared image application, destination checks, ownership checks, and serialized writes. |
| WallpaperService engines | Surface lifecycle and independent state for each active destination/preview. |
| Render coordinator | One video-decoder lease, bitmap budgets, surface ownership, and poster fallback. |
| Optional MediaSessionService | User-started audible playback, audio focus, media controls, and foreground lifetime. |
| Background workers | Approximate native image rotation and bounded deferred maintenance. |
| Local diagnostics | Small capped event log and user-triggered export. |

Use one app process initially. Add a separate process only if measured isolation benefits justify the extra memory and coordination cost.

### 14.2 Player and surface ownership

Each engine owns its configuration, surface state, and current/pending item identity. A central coordinator arbitrates expensive resources; it must not make every engine share mutable playback state accidentally.

Allow **one active video decoder by default**. A preview requesting motion can temporarily acquire that lease while the applied wallpaper displays its poster. Preserve the applied configuration and resume it after preview; do not let Cancel commit preview changes.

If several surfaces are simultaneously visible, prioritize the user's interactive preview, otherwise the active primary display. Other surfaces show their corresponding still/poster. Do not promise simultaneous animated content on several displays in the lightweight release.

In silent mode, the eligible engine owns its player under the coordinator's lease. In sound mode, MediaSessionService owns the active player and audio session; the coordinator routes its decoded frames only to the winning wallpaper/preview renderer. Transfer ownership on a single serialized playback context. Preserve item, segment, position, and play/pause state; release the former owner before allocating a replacement. Ordinary volume/mute adjustments do not rebuild the player.

This ownership transition needs an early prototype. The acceptance condition is one video decoder, one audio stream, and no interference between preview and applied settings, not a particular class arrangement.

Do not run a separate video player for sound. Use the selected video's synchronized audio/video playback. The compositor alone owns the wallpaper output surface; the decoder writes to its separate input surface as described below.

Video poster/thumbnail extraction can allocate another decoder. It must acquire the same decoder lease as playback, or be deferred while playback owns it. Show an existing poster while performing an explicit extraction when necessary. Cheap metadata reads and ordinary image thumbnails may use the separate bounded indexing queue.

### 14.3 Loading and commit rules

1. Resolve the next eligible item and assign a request/configuration generation ID.
2. Validate source access and prepare bounded metadata/decoded resources off the main thread.
3. Discard results if the selection or generation became obsolete.
4. Retain the previous valid image/poster while preparation proceeds.
5. Commit the visible selection and its history only when the new content is ready or a chosen fallback has been accepted.
6. Persist the committed state; never restore an abandoned pending load after process death.

Serialize apply operations per destination and coordinate Both operations. Workers must re-read current configuration and cancellation state immediately before writing so a stale job cannot undo a recent user choice.

### 14.4 Rendering strategy

Still images should be decoded near their actual output dimensions and drawn only when content, placement, or surface geometry changes. Cache rendered appearance variants by source identity, source revision, crop, transform settings, destination, and output dimensions.

Use a minimal EGL/OpenGL ES compositor for live engines that can display mixed images, videos, and posters. Hardware-decoded video enters through a SurfaceTexture; render a simple textured rectangle to the wallpaper output surface on frame-available events. Still images and posters use ordinary textures and redraw only on relevant changes. Respect the texture transform matrix, surface size, and context lifecycle. Do not convert video frames into application bitmaps. [S21]

Do not call CPU lockCanvas on an output surface that will also use GLES or a decoder. Android's graphics documentation explains that the CPU producer remains connected until that surface is destroyed; merely avoiding concurrent writes does not make such a handoff valid. [S20]

The chosen design keeps one compatible output producer for the surface's lifetime. Validate image-to-video, video-to-poster, and poster-to-video transitions in the early prototype. Recreate lost graphics contexts/resources safely. Keep rendering off the UI thread, use at most one minimal composition pass for ordinary video, and stop frame callbacks while hidden. Do not run a game loop or a 60 Hz timer for a still wallpaper.

Native rotation uses unique, replaceable work per managed destination. Cancel obsolete work when profiles, mode, interval, or ownership changes. WorkManager is not used to drive video frames or short live intervals.

## 15. Persistent data model

This is a logical schema, not a requirement to create one database table for every row.

| Entity | Important fields |
| --- | --- |
| Source | ID, type, tree/document URI or local import ID, label, enabled state, recursion, grant flags, scan generation, scan completeness, last scan, access status. |
| MediaItem | ID, provider identity, URI/import path, media type, display name, dimensions, duration, rotation metadata, audio status, source revision, compatibility state, poster key. |
| SourceMembership | Source ID, item ID, discovered generation; supports overlapping folders without losing provenance. |
| Collection | ID, name, filters, sort/order mode, default duration, default appearance, default volume. |
| CollectionSource | Collection ID, source ID, enabled state, source-specific options. |
| CollectionItemRule | Collection ID, item ID, explicit inclusion/exclusion, manual order, favorite/tag references. |
| ItemOverride | Collection/item/destination scope, crop, orientation-specific placement, duration, video segment, poster timestamp, mute, volume override. |
| DestinationConfig | Home/Lock/shared assignment, profile, selection mode, collection or fixed item, allowed-media/render policy, interval, timing basis, render mode, applied instance ID, ownership evidence, capability status, last committed selection. |
| RotationState | Destination/configuration ID, displayed item, newest history entry, history cursor/browsing state, remaining shuffle bag, cycle, seen-item IDs, explicit rotation pause, explicit video pause, remaining visible time, due time, boot marker. |
| PinState | Destination/configuration and item ID, enabled state, indefinite/expiring mode, optional expiry; distinguish no pin from an indefinite pin. |
| Profile/Schedule | Profile settings, time windows, weekday mask, explicit priority, stable order, timezone behavior. |
| AppPreferences | Power preset, sound preference, global volume, quiet hours, cache limit, language/theme, privacy settings. |
| PlaybackSession | In-memory owner, eligibility, route/focus state, interruption deadline; do not persist an authorization to resume audible playback after restart. |
| CacheEntry | Key, kind, size, last access, source revision, active/pinned reference count. |
| DiagnosticEvent | Timestamp, bounded event code, non-sensitive details, optional redacted source ID. |

Use transactional updates for related selection state. Version the database and exported settings. Preserve user choices through migrations, and test a migration against realistic populated data before shipping it.

## 16. Permissions, privacy, and local backup

### 16.1 Permission policy

| Capability | Approach |
| --- | --- |
| Read selected media | SAF URI read grants. Broad photo/video access is unnecessary for the proposed flow. |
| Apply native images | SET_WALLPAPER and the appropriate public APIs. |
| Host live wallpaper | Declare the service protected by BIND_WALLPAPER; this is a service protection requirement, not a user runtime prompt. |
| Optional audible playback | FOREGROUND_SERVICE, the relevant media-playback service declaration/permission, and media controls. |
| Optional ordinary notifications | Request notification permission only where relevant to the chosen feature; respect media-session notification rules and denial. |
| Rescheduling work | Use WorkManager's supported lifecycle/rescheduling behavior; do not add a boot-started sound service. |
| Import/export | User-selected local document destinations through the system picker. |

The release app should not request INTERNET, MANAGE_EXTERNAL_STORAGE, microphone, location, contacts, phone-state, accessibility-service, overlay, or exact-alarm permissions for this feature set. Do not add a notification listener simply to detect other apps' media.

Inspect the merged release manifest and dependencies, since libraries can introduce declarations. Keep networking, analytics, advertising, crash-upload, and remote-configuration SDKs out of the build.

### 16.2 Local data and logs

- Store settings, the index, generated previews, and imports locally.
- Read original media without writing to it.
- Limit diagnostic history to a small rotating file; avoid full paths, filenames, or media metadata in exported logs by default.
- Offer Clear cache separately from Delete imported media and Reset settings.
- Clear cache must not remove originals, imports, configuration, or an active fallback required for recovery.
- Do not back up private media or source URIs to a cloud service as an app feature. Configure Android backup/data-extraction rules consistently with this offline product policy, and set native wallpaper allowBackup appropriately.

### 16.3 Export and import

Export settings and collection definitions to a versioned local JSON file. Media export is off by default and is not implied by configuration backup.

On import, validate schema, sizes, allowed enum values, and path/URI types before changing settings. Show a preview of the configurations to add or replace. URI permissions are not portable; require reselection of sources when needed and preserve unresolved entries for repair.

Import must never activate sound or overwrite wallpaper immediately. Let the user review and apply the imported configuration. Native application and live-picker rules still apply.

## 17. Failure and recovery behavior

| Situation | Required response |
| --- | --- |
| File deleted or moved | Mark unavailable, stop its sound, try another eligible item, and retain an access-repair option. |
| Folder permission revoked | Suspend that source; preserve settings; avoid repetitive permission dialogs or polling. |
| SD card removed | Keep an available poster/fallback and restore eligibility after the source becomes available. |
| Corrupt file or decoder failure | Record a bounded error, exclude it from the current retry cycle, and use the next item/fallback. |
| Unsupported audio only | Offer silent video rather than rejecting otherwise usable motion. |
| All items invalid | Display a safe still fallback and a concise status in the app. |
| Source scan incomplete | Retain known valid media and explicitly show partial results. |
| Insufficient import space | Stop the copy, remove temporary data, keep existing configuration, and show required/free space when known. |
| Image allocation failure | Retry once with smaller decode dimensions, then use a safe fallback. |
| Native wallpaper write fails | Preserve last successful selection and distinguish attempted from confirmed application. |
| System picker canceled | Keep applied settings and discard the uncommitted preview. |
| Process killed mid-change | Restore the last committed selection, not a half-prepared transition. |
| Reboot before first unlock | Use a non-sensitive available fallback if possible; wait for credential-protected media access. |
| Force stop | Do not claim automatic recovery while Android keeps the app stopped; restore safely after the user relaunches/reapplies. |
| External wallpaper replacement | Suspend affected automatic writes instead of reclaiming the destination. |
| Sound focus/service denied | Continue silently; show Resume sound or the relevant reason when the user opens the app. |

During automatic selection, attempt at most five failing candidates in one activation before using the fallback. Mark failed candidates for later repair/refresh so the same corrupt item is not retried indefinitely. Give the user a bounded **Check remaining items** action when a larger collection may contain valid media beyond that attempt budget.

Do not silently erase a collection because its source is temporarily unavailable. Avoid notification spam; show noncritical problems in the app and use an optional aggregate notification only when appropriate.

Before the first device unlock, do not copy private user photos into unprotected storage merely to make them visible earlier. Prefer a bundled neutral fallback. Any Direct Boot support must be deliberately implemented and tested.

## 18. Performance budgets and measurement

The values below are **initial engineering targets to validate**, not measured results or universal device guarantees. Document the test device, Android build, display resolution, app build, and media fixtures with every measurement.

### 18.1 Resource targets

| Area | Initial target |
| --- | --- |
| Release download size | Aim for 25 MB or less per device delivery, excluding user media; review every dependency that materially increases it. |
| Active video decoders | One across active wallpaper, preview, sound playback, and app-driven video frame extraction. |
| Audible streams | One, and zero when sound is disabled or ineligible. |
| Thumbnail RAM cache | At most the smaller of 16 MiB and one-sixteenth of the app heap limit. |
| Active/pending decoded still-image budget | At most the smaller of 48 MiB and one-quarter of the app heap limit; reduce dimensions or disable crossfade to fit. |
| Disposable disk cache | 128 MiB default; user-adjustable from 32 to 512 MiB. |
| Persistent recovery images | Small, separately accounted storage; aim for at most 8 MiB of encoded poster/fallback data. |
| User-imported media | Separate visible storage accounting; never evict automatically as cache. |
| Decoder buffer allocation | Start with a bounded local-playback configuration; aim around 16 MiB of app-managed compressed buffering and measure actual overhead. |
| Simultaneous metadata/thumbnail jobs | At most two; prefer one during wallpaper video playback or on constrained devices. |
| Display history | Keep the latest 100 committed selections per destination, using IDs and settings rather than full media copies. |
| Diagnostic logs | 1 MiB rotating cap by default. |

Hardware decoder and graphics allocations are not fully represented by a bitmap-cache cap. Measure total process proportional set size and native/graphics memory, not only managed heap. Establish a device-specific release threshold after the prototype; investigate regressions greater than 10% under the same fixture.

### 18.2 Behavioral performance gates

- No repeating app render/rotation ticks while the live wallpaper is hidden.
- No video decoding or audio output during screen-off/AOD periods.
- No custom periodic wakeups merely to enforce wallpaper timing.
- Still images do not trigger continuous drawing after the required frame has been posted.
- Large images are sampled before full allocation; do not load a huge original simply to resize it afterward.
- Folder indexing and metadata extraction do not block UI input or wallpaper lifecycle callbacks.
- Cache eviction is bounded and does not delete active media resources.
- Repeated preview/open/close and screen-lock cycles do not accumulate players, surfaces, URI descriptors, or listeners.

On the selected reference device, target stopping audible output within 250 milliseconds of a relevant delivered lifecycle/focus event and stopping sustained decoding within 500 milliseconds. These measure app response after the callback is delivered, not guaranteed system event-delivery latency.

Target a cached preview within 500 milliseconds and a normal local video first frame within 1.5 seconds under the agreed fixture. Always show a poster or loading state if preparation takes longer.

### 18.3 Power test method

Compare native still wallpaper, live still wallpaper, and a known 1080p30 clip under the same brightness, refresh-rate setting, thermal starting state, and visible duration. Repeat runs and report actual measurements with their conditions.

Also measure an extended hidden/screen-off period. Inspect decoder activity, CPU scheduling, and app-driven wakeups rather than relying only on the displayed battery percentage.

Do not advertise a universal battery-drain percentage. Video source, hardware decoder, display, audio routing, and manufacturer behavior materially affect the result.

## 19. Recommended defaults

| Setting | Default |
| --- | --- |
| Power preset | Balanced |
| New selection | Fixed when one item is chosen; rotation when the user chooses a collection and enables it |
| Collection interval | 15 minutes |
| Rotation order | Shuffle without repeats |
| Live-wallpaper time semantics | Elapsed interval; advance once when visible after being overdue |
| Include subfolders | Off |
| Hidden files | Excluded |
| Preserve source originals | Always |
| Automatic media copying | Off |
| Image fit | Fill with centered crop; immediately editable |
| Transition | Cut |
| Video looping | On |
| Video segment | Full duration unless configured |
| Video return behavior after decoder release | Restart at segment start |
| Finish clip before rotation | Off |
| Sound | Off |
| Wallpaper volume when enabled | 25% |
| Lock-screen sound | Off |
| Preview sound | Off |
| Headphone disconnect | Mute and require explicit audible resume |
| Battery Saver policy | Posters/stills, sound off |
| Low-battery threshold | 20%, with resume above 25% |
| Live video during screen-off/AOD | Disabled |
| Fallback | Bundled neutral solid color, optionally replaced with a chosen still |
| Background folder refresh | Off |
| Local diagnostics | Small capped log, no automatic upload |
| Cloud backup of private app content | Disabled by app policy/configuration |

## 20. Implementation milestones

### Milestone 0 — Prove the platform paths

- Build minimal native-image and live-video prototypes.
- Verify Home/Lock combinations on representative physical devices and record unsupported arrangements.
- Validate user-started sound, independent volume, media controls, focus loss, and current target-SDK restrictions.
- Validate preview/active-engine coexistence and one-decoder ownership.
- Validate the shared live composition path across image, video, and poster transitions without surface-producer conflicts.
- Measure baseline installation size, memory, hidden-state activity, and video cost.

**Exit gate:** the difficult platform assumptions are demonstrated or explicitly constrained before the broader UI is built. Optional sound must have a functioning supported path; a volume slider alone is not completion.

### Milestone 1 — Complete the requested core

- Folder, multiple-folder, selected-file, and mixed-source collections.
- Images, silent videos, and user-enabled video sound with independent volume.
- Fixed selection, interval rotation, ordered/shuffle selection, and manual navigation.
- Home/Lock/Both application with truthful support status and fallback.
- Native still and live rendering, required visibility handling, source repair, and bounded storage/memory.

**Exit gate:** all original requirements R01–R09 work within the documented device capabilities, with actual end-to-end validation.

### Milestone 2 — Offline controls and polish

- Crop/focal point, portrait/landscape settings, video segments and poster selection.
- Favorites, filters, exclusions, history, and per-item overrides.
- Power presets, charging restriction, quiet hours, and output-route restriction.
- Local export/import, diagnostics, accessibility, and English/Arabic layouts.
- Profiles and time/day schedules that operate within the chosen rendering mechanism.

**Exit gate:** the added controls preserve lifecycle, selection, permission, and performance invariants.

### Milestone 3 — Measured optional additions

- User-added Quick Settings tiles, widgets, and app shortcuts.
- Short image crossfades, cached background blur, and launcher-driven scrolling.
- Optional animated-image playback, alternate playback speeds, or additional video appearance controls within the existing composition pass, only after measured approval against resource targets.

Do not postpone hidden-state resource shutdown, source recovery, or sound eligibility handling to a later polish milestone.

## 21. Acceptance scenarios

These are implementation tests to perform later. They are not reported as executed tests.

| ID | Scenario | Required result |
| --- | --- | --- |
| A01 | Select one image and apply it to Home. | It remains selected; no playback service is needed to keep it visible. |
| A02 | Apply different native images to Home and Lock. | Each destination receives the intended image, subject to device policy. |
| A03 | Request every supported live Home/Lock combination. | Supported combinations work; unsupported ones show an accurate fallback before application. |
| A04 | Cancel the system wallpaper picker. | Existing applied configuration remains intact. |
| A05 | Select two folders plus individual files with overlap. | The eligible set contains the expected unique identities exactly once. |
| A06 | Select three files within a folder, then add another file to that folder. | The new file is excluded unless the folder was explicitly selected as a dynamic source. |
| A07 | Refresh a dynamic folder after adding/removing files, including a new video. | Membership updates without duplication; native mode does not silently switch to live playback. |
| A08 | Cancel a large recursive scan midway. | Known valid media stays usable; the result is visibly marked partial. |
| A09 | Run a shuffle cycle larger than the history limit, remove/reintroduce a consumed item, and cross the cycle boundary. | Seen identities do not reenter the same cycle; no immediate boundary repeat when avoidable. |
| A10 | Navigate Previous/Next while an interval is due or an item is pinned. | History browsing suspends automatic changes; returning to the frontier resets the interval; manual navigation clears the pin but preserves explicit pause. |
| A11 | Leave only one valid item in a rotating collection. | It is retained without repeated reloads. |
| A12 | Set a fixed video. | The same video loops; selection does not change. |
| A13 | Pause rotation while a video is playing. | Selection freezes while video continues unless separately paused. |
| A14 | Configure a video segment and poster. | Playback stays within the selected segment; fallback uses the chosen poster. |
| A15 | Rotate through images, posters, silent clips, and clips with sound. | The same compatible compositor handles transitions without surface-producer conflicts or broken audio policy. |
| A16 | Change volume, mute, and transfer between silent/sound ownership. | System volume is unchanged; item, segment, play/pause state, and playback position are preserved. |
| A17 | Enable sound on a current target-SDK device. | An eligible user-started media session and required controls exist; actual wallpaper sound is verified. |
| A18 | Deny focus or permanently lose it to another player. | Wallpaper remains usable silently; no focus-retry loop or unauthorized automatic service restart occurs. |
| A19 | Hide the wallpaper, turn the screen off, and enter AOD. | Sound and decoding stop according to lifecycle targets. |
| A20 | Exceed the sound-session idle limit while hidden, showing an image, or inside quiet hours. | The idle service ends; visual wallpaper remains usable; audio requires explicit Resume sound. |
| A21 | Disconnect headphones with Headphones only enabled. | No unintended audio switches to the speaker. |
| A22 | Lock/unlock a shared Both engine. | Lock sound remains off unless explicitly enabled and screen state is reliably established. |
| A23 | Open an animated preview or request a video poster extraction while playback is active. | Playback/extraction share one decoder lease and one audio owner; no applied-setting mutation until Apply. |
| A24 | Leave live wallpaper hidden for several intervals. | At most one overdue change on return; no replay of missed changes. |
| A25 | Run native rotation under Doze/background restrictions. | Delays are tolerated and represented as approximate; no exact-alarm workaround. |
| A26 | Enable Battery Saver, cross the low-battery thresholds, or trigger thermal restriction. | Motion falls back to a still; no rapid oscillation or unbounded restart. |
| A27 | Open an extremely large image or demanding video. | Bounded allocation, suitable downsampling for images, or explained poster fallback for video. |
| A28 | Delete a file, revoke a grant, or remove the SD card. | Predictable recovery and source repair without losing the collection. |
| A29 | Kill the process during loading, after commit, and with pause or an indefinite pin enabled. | Committed state, interval basis, pause, and pin restore correctly; sound does not restart solely from stored preference. |
| A30 | Reboot and test before and after the first unlock. | No unauthorized access assumption, no boot-started sound, and correct later media recovery. |
| A31 | Replace the wallpaper from outside the app. | Automatic writes suspend for the affected destination. |
| A32 | Clear cache during playback and near the disk quota. | Originals/imports survive; active playback/fallback remains safe; quota enforcement works. |
| A33 | Import exported settings on another device. | Missing grants are identified and repairable; no surprise application or audio start. |
| A34 | Test clock/timezone changes, overlapping priorities, Monday 22:00–02:00, and quiet hours beginning during a fixed video. | Deterministic winning rule; overnight window ends Tuesday; active boundary callback mutes on time; no replayed transitions. |
| A35 | Use all core features in airplane mode after a cold restart. | Local playback, selection, editing, rotation, and backup work without a server. |
| A36 | Inspect release manifest/dependencies and network activity. | No networking feature or network permission introduced by the app build. |
| A37 | Repeat preview, surface recreation, lock/unlock, and orientation changes. | No growing player/surface/listener/descriptor leak. |
| A38 | Test TalkBack, large text, Arabic RTL, and Reduce motion. | Primary flows remain usable; reduced-motion policy is honored. |

Test at the minimum supported API and relevant behavior boundaries including APIs 30, 34, 35, 36, and 37 where available. Include physical devices from at least two manufacturers for lock-screen and lifecycle claims. Emulators can support logic and UI tests but do not establish manufacturer-specific wallpaper or power behavior.

## 22. Features deliberately outside the lightweight scope

- Online wallpaper feeds, downloads, account synchronization, advertising, and telemetry services.
- Generative AI, face/subject detection, background removal, automatic scene analysis, or super-resolution.
- Continuous particle systems, 3D scenes, physics, gyroscope parallax, or a game engine.
- Live camera backgrounds, microphone-reactive visuals, and audio recording.
- Automatic video transcoding or a bundled universal software-codec package.
- Live weather/location overlays, duplicated system clocks, and notification-reading widgets inside the wallpaper.
- A replacement lock screen, overlays that imitate a lock screen, accessibility hacks, root, or hidden APIs.
- Continuous audio with the screen off or a service kept alive solely to reserve future playback rights.
- Guaranteed exact background changes, universal live lock-screen support, or guaranteed seamless playback of every local file.

The optional feature list can expand only when a feature is offline, supports a clear wallpaper use case, and passes the same resource and lifecycle gates.

## 23. Definition of done

The implementation is complete when the user can choose media from the required source combinations, apply an image or video to each supported destination, choose a fixed item or automatic rotation, and enable sound with a working independent volume control through a supported Android flow.

It must also preserve original media, work offline, recover from unavailable sources, respect external wallpaper changes, stop hidden-state decoding and sound, and meet the measured budgets established during the prototype.

Release notes must identify any device-dependent lock-screen restrictions and audio-resume behavior. Do not describe a stub UI, untested capability, or proposed benchmark as a completed feature.

## 24. Official technical references

Sources were inspected for this specification on **19 December 2026**. Platform statements above are sourced; product defaults, resource budgets, architecture, and priorities are proposed engineering decisions. Recheck evolving target-SDK behavior and library versions when implementation begins.

- **S01.** [WallpaperManager][S01] — native destinations, supported application flows, permission checks, and restrictions on reading current wallpaper.
- **S02.** [WallpaperService.Engine][S02] — engine lifecycle, visibility, destination flags, and the API 36 apply callback.
- **S03.** [WallpaperService][S03] — independent engine instances and preview coexistence.
- **S04.** [WallpaperDescription.Builder][S04] — persisted IDs and per-wallpaper content descriptions.
- **S05.** [Display][S05] — display states, including doze and doze suspension.
- **S06.** [PowerManager][S06] — interactivity, power-saving, and thermal-related platform state.
- **S07.** [Access documents and other files from shared storage][S07] — SAF grants, directory access, persistence, and restrictions.
- **S08.** [Common intents][S08] — file selection, MIME types, and multiple-selection behavior.
- **S09.** [Intent.EXTRA_LOCAL_ONLY][S09] — requesting locally available content from providers.
- **S10.** [Media3 ExoPlayer supported formats][S10] — containers, platform decoders, and optional software extensions.
- **S11.** [Android supported media formats][S11] — platform image, audio, and video format behavior.
- **S12.** [Define WorkManager work requests][S12] — periodic work minimums, constraints, and inexact execution.
- **S13.** [MediaCodecInfo][S13] — hardware-acceleration and software-decoder capability information.
- **S14.** [Media3 track selection][S14] — available-track constraints and disabling unused track types.
- **S15.** [Media3 Player][S15] — per-player volume, surfaces, playback, and release behavior.
- **S16.** [Manage audio focus][S16] — focus lifecycle and target-API-35 eligibility.
- **S17.** [Android 17 background audio hardening][S17] — documented background-audio and user-initiated-service constraints. This citation does not assert the release status of a particular SDK build.
- **S18.** [Background playback with MediaSessionService][S18] — playback service, media notification, and service lifecycle.
- **S19.** [Foreground service types][S19] — mediaPlayback type, declarations, and boot-start restrictions.
- **S20.** [AOSP Surface and SurfaceHolder][S20] — output producer ownership and CPU Canvas handoff restrictions.
- **S21.** [AOSP SurfaceTexture][S21] — decoder-compatible texture input, frame notifications, and transforms.

[S01]: https://developer.android.com/reference/android/app/WallpaperManager
[S02]: https://developer.android.com/reference/android/service/wallpaper/WallpaperService.Engine
[S03]: https://developer.android.com/reference/android/service/wallpaper/WallpaperService
[S04]: https://developer.android.com/reference/android/app/wallpaper/WallpaperDescription.Builder
[S05]: https://developer.android.com/reference/android/view/Display
[S06]: https://developer.android.com/reference/android/os/PowerManager
[S07]: https://developer.android.com/training/data-storage/shared/documents-files
[S08]: https://developer.android.com/guide/components/intents-common
[S09]: https://developer.android.com/reference/android/content/Intent#EXTRA_LOCAL_ONLY
[S10]: https://developer.android.com/media/media3/exoplayer/supported-formats
[S11]: https://developer.android.com/media/platform/supported-formats
[S12]: https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work
[S13]: https://developer.android.com/reference/android/media/MediaCodecInfo
[S14]: https://developer.android.com/media/media3/exoplayer/track-selection
[S15]: https://developer.android.com/reference/androidx/media3/common/Player
[S16]: https://developer.android.com/media/optimize/audio-focus
[S17]: https://developer.android.com/about/versions/17/changes/bg-audio
[S18]: https://developer.android.com/media/media3/session/background-playback
[S19]: https://developer.android.com/develop/background-work/services/fgs/service-types
[S20]: https://source.android.com/docs/core/graphics/arch-sh
[S21]: https://source.android.com/docs/core/graphics/arch-st

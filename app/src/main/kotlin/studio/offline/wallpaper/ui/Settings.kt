package studio.offline.wallpaper.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.launch
import studio.offline.wallpaper.*
import studio.offline.wallpaper.data.*
import studio.offline.wallpaper.domain.*
import studio.offline.wallpaper.domain.Target
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import studio.offline.wallpaper.live.SoundState
import studio.offline.wallpaper.live.requestLockTile
import android.text.format.Formatter
import kotlinx.coroutines.*
import kotlin.math.roundToInt

@Composable fun SettingsPage() {
    val ui=LocalUi.current
    val prefs=LocalPrefs.current
    val sound by ui.app.playback.status.collectAsStateWithLifecycle()
    val everyWake = android.os.Build.VERSION.SDK_INT >= 34 &&
        LocalWorld.current.lib.applied.any { prefs.wakeEnabled(it) }
    Column {
        TitleBar(t("Settings","الإعدادات"))
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start=20.dp,end=20.dp,bottom=30.dp),
            verticalArrangement=Arrangement.spacedBy(14.dp)) {
            Panel {
                ItemRowUi(t("Wallpaper sound","صوت الخلفية"),soundSessionText(sound, everyWake),Glyph.SOUND,{ui.go(Screen.SOUND)})
                HorizontalDivider(color=Lines)
                ItemRowUi(t("Power and storage","الطاقة والتخزين"),energyLabel(prefs.energy),Glyph.LEAF,{ui.go(Screen.POWER)})
                HorizontalDivider(color=Lines)
                ItemRowUi(t("Profiles and schedules","الملفات والجداول"),icon=Glyph.CLOCK,onClick={ui.go(Screen.PROFILES)})
                HorizontalDivider(color=Lines)
                ItemRowUi(t("History","السجل"),icon=Glyph.ROTATE,onClick={ui.go(Screen.HISTORY)})
                HorizontalDivider(color=Lines)
                ItemRowUi(t("Backup and diagnostics","النسخ الاحتياطي والتشخيص"),icon=Glyph.SAVE,onClick={ui.go(Screen.BACKUP)})
            }
            Panel {
                Label(t("Language","اللغة"),size=17,weight=FontWeight.SemiBold)
                Choices(listOf("","en","ar"),prefs.language,{ when(it) {
                    "" -> t("System","النظام")
                    "ar" -> "العربية"
                    else -> "English"
                } }) { lang->ui.preference { it.copy(language=lang) } }
                Toggle(t("Reduce motion","تقليل الحركة"),prefs.reduceMotion,t("Keep video wallpapers on their poster frame.",
                    "تثبيت خلفيات الفيديو على لقطة ثابتة.")) {b->ui.preference {it.copy(reduceMotion=b)}}
            }
            Panel {
                ItemRowUi(t("Offline by design","مصمم للعمل دون اتصال"),
                    t("No account, ads, or internet permission. Files stay on this device. External file providers control their own connections.",
                    "بلا حساب أو إعلانات أو إذن إنترنت. تبقى الملفات على جهازك. يتحكم مزودو الملفات الخارجيون باتصالاتهم."),Glyph.LOCK)
            }
        }
    }
}
/** An automatic Lock wallpaper is ready even with no running audio service. */
@Composable private fun soundSessionText(state: SoundState, everyWake: Boolean): String {
    if (!everyWake) return soundText(state)
    return when {
        LocalPrefs.current.wakePaused -> t("Wake sound paused","صوت إيقاظ الشاشة متوقف مؤقتًا")
        state == SoundState.DENIED -> t("Android blocked playback. Try Resume sound.",
            "منع أندرويد التشغيل. جرّب استئناف الصوت.")
        state == SoundState.NO_FOCUS -> t("Audio was busy. Will try on the next wake.",
            "كان الصوت مشغولًا. سنحاول عند إيقاظ الشاشة مجددًا.")
        !LocalUi.current.app.playback.sessionActive -> t("Ready on every wake","جاهز عند كل إيقاظ للشاشة")
        else -> soundText(state)
    }
}

@Composable private fun soundText(s:SoundState) = when(s) {
    SoundState.OFF -> t("Off","متوقف")
    SoundState.PLAYING -> t("Playing","قيد التشغيل")
    SoundState.READY,SoundState.STARTING -> t("Ready for 30 seconds","جاهز لمدة ٣٠ ثانية")
    SoundState.QUIET -> t("Quiet hours","ساعات الهدوء")
    SoundState.PRIVATE_ONLY -> t("A private audio route is required.","يلزم مخرج صوت خاص.")
    SoundState.NO_FOCUS -> t("Audio focus unavailable. Resume when ready.","الصوت مشغول. استأنف عندما تكون جاهزًا.")
    SoundState.EXPIRED -> t("Session ended after 30 silent seconds.","انتهت الجلسة بعد ٣٠ ثانية من الصمت.")
    SoundState.DISCONNECTED -> t("Headphones disconnected","تم فصل السماعات")
    SoundState.DENIED -> t("Android or the player could not start sound.","تعذر تشغيل الصوت من النظام أو المشغل.")
    SoundState.PAUSED,SoundState.MUTED -> t("Muted","مكتوم")
}
@Composable private fun energyLabel(s:Energy)=when(s) {
    Energy.ECO -> t("Eco","توفير")
    Energy.BALANCED -> t("Balanced","متوازن")
    Energy.CUSTOM -> t("Custom","مخصص")
}

@Composable fun SoundPage() {
    val ui=LocalUi.current
    val prefs=LocalPrefs.current
    val w=LocalWorld.current
    val state by ui.app.playback.status.collectAsStateWithLifecycle()
    val active = w.lib.applied.filter { it.renderer == Renderer.LIVE && it.running }
    var selected by rememberSaveable { mutableStateOf(w.lib.draft.target) }
    val live = active.lastOrNull { it.plan.target.includes(selected) } ?: active.lastOrNull()
    val destinations = live?.soundDestinations(android.os.Build.VERSION.SDK_INT >= 34)
    val hasHome = destinations?.includes(Target.HOME) == true
    val hasLock = destinations?.includes(Target.LOCK) == true
    val homeEnabled = hasHome && prefs.soundEnabled(Target.HOME)
    val lockEnabled = hasLock && prefs.soundEnabled(Target.LOCK)
    val everyWake = hasLock && prefs.wakeEnabled(live)
    val armed = everyWake && !prefs.wakePaused
    val m=live?.let { a->w.eligible(w.lib.effective(a)).firstOrNull { it.key==a.deck.current } }
    val meta by key(m?.key, m?.revision, prefs.energy) {
        produceState<Info?>(null) { if (m?.video == true) value=ui.app.media.inspect(m) }
    }
    val plan = live?.let(w.lib::effective)
    val edit = m?.let { plan?.edit(it.key) }
    val blocked = when {
        m?.video != true -> t("Apply a video with audio to Home or Lock first. Preview sound is separate.",
            "عيّن أولًا فيديو بصوت على الشاشة الرئيسية أو شاشة القفل. صوت المعاينة منفصل.")
        destinations == null -> t("This phone can’t confirm the active screen. Lock sound needs Android 14 or newer and a verified live wallpaper.",
            "تعذّر تحديد الشاشة النشطة. يحتاج صوت القفل إلى أندرويد ١٤ أو أحدث وخلفية حية مؤكدة.")
        meta == null -> t("Checking video…","جارٍ فحص الفيديو…")
        meta?.motion != true -> issueText(meta?.issue ?: Issue.FORMAT)
        meta?.sound != true -> t("This video has no playable audio.","لا يحتوي هذا الفيديو على صوت قابل للتشغيل.")
        live?.deck?.videoPaused == true -> t("Resume the video below before starting sound.","استأنف الفيديو أدناه قبل تشغيل الصوت.")
        prefs.reduceMotion -> t("Turn off Reduce motion in Settings to play video and sound.",
            "أوقف تقليل الحركة في الإعدادات لتشغيل الفيديو والصوت.")
        plan?.asPoster == true || (plan?.mode != Mode.FIXED && plan?.policy == Policy.POSTERS) ->
            t("This collection uses still frames. Enable video playback for sound.",
                "تستخدم المجموعة لقطات ثابتة. فعّل تشغيل الفيديو لسماع الصوت.")
        edit?.mute == true -> t("This video is muted in Edit. Unmute it and update the wallpaper.",
            "هذا الفيديو مكتوم من التعديل. ألغِ الكتم وحدّث الخلفية.")
        (edit?.gain ?: plan?.volume ?: prefs.volume) == 0 -> if (edit?.gain != null || plan?.volume != null)
            t("Raise the custom video or profile volume to start sound.","ارفع مستوى الصوت المخصص للفيديو أو الملف الشخصي لتشغيل الصوت.")
        else t("Raise wallpaper volume to start sound.","ارفع مستوى صوت الخلفية لتشغيل الصوت.")
        else -> null
    }
    val support = blocked == null
    val preview=w.selected()
    var volume by remember { mutableFloatStateOf(prefs.volume.toFloat()) }
    LaunchedEffect(prefs.volume) {volume=prefs.volume.toFloat()}
    val player = ui.app.playback
    val enabledHere = homeEnabled || lockEnabled
    fun resume(forLock: Boolean) {
        if (!support) { ui.message="need_live"; return }
        if (ui.activity?.hasWindowFocus() == true) {
            player.requestSound(ui.app)
            ui.message = if (forLock) "lock_session" else "session"
        }
    }
    fun setWake(enabled: Boolean) {
        val entry = live ?: return
        if (enabled && !support) return
        ui.scope.launch {
            ui.repo.configure { it.withWakeSound(entry, enabled) }
            player.wakeSettingChanged()
            if (enabled) ui.message = "wake_sound"
        }
    }
    fun setScreen(screen: Target, enabled: Boolean) {
        if (enabled && !support) return
        ui.scope.launch {
            ui.repo.configure { it.withSound(screen, enabled) }
            val config = ui.repo.config
            val any = active.any { a ->
                val allowed = a.soundDestinations(android.os.Build.VERSION.SDK_INT >= 34)
                allowed != null && config.soundWanted && (config.soundScreens.mask and allowed.mask) != 0
            }
            when {
                !any -> player.stopSound()
                enabled -> resume(screen == Target.LOCK)
                else -> player.updateGain()
            }
        }
    }
    Page(t("Wallpaper sound","صوت الخلفية"),ui::close) {
        if (active.size > 1) {
            Segments(active.map { it.plan.target }, live?.plan?.target ?: Target.HOME,
                { targetText(it) }, ::targetGlyph) { selected = it }
        }
        Panel {
            val sessionText = soundSessionText(state, everyWake)
            ItemRowUi(t("Sound session","جلسة الصوت"),sessionText,if(player.sessionActive || armed)Glyph.SOUND else Glyph.MUTE)
            if (hasHome || !hasLock) {
                Toggle(if (hasLock) t("Home screen sound","صوت الشاشة الرئيسية")
                    else t("Enable wallpaper sound","تفعيل صوت الخلفية"),
                    homeEnabled, enabled = support && hasHome || homeEnabled) { setScreen(Target.HOME, it) }
            }
            if (hasLock) {
                Toggle(t("Lock screen sound","صوت شاشة القفل"), lockEnabled,
                    t("Plays the video’s audio while the Lock screen is visible.",
                        "يشغّل صوت الفيديو عند ظهور شاشة القفل."),
                    enabled = support || lockEnabled) { setScreen(Target.LOCK, it) }
                Toggle(t("Play on every wake","التشغيل عند كل إيقاظ للشاشة"), everyWake,
                    t("Start sound each time the Lock video appears. No time limit. Sound stops on unlock or screen off.",
                        "شغّل الصوت كلما ظهر فيديو القفل دون مهلة زمنية. يتوقف عند فتح القفل أو إطفاء الشاشة."),
                    enabled = (support && live?.needsReview == false) || everyWake, set = ::setWake)
            }
            if (blocked != null) {
                Note(blocked)
                if (m?.video != true && preview?.video == true) ActionButton(t("Open preview","فتح المعاينة"),
                    {ui.go(Screen.EDIT)},Modifier.fillMaxWidth(),Glyph.PLAY,false)
            }
            if (everyWake && !player.sessionActive && prefs.wakePaused && support) {
                ActionButton(t("Resume on every wake","استئناف التشغيل عند كل إيقاظ"),
                    { setWake(true) },Modifier.fillMaxWidth(),Glyph.SOUND)
            } else if (enabledHere && !player.sessionActive && support &&
                (!everyWake || homeEnabled || state == SoundState.DENIED)) {
                ActionButton(t("Resume sound","استئناف الصوت"),
                    { resume(lockEnabled && !homeEnabled) },Modifier.fillMaxWidth(),Glyph.SOUND)
            }
            if (player.sessionActive) Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                ActionButton(if(player.isMuted)t("Unmute","إلغاء الكتم") else t("Mute","كتم"),{
                    player.mute(!player.isMuted)
                },Modifier.weight(1f),primary=false)
                ActionButton(t("Stop","إيقاف"),{player.stopByUser()},Modifier.weight(1f),primary=false)
            }
            if (lockEnabled && support && !everyWake) {
                Note(t("Lock your phone and wake the screen within 30 seconds. After a longer pause, tap Resume sound.",
                    "اقفل الهاتف ثم أيقظ الشاشة خلال ٣٠ ثانية. بعد توقف أطول، اضغط استئناف الصوت."))
            }
            if(live!=null && m?.video==true) Toggle(t("Pause video","إيقاف الفيديو مؤقتًا"),live.deck.videoPaused,
                t("Rotation keeps its own setting.","التبديل له إعداد مستقل.")) {ui.step(live,Action.TOGGLE_VIDEO)}
        }
        Panel {
            Label(t("Wallpaper volume","مستوى صوت الخلفية")+"  ${volume.roundToInt()}%",weight=FontWeight.Bold,size=17)
            Slider(volume,{volume=it},valueRange=0f..100f,onValueChangeFinished={
                ui.preference { it.copy(volume=volume.roundToInt()) }
            })
            Note(t("Only the wallpaper player changes. The system media volume still limits loudness.",
                "يتغير مستوى مشغل الخلفية فقط. يبقى مستوى صوت النظام هو الحد الأعلى."))
            Toggle(t("Headphones only","السماعات فقط"),prefs.headphonesOnly,
                if(android.os.Build.VERSION.SDK_INT<33)t("Routing cannot be verified on this Android version. Enabling this keeps audio silent.",
                    "لا يمكن التحقق من مسار الصوت في هذا الإصدار. سيبقى الصوت مكتومًا عند التفعيل.")
                else t("Stay silent when the route cannot be verified.","يبقى الصوت مكتومًا إن تعذر التأكد من المخرج.")) { yes->
                ui.preference {it.copy(headphonesOnly=yes)}
            }
            Toggle(t("Quiet hours","ساعات الهدوء"),prefs.quiet!=null) { yes->ui.preference {it.copy(quiet=if(yes) Period() else null)} }
            prefs.quiet?.let { window->TimeWindow(window) { next->ui.preference { it.copy(quiet=next) } } }
        }
        if (hasLock && lockEnabled && android.os.Build.VERSION.SDK_INT >= 34) {
            Panel {
                Label(t("Quick Settings","الإعدادات السريعة"),size=17,weight=FontWeight.SemiBold)
                Note(t("Anyone who can open Quick Settings on your locked phone can use this tile to play or stop the video’s sound.",
                    "يمكن لأي شخص يفتح الإعدادات السريعة والهاتف مقفل تشغيل صوت الفيديو أو إيقافه من هذا الزر."))
                if (prefs.lockTile) {
                    Toggle(t("Allow Lock sound tile","السماح بزر صوت القفل"),true,
                        t("Tap Lock sound in Quick Settings, then close the panel to see the video.",
                            "اضغط صوت القفل في الإعدادات السريعة ثم أغلق اللوحة لمشاهدة الفيديو.")) {
                        player.removeTile()
                        ui.preference { it.copy(lockTile = false) }
                    }
                } else {
                    ActionButton(t("Add Lock sound tile","إضافة زر صوت القفل"), {
                        ui.activity?.let { activity ->
                            requestLockTile(activity) { added ->
                                ui.message = if (added) "tile_ready" else "tile_skipped"
                            }
                        }
                    },Modifier.fillMaxWidth(), Glyph.SOUND, primary=false, enabled = support)
                }
            }
        }
        if (everyWake) Note(t("Wake sound skips calls and other media. Stop or mute pauses future wakes. Quiet hours and headphones only still apply.",
            "لن يعمل صوت القفل أثناء المكالمات أو تشغيل وسائط أخرى. عند كتم الصوت أو إيقافه، يتوقف التشغيل التلقائي حتى تستأنفه. تظل ساعات الهدوء وخيار السماعات فقط ساريين."))
        else Note(t("Sound stops when the wallpaper is hidden. Manual sessions end after 30 silent seconds.",
            "يتوقف الصوت عند اختفاء الخلفية. تنتهي الجلسات اليدوية بعد ٣٠ ثانية من الصمت."))
    }
}

@Composable fun StoragePage() {
    val ui=LocalUi.current
    val prefs=LocalPrefs.current
    val world=LocalWorld.current
    var cache by remember { mutableLongStateOf(0) }
    var imports by remember { mutableLongStateOf(0) }
    fun refresh() {
        ui.scope.launch {
            cache=withContext(Dispatchers.IO) {ui.app.media.bytes()}
            imports=withContext(Dispatchers.IO) {ui.app.media.imports.listFiles()?.sumOf {it.length()} ?:0}
        }
    }
    LaunchedEffect(world.lib.sources,prefs.cacheMiB) {refresh()}
    Page(t("Power and storage","الطاقة والتخزين"),ui::close) {
        Panel {
            Choices(Energy.entries,prefs.energy,{energyLabel(it)}) { e->
                ui.preference {it.copy(energy=e,protectBattery=true,threshold=20)}
            }
            Note(if(prefs.energy==Energy.ECO) t("Up to 720p at 30 fps. Larger videos use a still frame.","حتى 720p بمعدل ٣٠ إطارًا. تستخدم الفيديوهات الأكبر لقطة ثابتة.")
            else t("Up to 1080p at 30 fps with hardware decoding. Demanding clips use a poster.",
                "حتى 1080p بمعدل ٣٠ إطارًا مع فك ترميز عتادي. تستخدم المقاطع الثقيلة لقطة ثابتة."))
            Toggle(t("Respect Battery Saver","مراعاة توفير الطاقة"),prefs.protectBattery) { yes->
                ui.preference {it.copy(energy=Energy.CUSTOM,protectBattery=yes)}
            }
            if(prefs.protectBattery) {
                Label(t("Low battery threshold","حد البطارية المنخفضة"))
                Choices(listOf(10,15,20,25,30,40),prefs.threshold,{"$it%"}) { x-> ui.preference {it.copy(energy=Energy.CUSTOM,threshold=x)} }
                Note(t("Motion resumes above ${prefs.threshold+5}%.","تستأنف الحركة فوق ${prefs.threshold+5}٪."))
            }
            Toggle(t("Video only while charging","تشغيل الفيديو أثناء الشحن فقط"),prefs.chargingOnly){yes->ui.preference {it.copy(chargingOnly=yes)}}
            Toggle(t("Daily folder refresh","تحديث المجلدات يوميًا"),prefs.refreshDaily,
                t("Optional and approximate. No continuous scanning.","اختياري وتقريبي دون فحص مستمر.")) {yes->
                ui.repo.task { ui.repo.configure {it.copy(refreshDaily=yes)};ui.app.control.schedule() }
            }
        }
        Panel {
            Section(t("Storage","التخزين"))
            Label(t("Preview cache","ذاكرة المعاينات")+" · "+Formatter.formatFileSize(ui.app,cache))
            Choices(listOf(32,64,128,256,512),prefs.cacheMiB,{"$it MB"}) { cap->
                ui.repo.task {ui.repo.configure {it.copy(cacheMiB=cap)};ui.app.media.enforceLimit()}
            }
            ActionButton(t("Clear preview cache","مسح ذاكرة المعاينات"),{
                ui.scope.launch { withContext(Dispatchers.IO){ui.app.media.clear()};refresh() }
            },Modifier.fillMaxWidth(),Glyph.TRASH,false)
            HorizontalDivider(color=Lines)
            Label(t("Offline copies","النسخ المحلية")+" · "+Formatter.formatFileSize(ui.app,imports))
            Note(t("Remove copies individually in Library → Sources. Clearing cache keeps all copies.",
                "احذف النسخ بشكل منفرد في المكتبة ثم المصادر. مسح الذاكرة المؤقتة لا يمس النسخ."))
        }
    }
}

@Composable fun BackupPage() {
    val ui=LocalUi.current
    val w=LocalWorld.current
    val log by produceState(initialValue=emptyList<String>()) { value=withContext(Dispatchers.IO){ ui.repo.diagnostics.read() } }
    Page(t("Backup and diagnostics","النسخ الاحتياطي والتشخيص"),ui::close) {
        Panel {
            Label(t("Local settings file","ملف الإعدادات المحلي"),size=18,weight=FontWeight.Bold)
            Note(t("Includes collection names, file references and profiles. No media files. Keep the JSON private. Imported schedules stay off until re-enabled.",
                "يتضمن أسماء المجموعات ومراجع الملفات والملفات الشخصية دون الوسائط. احتفظ بخصوصية الملف. تبقى الجداول المستوردة متوقفة حتى تفعيلها."))
            ActionButton(t("Export settings","تصدير الإعدادات"),{ui.browse(Select.EXPORT)},Modifier.fillMaxWidth(),Glyph.SAVE)
            ActionButton(t("Import settings","استيراد الإعدادات"),{ui.browse(Select.IMPORT)},Modifier.fillMaxWidth(),Glyph.UP,false)
        }
        Panel {
            Label(t("Device status","حالة الجهاز"),size=18,weight=FontWeight.Bold)
            Note("Android ${android.os.Build.VERSION.RELEASE} · API ${android.os.Build.VERSION.SDK_INT}")
            Note(t("Live lock screen support depends on Android’s picker.","دعم الخلفيات الحية للقفل يعتمد على منتقي أندرويد."))
            val video=w.selected()?.takeIf {it.video}
            if(video!=null) {
                val info by produceState<Info?>(null,video.revision){value=ui.app.media.inspect(video)}
                info?.let { Note("${it.codec}  ${it.fps} fps  ${it.device}");Note(issueText(it.issue)) }
            }
            Note(t("Decoder in use","فك الترميز قيد الاستخدام")+"  "+if(ui.app.playback.hasDecoder)"1" else "0")
            Note(t("Local event history","سجل الأحداث المحلي"))
            if(log.isEmpty()) Note(t("No recorded events","لا توجد أحداث مسجلة"))
            val dates=remember { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.MEDIUM) }
            log.filter(String::isNotBlank).take(12).forEach { line ->
                val time=line.substringBefore(' ').toLongOrNull()
                val event=line.substringAfter("  ").trim()
                val platform=when {
                    event.startsWith("applied_NATIVE_") -> t("Still wallpaper applied","تم تعيين خلفية ثابتة")
                    event.startsWith("applied_LIVE_") -> t("Live wallpaper applied","تم تعيين خلفية حية")
                    else -> null
                }
                val screen=Target.entries.firstOrNull { event.endsWith("_"+it.name) }
                val title=if(platform!=null && screen!=null) platform+" · "+targetText(screen) else event
                Column {
                    Label(title,size=14)
                    if(time!=null) Label(dates.format(java.util.Date(time)),size=12,color=Muted)
                }
            }
            Note(t("The event file includes times and status codes. It omits filenames and paths.",
                "يتضمن السجل الأوقات ورموز الحالة دون أسماء الملفات أو مساراتها."))
            ActionButton(t("Export event history","تصدير سجل الأحداث"),{ui.browse(Select.EVENTS)},Modifier.fillMaxWidth(),Glyph.SAVE,false)
        }
        ActionButton(t("Reset preferences","إعادة ضبط التفضيلات"),{ ui.modal=Modal.RESET },Modifier.fillMaxWidth(),Glyph.ROTATE,false,danger=true)
    }
}

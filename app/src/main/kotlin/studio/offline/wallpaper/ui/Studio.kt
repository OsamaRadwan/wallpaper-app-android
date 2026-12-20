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
import android.app.Activity
import android.app.WallpaperManager
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import studio.offline.wallpaper.live.SoundState
import java.util.Locale

enum class Screen { SOURCES, EDIT, DETAIL, COLOR, SOUND, POWER, BACKUP, PROFILES, HISTORY }
enum class Modal { ADD, APPLY, LIVE_FALLBACK, LINKED, DELETE_ALBUM, NEW_ALBUM, RENAME, IMPORT, RESET }
enum class Select { FILES, FOLDER, COPY, EXPORT, IMPORT, EVENTS }

@Stable
class Ui(val app:WallpaperApp,val scope:CoroutineScope) {
    var activity:Activity?=null
    val repo get()=app.repo
    val stack=mutableStateListOf<Screen>()
    var tab by mutableStateOf(Tab.STUDIO)
    var modal by mutableStateOf<Modal?>(null)
    var message by mutableStateOf<String?>(null)
    var inspectKey by mutableStateOf("")
    var addTo by mutableStateOf("personal")
    var repair by mutableStateOf<String?>(null)
    var select by mutableStateOf(Select.FILES)
    var showGuide by mutableStateOf(true)
    var export by mutableStateOf<Transfer?>(null)
    var importing by mutableStateOf(false)
    var targetPlan by mutableStateOf<Plan?>(null)

    var picker: (Intent)->Unit = {}
    var livePicker: (Intent)->Unit = {}
    fun go(screen:Screen) { if(stack.lastOrNull()!=screen) stack.add(screen) }
    fun close() { if(stack.isNotEmpty()) stack.removeAt(stack.lastIndex) }
    fun switch(to:Tab) { stack.clear();tab=to }
    fun change(f:(Library)->Library) { repo.task { repo.mutate(f) } }
    fun draft(f:(Plan)->Plan)=change { it.copy(draft=f(it.draft)) }
    fun preference(f:(Prefs)->Prefs) { repo.task { repo.configure(f) } }
    fun choose(m:Media,home:Boolean=true) {
        draft { p->p.copy(selected=m.key,mode=Mode.FIXED,asPoster=false,favoritesOnly=false) }
        if(home) switch(Tab.STUDIO)
    }
    fun setAlbum(album:Album) {
        val m=repo.state.resolve(album.id).firstOrNull()
        addTo=album.id
        draft { it.copy(album=album.id,selected=m?.key.orEmpty(),mode=Mode.FIXED,favoritesOnly=false,asPoster=false) }
    }
    fun favorite(id:String)=change { it.copy(favorites=if(id in it.favorites) it.favorites-id else it.favorites+id) }
    fun add(id:String=repo.state.lib.draft.album) {
        addTo=if(id=="starter") "personal" else id
        modal=Modal.ADD
    }
    fun browse(type:Select,source:String?=null) {
        modal=null;select=type;repair=source
        val i=when(type) {
            Select.FOLDER -> Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
            Select.EVENTS -> Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain").putExtra(Intent.EXTRA_TITLE,"wallpaper-events.txt")
            Select.EXPORT -> Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json").putExtra(Intent.EXTRA_TITLE,"wallpapers.json")
            Select.IMPORT -> Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
            else -> Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES,arrayOf("image/*","video/*"))
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,source==null)
        }
        i.putExtra(Intent.EXTRA_LOCAL_ONLY,true)
        if(type in listOf(Select.FILES,Select.FOLDER))
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        runCatching { picker(i) }.onFailure { message="no_picker" }
    }
    fun picked(result:ActivityResult) {
        if (result.resultCode!=Activity.RESULT_OK) return
        val data=result.data ?:return
        val urls=buildList {
            data.data?.let { add(it) }
            data.clipData?.let { clip -> repeat(clip.itemCount) { clip.getItemAt(it).uri?.let { uri -> add(uri) } } }
        }.distinct().filter { it.scheme=="content" }
        if (urls.isEmpty()) { message="unsupported";return }
        val mode=select;val id=addTo;val src=repair
        scope.launch {
            importing=true
            try {
                val resultFile=withContext(Dispatchers.IO) {
                    when(mode) {
                        Select.FOLDER -> app.sources.addTree(id,urls.first(),data.flags,src)
                        Select.FILES,Select.COPY -> app.sources.addFiles(id,urls,data.flags,mode==Select.COPY,src)
                        Select.EVENTS -> app.contentResolver.openOutputStream(urls.first(),"wt")?.use {
                            repo.diagnostics.export(it)
                        } ?: error("destination")
                        Select.EXPORT -> Backup.write(app,urls.first())
                        Select.IMPORT -> return@withContext Backup.read(app,urls.first())
                    }
                    null
                }
                when(mode) {
                    Select.EVENTS -> message="events_saved"
                    Select.EXPORT -> message="exported"
                    Select.IMPORT -> { export=resultFile;modal=Modal.IMPORT }
                    else -> if (src==null) switch(if(mode==Select.FOLDER || urls.size>1) Tab.LIBRARY else Tab.STUDIO)
                }
            } catch(e:Exception) {
                app.repo.task { repo.diagnostics.log("document",e) }
                message=if(mode==Select.IMPORT) "invalid_backup" else "operation_failed"
            } finally { importing=false }
        }
    }
    fun ask(p:Plan) {
        targetPlan=p
        modal=Modal.APPLY
    }
    fun apply(p:Plan, updateId:String? = null, lockPicker: Intent? = null) {
        modal=null
        scope.launch {
            val result=app.control.begin(p,updateId,pickLock = lockPicker != null)
            if (result == ResultCode.PICK_LOCK) {
                // This picker returns through multiple activities and may return
                // RESULT_CANCELED even after a successful set. Verify on bind/resume.
                try { checkNotNull(activity).startActivity(checkNotNull(lockPicker)) }
                catch (_: Exception) {
                    app.control.abandonLockSetup()
                    modal = Modal.LIVE_FALLBACK
                }
            } else if(result==ResultCode.PENDING) {
                try { livePicker(app.control.liveIntent()) }
                catch (_:Exception) {
                    try { livePicker(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)) }
                    catch (_:Exception) {
                        app.control.finishLive(false)
                        modal=Modal.LIVE_FALLBACK
                    }
                }
            } else if (result==ResultCode.UNSUPPORTED) modal=Modal.LIVE_FALLBACK
            else completed(result)
        }
    }
    fun completed(result:ResultCode) {
        if(result in setOf(ResultCode.SUCCESS,ResultCode.UNVERIFIED,ResultCode.LINKED,ResultCode.LOCK_READY)) switch(Tab.STUDIO)
        if(result!=ResultCode.LINKED) message=result.name
    }
    fun step(active:Applied,action:Action,until:Long=0) {
        scope.launch {
            val result=runCatching { app.control.advance(active.id,action,until) }.getOrDefault(ResultCode.FAILED)
            if(result!=ResultCode.SUCCESS) message=result.name
        }
    }
}

val LocalUi=staticCompositionLocalOf<Ui> { error("No activity") }
val LocalWorld=compositionLocalOf { World() }
val LocalPrefs=compositionLocalOf { Prefs() }
val LocalPlan: Plan @Composable get() = LocalWorld.current.lib.draft

@Composable
fun WallpaperStudio() {
    val app=LocalContext.current.app
    val scope=rememberCoroutineScope()
    val ctx=LocalContext.current
    val saved=remember(scope) {
        androidx.compose.runtime.saveable.Saver<Ui,android.os.Bundle>(save={ u ->
            android.os.Bundle().apply {
                putString("tab",u.tab.name);putStringArrayList("pages",ArrayList(u.stack.map { it.name }))
                putString("select",u.select.name);putString("album",u.addTo);putString("repair",u.repair)
                putString("inspect",u.inspectKey)
            }
        },restore={ b->Ui(app,scope).apply {
            tab=Tab.valueOf(b.getString("tab","STUDIO"))
            stack.addAll(b.getStringArrayList("pages").orEmpty().map(Screen::valueOf))
            select=Select.valueOf(b.getString("select","FILES"))
            addTo=b.getString("album","personal");repair=b.getString("repair");inspectKey=b.getString("inspect","")
        }})
    }
    val ui=rememberSaveable(saver=saved) { Ui(app,scope) }
    ui.activity=ctx as? Activity
    val w by app.repo.world.collectAsStateWithLifecycle()
    val prefs by app.repo.prefs.collectAsStateWithLifecycle()
    val busy by app.control.busy.collectAsStateWithLifecycle()
    val openFailed by app.repo.openFailed.collectAsStateWithLifecycle()
    val ar=prefs.language.ifBlank { LocalConfiguration.current.locales[0].language }=="ar"
    val snackbar=remember { SnackbarHostState() }
    val docs=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { ui.picked(it) }
    val live=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result->
        // Applying a wallpaper can recreate the activity as Android changes its system colors.
        app.scope.launch { ui.completed(app.control.finishLive(result.resultCode==Activity.RESULT_OK)) }
    }
    SideEffect { ui.picker={ docs.launch(it) };ui.livePicker={ live.launch(it) } }
    LaunchedEffect(ui) { app.repo.errors.collectLatest { ui.message=it } }
    val lockOutcome by app.control.lockOutcome.collectAsStateWithLifecycle(
        minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
    LaunchedEffect(lockOutcome, w.loaded) {
        if (w.loaded) lockOutcome?.let {
            if (app.control.lockOutcome.compareAndSet(it, null)) ui.completed(it)
        }
    }
    LaunchedEffect(w.lib.linkNotice) {
        val link=w.lib.linkNotice ?: return@LaunchedEffect
        if(w.lib.applied.any { it.id==link.assignmentId && it.running && it.plan.target==Target.BOTH }) {
            ui.switch(Tab.STUDIO)
            ui.modal=Modal.LINKED
        }
    }
    BackHandler(ui.stack.isNotEmpty() || ui.tab!=Tab.STUDIO) {
        if(ui.stack.isNotEmpty()) ui.close() else ui.switch(Tab.STUDIO)
    }
    CompositionLocalProvider(LocalUi provides ui,LocalWorld provides w,LocalPrefs provides prefs,LocalArabic provides ar,
        LocalLayoutDirection provides (if(ar) LayoutDirection.Rtl else LayoutDirection.Ltr)) {
        MaterialTheme(colorScheme=Skin) {
            Box(Modifier.fillMaxSize().background(Base)) {
                val page=ui.stack.lastOrNull()
                val full=page==Screen.EDIT
                val orient=LocalWindowInfo.current.containerSize.width>=with(LocalDensity.current) {680.dp.roundToPx()}
                Row(Modifier.fillMaxSize().then(if(full) Modifier else Modifier.safeDrawingPadding()).imePadding()) {
                    if(orient && page==null) Navigation(true)
                    Column(Modifier.weight(1f).fillMaxHeight(),horizontalAlignment=Alignment.CenterHorizontally) {
                        Box(Modifier.weight(1f).widthIn(max=if(full) Dp.Unspecified else 850.dp).fillMaxWidth()) {
                            if(openFailed) Column(Modifier.align(Alignment.Center).padding(24.dp),
                                verticalArrangement=Arrangement.spacedBy(18.dp)) {
                                Label(t("Couldn’t open the library","تعذّر فتح المكتبة"),size=23,weight=FontWeight.Bold)
                                Note(t("Check available storage and try again. Your files are unchanged.",
                                    "تحقق من مساحة التخزين المتاحة وحاول مجددًا. لم تتغير ملفاتك."))
                                ActionButton(t("Try again","إعادة المحاولة"),{
                                    if(app.repo.retryOpen()) app.connectCatalog()
                                },Modifier.fillMaxWidth())
                            } else if(!w.loaded) CircularProgressIndicator(Modifier.align(Alignment.Center))
                            else key(page ?: ui.tab) {
                                when(page) {
                                    Screen.SOURCES -> SourcePage()
                                    Screen.EDIT -> PreviewPage()
                                    Screen.DETAIL -> DetailsPage()
                                    Screen.COLOR -> ColorPage()
                                    Screen.SOUND -> SoundPage()
                                    Screen.POWER -> StoragePage()
                                    Screen.BACKUP -> BackupPage()
                                    Screen.PROFILES -> ProfilePage()
                                    Screen.HISTORY -> HistoryPage()
                                    null -> when(ui.tab) {
                                        Tab.STUDIO -> Dashboard()
                                        Tab.LIBRARY -> LibraryPage()
                                        Tab.AUTOMATION -> RotationPage()
                                        Tab.SETTINGS -> SettingsPage()
                                    }
                                }
                            }
                        }
                        if(!orient && page==null) Navigation(false)
                    }
                }
                if (busy || ui.importing) {
                    Box(Modifier.fillMaxSize().background(Ink.copy(.18f)).clickable(enabled=true) {},
                        contentAlignment=Alignment.Center) {
                        Surface(shape=RoundedCornerShape(18.dp),color=Paper) {
                            Row(Modifier.padding(20.dp),verticalAlignment=Alignment.CenterVertically,
                                horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                                CircularProgressIndicator(Modifier.size(22.dp),strokeWidth=2.dp)
                                Label(if(busy)t("Applying wallpaper…","جارٍ تعيين الخلفية…") else t("Preparing files…","جارٍ تحضير الملفات…"))
                            }
                        }
                    }
                }
                SnackbarHost(snackbar,Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom=86.dp))
                val copy=ui.message?.let { feedback(it) }
                LaunchedEffect(copy) {
                    if(copy!=null) {
                        snackbar.currentSnackbarData?.dismiss()
                        snackbar.showSnackbar(copy)
                        ui.message=null
                    }
                }
                Modals()
            }
        }
    }
}

@Composable private fun Navigation(wide:Boolean) {
    val ui=LocalUi.current
    @Composable fun Entry(tab:Tab) {
        val chosen=tab==ui.tab
        val (icon,label)=when(tab) {
            Tab.STUDIO->Glyph.STUDIO to t("Studio","الاستوديو")
            Tab.LIBRARY->Glyph.LIBRARY to t("Library","المكتبة")
            Tab.AUTOMATION->Glyph.ROTATE to t("Rotation","التبديل")
            Tab.SETTINGS->Glyph.SETTINGS to t("Settings","الإعدادات")
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).semantics { selected=chosen }
            .clickable(role=Role.Tab) { ui.switch(tab) }.padding(vertical=7.dp),
            horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(3.dp)) {
            val color=if(chosen) Accent else Muted
            Box(Modifier.size(55.dp,32.dp).background(if(chosen) Soft else Color.Transparent,CircleShape),
                contentAlignment=Alignment.Center) { Mark(icon,color,22) }
            Label(label,weight=if(chosen) FontWeight.Bold else FontWeight.Medium,color=color,size=12)
        }
    }
    if(wide) Column(Modifier.width(92.dp).fillMaxHeight().background(Paper).verticalScroll(rememberScrollState()).padding(top=20.dp)) {
        Tab.entries.forEach { Entry(it) }
    } else Column(Modifier.background(Paper)) {
        HorizontalDivider(color=Lines)
        Row(Modifier.fillMaxWidth().padding(horizontal=6.dp)) {
            Tab.entries.forEach { Box(Modifier.weight(1f)) { Entry(it) } }
        }
    }
}

@Composable fun feedback(msg:String)=when(msg) {
    "SUCCESS" -> t("Wallpaper applied","تم تعيين الخلفية")
    "LOCK_READY" -> t("Lock screen updated. Home is unchanged.","تغيرت خلفية القفل فقط. بقيت خلفية الرئيسية كما هي.")
    "LOCK_UNCONFIRMED" -> t("Couldn’t verify Lock only. Check both screens in Wallpaper & style.",
        "تعذر التأكد من تعيين خلفية القفل وحدها. تحقق من الشاشتين في الخلفية والنمط.")
    "UNVERIFIED" -> t("Check the selected screens in Android. Assignment could not be verified.","تحقق من الشاشات المحددة في أندرويد. لم نتمكن من التأكد من التعيين.")
    "CANCELED" -> t("Canceled. Your previous settings are unchanged.","تم الإلغاء. لم تتغير الإعدادات السابقة.")
    "NO_SOURCE","repair" -> t("No readable item. Check sources or select another file.","لا يوجد ملف قابل للقراءة. تحقق من المصادر أو حدد ملفًا آخر.")
    "POLICY" -> t("This device blocks wallpaper changes.","هذا الجهاز يمنع تغيير الخلفية.")
    "REPLACED" -> t("Changed outside the app. Reapply to resume.","تم التغيير خارج التطبيق. أعد التعيين للاستئناف.")
    "WRONG_MODE" -> t("Choose a still frame or apply a live wallpaper.","اختر لقطة ثابتة أو عيّن خلفية حية.")
    "events_saved" -> t("Event history exported","تم تصدير سجل الأحداث")
    "exported" -> t("Settings exported","تم تصدير الإعدادات")
    "imported" -> t("Imported as drafts. Reconnect missing sources.","تم الاستيراد كمسودات. أعد ربط المصادر المفقودة.")
    "copy_failed" -> t("Copy failed. Check free space and download the file locally first.","فشل النسخ. تحقق من المساحة ونزّل الملف محليًا أولاً.")
    "tree_permission" -> t("Choose a local subfolder with permanent read access.","اختر مجلدًا فرعيًا محليًا متاحًا للقراءة الدائمة.")
    "unsupported" -> t("Select a local image or video.","اختر صورة أو فيديو محليًا.")
    "invalid_backup" -> t("This settings file is invalid or too large.","ملف الإعدادات غير صالح أو كبير جدًا.")
    "saved" -> t("Draft saved. Apply when ready.","تم حفظ المسودة. عيّنها عندما تكون جاهزًا.")
    "need_live" -> t("Apply a live video first, or start from its preview.","عيّن فيديو حيًا أولاً أو ابدأ من المعاينة.")
    "session" -> t("Return to Home within 30 seconds for sound.","عُد إلى الرئيسية خلال ٣٠ ثانية لتشغيل الصوت.")
    "lock_session" -> t("Lock and wake within 30 seconds, or turn on Play on every wake.","اقفل الهاتف وأيقظه خلال ٣٠ ثانية أو فعّل التشغيل عند كل إيقاظ للشاشة.")
    "wake_sound" -> t("Ready for every wake. No time limit.","جاهز عند كل إيقاظ للشاشة دون مهلة زمنية.")
    "tile_ready" -> t("Lock sound is available in Quick Settings.","زر صوت القفل متاح في الإعدادات السريعة.")
    "tile_skipped" -> t("Tile not enabled. You can still resume sound here.","لم يُفعّل الزر. يمكنك استئناف الصوت هنا.")
    else -> t("Could not finish. Check access and try again.","تعذر الإكمال. تحقق من الصلاحيات وأعد المحاولة.")
}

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
import kotlinx.coroutines.*
import studio.offline.wallpaper.domain.State as SourceState

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun Modals() {
    val ui=LocalUi.current
    val w=LocalWorld.current
    val close={ ui.modal=null }
    val album=w.album(w.lib.draft.album) ?: w.lib.albums.first()
    when(ui.modal) {
        Modal.ADD -> ModalBottomSheet(onDismissRequest=close,containerColor=Paper,
            sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start=22.dp,end=22.dp,bottom=30.dp),
                verticalArrangement=Arrangement.spacedBy(9.dp)) {
                Label(t("Add to library","إضافة إلى المكتبة"),weight=FontWeight.Bold,size=24)
                val dest=w.album(ui.addTo)
                if(dest!=null) Note(dest.label())
                ItemRowUi(t("Select media","تحديد وسائط"),t("Choose one or more photos and videos","اختر صورة أو فيديو أو عدة ملفات"),Glyph.STUDIO,{ui.browse(Select.FILES)})
                ItemRowUi(t("Add folder","إضافة مجلد"),t("Follow new files in a local folder","متابعة الملفات الجديدة في مجلد محلي"),Glyph.FOLDER,{ui.browse(Select.FOLDER)})
                ItemRowUi(t("Keep an offline copy","الاحتفاظ بنسخة محلية"),
                    t("Copy selected files into app storage","نسخ الملفات المحددة إلى مساحة التطبيق"),Glyph.SAVE,{ui.browse(Select.COPY)})
                ItemRowUi(t("Create color","إنشاء لون"),t("Solid color or a gradient","لون واحد أو تدرج"),Glyph.COLOR,{close();ui.go(Screen.COLOR)})
                HorizontalDivider(color=Lines)
                ItemRowUi(t("New collection","مجموعة جديدة"),icon=Glyph.PLUS,onClick={ui.modal=Modal.NEW_ALBUM})
                Note(t("Use locally available files. A cloud file provider may use its own network connection.",
                    "استخدم الملفات المتاحة محليًا. قد يتصل مزود الملفات السحابية بالشبكة."))
            }
        }
        Modal.LINKED -> {
            val link=w.lib.linkNotice ?: return
            val prior=link.previousLock
            val acknowledge={
                close()
                ui.change { lib-> if(lib.linkNotice==link) lib.copy(linkNotice=null) else lib }
            }
            AlertDialog(onDismissRequest=acknowledge,
                title={Text(t("Android linked both screens","ربط أندرويد الشاشتين"))},
                text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(14.dp)) {
                    Note(t("The live wallpaper now covers Home and Lock. To separate them, set a still image on Lock.",
                        "تظهر الخلفية الحية الآن على الرئيسية والقفل. لفصلهما، عيّن صورة ثابتة للقفل."))
                    if(prior!=null) ActionButton(t("Restore previous Lock image","استعادة صورة القفل السابقة"),
                        {ui.ask(prior)},Modifier.fillMaxWidth(),Glyph.UNDO)
                    ActionButton(t("Choose a Lock image","اختيار صورة للقفل"),{
                        acknowledge()
                        ui.draft { it.copy(mode=Mode.FIXED,target=Target.LOCK,asPoster=false,favoritesOnly=false) }
                        ui.switch(Tab.LIBRARY)
                    },Modifier.fillMaxWidth(),Glyph.STUDIO,false)
                }},
                confirmButton={TextButton(onClick=acknowledge){Text(t("Keep both","إبقاء الشاشتين"))}})
        }
        Modal.APPLY,Modal.LIVE_FALLBACK -> {
            val plan=ui.targetPlan ?:return
            val files=w.eligible(plan)
            val m=files.find { it.key==plan.selected } ?: files.firstOrNull()
            val live=plan.route(m)==Renderer.LIVE
            val fallback=ui.modal==Modal.LIVE_FALLBACK
            val restoring = w.lib.linkNotice?.previousLock == plan
            val dismiss = { if (restoring) ui.modal = Modal.LINKED else close() }
            val candidate = if (live && !fallback) w.lib.liveCandidate(plan.target) else null
            val canUpdate by key(candidate?.id) {
                produceState<Boolean?>(null, candidate?.id) {
                    value = candidate != null && ui.app.control.mayUpdate(candidate)
                }
            }
            val update = candidate?.takeIf { canUpdate == true }
            val checking = candidate != null && canUpdate == null
            val lockPicker = remember(live, fallback, plan.target, update?.id, checking) {
                if (live && !fallback && !checking && update == null && plan.target == Target.LOCK)
                    ui.app.control.lockPicker() else null
            }
            val meta by produceState<Info?>(null,m?.revision) {
                if(m?.video==true) value=ui.app.media.inspect(m)
            }
            val target=targetText(plan.target)
            val msg=when {
                fallback -> t("The Android live wallpaper picker is unavailable. Set a still for this screen instead.",
                    "منتقي الخلفيات الحية غير متوفر. يمكنك استخدام لقطة ثابتة لهذه الشاشة.")
                checking -> t("Checking the current wallpaper…","جارٍ التحقق من الخلفية الحالية…")
                update != null -> when(plan.target) {
                    Target.HOME -> t("Update the live wallpaper on Home. Your Lock wallpaper will stay the same.",
                        "سيتم تحديث الخلفية الحية على الرئيسية مع إبقاء خلفية القفل كما هي.")
                    Target.LOCK -> t("Update the live wallpaper on Lock. Your Home wallpaper will stay the same.",
                        "سيتم تحديث الخلفية الحية على القفل مع إبقاء خلفية الرئيسية كما هي.")
                    Target.BOTH -> t("Update the live wallpaper already shared by Home and Lock.",
                        "سيتم تحديث الخلفية الحية المشتركة بين الرئيسية والقفل.")
                }
                restoring -> t("Restore this still on Lock and keep the live wallpaper on Home.",
                    "استعد هذه الصورة على شاشة القفل مع إبقاء الخلفية الحية على الرئيسية.")
                lockPicker != null -> t("Choose Wallpaper App, tap Set wallpaper, then select Lock screen only.",
                    "اختر Wallpaper App، ثم اضغط تعيين الخلفية واختر شاشة القفل وحدها.")
                live && plan.target == Target.LOCK -> t("If Android does not offer Lock only, cancel the picker. You can use a still on Lock and keep Home unchanged.",
                    "إذا لم يعرض أندرويد القفل وحده، ألغِ الاختيار. يمكنك وضع صورة ثابتة على القفل وإبقاء الرئيسية كما هي.")
                live && plan.target == Target.HOME -> if (w.previousLockStill() != null)
                    t("Android may change both screens even if you choose Home. If it does, you can restore the previous Lock image here.",
                        "قد يغيّر أندرويد الشاشتين حتى عند اختيار الرئيسية. عندها يمكنك استعادة صورة القفل السابقة من هنا.")
                else t("Android may change both screens even if you choose Home. The app has no saved Lock image to restore. Use a still to keep Lock unchanged.",
                    "قد يغيّر أندرويد الشاشتين حتى عند اختيار الرئيسية. لا توجد صورة قفل محفوظة في التطبيق لاستعادتها. استخدم صورة ثابتة لإبقاء القفل كما هو.")
                live -> t("Choose Home and Lock in Android’s picker to apply this wallpaper to both screens.",
                    "اختر الرئيسية والقفل من أندرويد لتعيين هذه الخلفية على الشاشتين.")
                plan.mode.timed -> t("Android will set a still image. Changes run approximately every ${shortTime(plan.intervalSec)} and may be delayed by battery limits.",
                    "سيعيّن أندرويد صورة ثابتة. تتغير تقريبًا كل ${shortTime(plan.intervalSec)} وقد تتأخر لتوفير الطاقة.")
                else -> t("This replaces the current wallpaper on the selected screen. Android may adjust the crop.",
                    "سيتم استبدال خلفية الشاشة المحددة. قد يضبط أندرويد الاقتصاص.")
            }
            AlertDialog(onDismissRequest=dismiss,
                title={ Label(when {
                    update != null -> t("Update live wallpaper","تحديث الخلفية الحية")
                    lockPicker != null -> t("Lock screen only","شاشة القفل فقط")
                    live -> t("Live wallpaper","خلفية حية")
                    else -> t("Still wallpaper","خلفية ثابتة")
                },weight=FontWeight.Bold,size=23) },
                text={ Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(14.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        Picture(m,Modifier.size(62.dp,80.dp).clip(RoundedCornerShape(12.dp)))
                        Column { Label(target,weight=FontWeight.Bold,size=18);Note(modeLabel(plan.mode)+" · "+(m?.label() ?: "—")) }
                    }
                    Note(msg)
                    if (lockPicker != null) {
                        Note(t("If both screens are selected, deselect Home before confirming. Cancel if Home can’t be deselected.",
                            "إذا حُددت الشاشتان، أزل تحديد الرئيسية قبل التأكيد. ألغِ العملية إذا تعذر ذلك."), color = Ink)
                    }
                    if (live && plan.target.includes(Target.LOCK) && m?.video == true && !fallback) {
                        when {
                            meta?.sound == false -> Note(t("This video has no playable audio.","لا يحتوي هذا الفيديو على صوت قابل للتشغيل."))
                            android.os.Build.VERSION.SDK_INT < 34 -> Note(t("Lock sound needs Android 14 or newer.","يحتاج صوت القفل إلى أندرويد ١٤ أو أحدث."))
                            else -> Note(t("After applying, open Wallpaper sound in Studio to control Lock audio.",
                                "بعد التعيين، افتح صوت الخلفية في الاستوديو للتحكم بصوت القفل."))
                        }
                    }
                    if(live && plan.mode.timed && plan.policy==Policy.MIXED && m?.video==false)
                        Note(t("This collection allows future videos, so it needs live mode.","تسمح هذه المجموعة بمقاطع الفيديو الجديدة لذا تحتاج إلى الوضع الحي."))
                    meta?.takeIf { !it.motion }?.let { Note(issueText(it.issue),color=Danger) }
                    if(!fallback) ActionButton(when {
                        update!=null -> t("Update wallpaper","تحديث الخلفية")
                        lockPicker != null -> t("Open Live wallpapers","فتح الخلفيات الحية")
                        live -> t("Open Android picker","فتح منتقي أندرويد")
                        else -> t("Apply","تعيين")
                    },{ui.apply(plan, update?.id, lockPicker)},Modifier.fillMaxWidth(),Glyph.TICK,enabled=m!=null && !checking)
                    if(live && m!=null) ActionButton(if(m.video)t("Use still frame","استخدام لقطة ثابتة") else t("Use fixed image","استخدام صورة ثابتة"),
                        { ui.apply(plan.copy(mode=Mode.FIXED,selected=m.key,asPoster=true)) },Modifier.fillMaxWidth(),Glyph.STUDIO,false)
                }},confirmButton={TextButton(onClick=dismiss){Text(t("Cancel","إلغاء"))}})
        }
        Modal.NEW_ALBUM -> NameDialog(t("New collection","مجموعة جديدة"),"",close) { name->
            val a=Album(name=name)
            ui.change { it.copy(albums=it.albums+a,draft=it.draft.copy(album=a.id,selected="",mode=Mode.FIXED,favoritesOnly=false)) }
            ui.addTo=a.id;close();ui.switch(Tab.LIBRARY)
        }
        Modal.RENAME -> NameDialog(t("Rename collection","تغيير اسم المجموعة"),album.name,close) { name->
            ui.change { it.replace(album.copy(name=name)) };close()
        }
        Modal.DELETE_ALBUM -> {
            val used=w.lib.applied.any { it.running && it.plan.album==album.id } || w.lib.profiles.any {it.plan.album==album.id}
            if(used) AlertDialog(onDismissRequest=close,title={Text(t("Collection in use","المجموعة قيد الاستخدام"))},
                text={Note(t("Change the active wallpaper or profile before removing this collection.",
                    "غيّر الخلفية النشطة أو الملف الشخصي قبل إزالة المجموعة."))},confirmButton={TextButton(onClick=close){Text(t("OK","حسنًا"))}})
            else Confirm(t("Delete collection?","حذف المجموعة؟"),
                t("Original files are preserved. Offline copies remain in My collection.",
                    "ستبقى الملفات الأصلية محفوظة. ستظل النسخ المحلية في مجموعتي."),t("Delete","حذف"),close) {
                ui.repo.task {
                    ui.repo.transact { old->
                        val remaining=old.lib.albums.filterNot { it.id==album.id }.map { a->
                            if(a.id!="personal") a else a.copy(sourceIds=(a.sourceIds+album.sourceIds.filter { old.source(it)?.kind==Origin.COPY }).distinct())
                        }
                        val needed=remaining.flatMap { it.sourceIds }.toSet()
                        old.copy(lib=old.lib.copy(albums=remaining,sources=old.lib.sources.filter { it.id in needed },
                            draft=Plan()),files=old.files.filterKeys { it in needed })
                    }
                    ui.app.sources.releaseUnused()
                }
                close()
            }
        }
        Modal.IMPORT -> ui.export?.let { transfer ->
            val count=transfer.albums.size
            val sourceCount=transfer.sources.count { it.kind!=Origin.BUILT_IN }
            var restore by remember { mutableStateOf(false) }
            val dismiss={ui.export=null;ui.modal=null}
            AlertDialog(onDismissRequest=dismiss,title={Text(t("Import settings?","استيراد الإعدادات؟"))},
                text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    Note(t("Add $count collections as drafts. Reconnect up to $sourceCount sources. Your wallpaper stays in place and imported schedules start disabled.",
                        "إضافة $count مجموعات كمسودات. قد تحتاج لإعادة ربط $sourceCount مصادر. لن تتغير الخلفية وتبقى الجداول المستوردة متوقفة."))
                    transfer.albums.take(5).forEach { Label("• "+it.name,lines=1) }
                    if(count>5) Note(t("And ${count-5} more","و${count-5} أخرى"))
                    Toggle(t("Restore preferences","استعادة التفضيلات"),restore,
                        t("Replace language, display, power, storage and sound settings. This stops any current sound session. Daily refresh stays unchanged.",
                            "استبدال إعدادات اللغة والعرض والطاقة والتخزين والصوت. ستتوقف جلسة الصوت الحالية ولن يتغير التحديث اليومي.")) {restore=it}
                }},
                confirmButton={TextButton(onClick={
                    val preferences=restore
                    if(preferences) ui.app.playback.stopSound()
                    ui.repo.task { Backup.restore(ui.app,transfer,preferences);ui.repo.errors.tryEmit("imported") }
                    dismiss()
                }){Text(t("Import","استيراد"))}},
                dismissButton={TextButton(onClick=dismiss){Text(t("Cancel","إلغاء"))}})
        }
        Modal.RESET -> Confirm(t("Reset preferences?","إعادة ضبط التفضيلات؟"),
            t("This resets performance, sound and interface settings. Collections and wallpaper files are preserved.",
                "سيعاد ضبط إعدادات الأداء والصوت والواجهة مع الاحتفاظ بالمجموعات والملفات."),
            t("Reset","إعادة ضبط"),close) {
            ui.app.playback.stopSound()
            ui.preference { Prefs() }
            ui.draft { Plan() }
            close()
        }
        null -> Unit
    }
}

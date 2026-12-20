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
import android.graphics.Bitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.text.DateFormat
import java.util.Date

@Composable fun Picture(m:Media?,modifier:Modifier,large:Boolean=false,edit:Edit=Edit(),description:String?=null) {
    val kit=LocalUi.current.app.media
    val owner = LocalLifecycleOwner.current
    var frame by remember(m?.revision, large, edit) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(m?.revision, large, edit, owner) {
        if (m == null) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (frame == null || frame?.isRecycled == true) frame = kit.picture(m, large, edit)
        }
    }
    val bitmap = frame
    Box(modifier.background(Color(0xffdcebe4)),contentAlignment=Alignment.Center) {
        if(bitmap!=null && !bitmap.isRecycled) Image(bitmap.asImageBitmap(),description,
            Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
        else Mark(if(m?.video==true) Glyph.PLAY else Glyph.STUDIO,Accent,if(large)36 else 24)
    }
}

@Composable fun TopAdd() {
    val ui=LocalUi.current
    Row(Modifier.heightIn(min=46.dp).clip(CircleShape).background(Soft).clickable(role=Role.Button) { ui.add() }
        .padding(horizontal=15.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        Mark(Glyph.PLUS,Accent,18)
        Label(t("Add","إضافة"),weight=FontWeight.Bold,color=Accent)
    }
}

@Composable fun Dashboard() {
    val ui=LocalUi.current
    val w=LocalWorld.current
    val p=w.lib.draft
    val items=remember(w,p) { w.eligible(p) }
    val m=items.find { it.key==p.selected } ?: if(p.mode!=Mode.FIXED) items.firstOrNull() else null
    val active=w.lib.applied.firstOrNull { it.plan.target.includes(p.target) && it.running }
    Column(Modifier.fillMaxSize()) {
        TitleBar(t("Wallpapers","الخلفيات")) { TopAdd() }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide=maxWidth>=620.dp
            val heroHeight=if(wide) (maxHeight-30.dp).coerceIn(310.dp,610.dp) else
                (maxHeight*.49f).coerceIn(235.dp,390.dp)
            if(wide) Row(Modifier.fillMaxSize().padding(horizontal=20.dp),horizontalArrangement=Arrangement.spacedBy(20.dp)) {
                Box(Modifier.weight(.91f)) { Hero(m,p,active,heroHeight) }
                Column(Modifier.weight(1.09f).verticalScroll(rememberScrollState()).padding(bottom=24.dp),
                    verticalArrangement=Arrangement.spacedBy(14.dp)) { Controls(items,m,p,active) }
            } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start=20.dp,end=20.dp,bottom=25.dp),
                verticalArrangement=Arrangement.spacedBy(14.dp)) { Hero(m,p,active,heroHeight);Controls(items,m,p,active) }
        }
    }
}

@Composable private fun Hero(m:Media?,p:Plan,active:Applied?,heroHeight:Dp) {
    val ui=LocalUi.current
    val same=active!=null && active.plan.copy(selected=p.selected)==p && active.deck.current==m?.key && active.status==Status.APPLIED
    Box(Modifier.height(heroHeight).fillMaxWidth().clip(RoundedCornerShape(29.dp)).background(Soft)) {
        if (m==null) {
            Column(Modifier.padding(22.dp).align(Alignment.Center),horizontalAlignment=Alignment.CenterHorizontally,
                verticalArrangement=Arrangement.spacedBy(14.dp)) {
                Mark(Glyph.STUDIO,Accent,46)
                Label(t("Choose a wallpaper","اختر خلفية"),size=22,weight=FontWeight.Bold)
                ActionButton(t("Select media","تحديد وسائط"),{ ui.add() },icon=Glyph.PLUS)
            }
        } else {
            val favorite=m.key in LocalWorld.current.lib.favorites
            Picture(m,Modifier.fillMaxSize().clickable(role=Role.Button,
                onClickLabel=t("Open preview","فتح المعاينة")) { ui.go(Screen.EDIT) },true,p.edit(m.key),m.label())
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                0f to Ink.copy(.1f),.48f to Color.Transparent,.79f to Color(0x38121C1D),1f to Color(0xC00B1F23))))
            Row(Modifier.align(Alignment.TopStart).padding(16.dp).clip(CircleShape).background(Color(0x78132D2B))
                .padding(horizontal=12.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                if(same) Box(Modifier.size(7.dp).background(Color(0xffb1f9c7),CircleShape))
                else Mark(if (m.video) Glyph.PLAY else Glyph.STUDIO,Paper,15)
                Label(if(same) targetText(active!!.plan.target) else t("Preview","معاينة"),size=13,color=Paper,weight=FontWeight.SemiBold)
            }
            Box(Modifier.align(Alignment.TopEnd).padding(10.dp)) {
                IconTap(Glyph.EXPAND,t("Full screen preview","معاينة بملء الشاشة"),{ui.go(Screen.EDIT)},Color(0x66152A27),Paper,size=20)
            }
            Row(Modifier.align(Alignment.BottomStart).padding(start=20.dp,end=12.dp,bottom=18.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                    Label(m.label(),weight=FontWeight.Bold,size=26,color=Paper,lines=1)
                    val detail=if(p.mode.timed) modeLabel(p.mode)+"  ·  "+shortTime(p.intervalSec)
                        else if(m.video && p.asPoster) t("Still frame","لقطة ثابتة")+"  ·  "+modeLabel(p.mode)
                        else kindLabel(m)+"  ·  "+modeLabel(p.mode)
                    Label(detail,color=Paper.copy(.94f),size=14,lines=1)
                }
                IconTap(Glyph.HEART,if(favorite)t("Remove favorite","إزالة من المفضلة") else t("Add favorite","إضافة إلى المفضلة"),
                    {ui.favorite(m.key)},Color(0x32ffffff),if(favorite) Color(0xffffbbac) else Paper,favorite)
            }
        }
    }
}
@Composable private fun Controls(items:List<Media>,current:Media?,plan:Plan,active:Applied?) {
    val ui=LocalUi.current
    val w=LocalWorld.current
    Segments(Target.entries,plan.target,{targetText(it)},::targetGlyph) { target -> ui.draft { it.copy(target=target) } }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        ActionButton(t("Edit","تعديل"),{ui.go(Screen.EDIT)},Modifier.weight(.85f),Glyph.SLIDERS,false,current!=null)
        ActionButton(t("Set wallpaper","تعيين الخلفية"),{ui.ask(plan)},Modifier.weight(1.55f),Glyph.TICK,enabled=current!=null)
    }
    val appliedVideo = current?.video == true && active?.renderer == Renderer.LIVE && active.deck.current == current.key
    if (appliedVideo) {
        val scope = active.soundDestinations(android.os.Build.VERSION.SDK_INT >= 34)
        val config = LocalPrefs.current
        val enabled = scope != null && config.soundWanted && (config.soundScreens.mask and scope.mask) != 0
        val hint = when {
            scope == Target.LOCK -> t("Lock screen audio and volume","صوت شاشة القفل ومستوى الصوت")
            scope == Target.BOTH -> t("Choose Home or Lock sound","اختر صوت الرئيسية أو القفل")
            else -> t("Playback and volume","التشغيل ومستوى الصوت")
        }
        ItemRowUi(t("Wallpaper sound","صوت الخلفية"),hint,if(enabled) Glyph.SOUND else Glyph.MUTE,{ui.go(Screen.SOUND)})
    }
    if(active!=null && active.plan.mode!=Mode.FIXED) PlaybackPanel(active)
    Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
        Section(w.album(plan.album)?.label() ?: t("Collection","المجموعة"),t("View all","عرض الكل")) {ui.switch(Tab.LIBRARY)}
        if (items.isNotEmpty()) LazyRow(horizontalArrangement=Arrangement.spacedBy(7.dp)) {
            items(items,key={it.key}) { m ->
                val selected=m.key==current?.key
                Box(Modifier.size(82.dp,108.dp).clip(RoundedCornerShape(18.dp))
                    .then(if(selected) Modifier.border(2.5.dp,Accent,RoundedCornerShape(18.dp)) else Modifier)
                    .semantics { this.selected=selected }.clickable { ui.draft { it.copy(selected=m.key,asPoster=false) } }
                    .padding(4.dp).clip(RoundedCornerShape(14.dp))) {
                    Picture(m,Modifier.fillMaxSize(),description=m.label())
                    if(selected) Box(Modifier.padding(6.dp).align(Alignment.BottomEnd).size(20.dp).background(Accent,CircleShape),
                        contentAlignment=Alignment.Center) { Mark(Glyph.TICK,Paper,13) }
                    else if(m.video) Box(Modifier.padding(6.dp).align(Alignment.BottomEnd)) { Mark(Glyph.PLAY,Paper,16,true) }
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        ActionButton(t("Select media","تحديد وسائط"), { ui.addTo=if(plan.album=="starter") "personal" else plan.album;ui.browse(Select.FILES) },
            Modifier.weight(1f),Glyph.STUDIO,false)
        ActionButton(t("Add folder","إضافة مجلد"), { ui.addTo=if(plan.album=="starter") "personal" else plan.album;ui.browse(Select.FOLDER) },
            Modifier.weight(1f),Glyph.FOLDER,false)
    }
    if (w.lib.applied.isNotEmpty()) {
        Section(t("On your screens","على شاشاتك"),t("History","السجل")) { ui.go(Screen.HISTORY) }
        Panel {
            w.lib.applied.forEach { a ->
                val pp=w.lib.effective(a)
                val title=w.resolve(pp.album,true).firstOrNull { it.key==a.deck.current }?.label()
                val status=when {
                    a.status==Status.REPLACED -> t("Changed outside the app","تم تغييرها من خارج التطبيق")
                    a.status==Status.UNVERIFIED -> t("Check in Android","تحقق في أندرويد")
                    a.renderer==Renderer.LIVE -> t("Live","حية")
                    else -> t("Still","ثابتة")
                }
                ItemRowUi(targetText(a.plan.target),listOfNotNull(title,status).joinToString(" · "),
                    targetGlyph(a.plan.target),{ ui.draft { pp.copy(selected=a.deck.current?:pp.selected) } })
                if(a.plan.mode!=Mode.FIXED && a!=active && a.running) PlaybackPanel(a)
            }
        }
    }
    if (current?.video==true && !appliedVideo) ItemRowUi(t("Video sound","صوت الفيديو"),t("Set wallpaper volume","ضبط صوت الخلفية"),Glyph.SOUND,{ui.go(Screen.SOUND)})
}

@Composable fun PlaybackPanel(a:Applied) {
    val ui=LocalUi.current
    val p=LocalWorld.current.lib.effective(a)
    val d=a.deck
    val pin=d.pinned(ui.app.now())
    val running=!d.paused && !d.browsing
    val time=DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(d.dueWall))
    val detail=when {
        pin -> t("Pinned","مثبتة")
        d.browsing -> t("Browsing history","تصفح السجل")
        d.paused -> t("Rotation paused","التبديل متوقف")
        !p.mode.timed -> t("Manual selection","اختيار يدوي")
        a.renderer==Renderer.NATIVE -> t("Next change around $time","التغيير القادم قرابة $time")
        p.visibleOnly -> t("Counts visible time only","يحسب وقت الظهور فقط")
        else -> t("When visible after $time","عند الظهور بعد $time")
    }
    val profile=LocalWorld.current.lib.profiles.find { it.id==a.profileId }?.name
    Column(Modifier.fillMaxWidth().background(Soft.copy(.6f),RoundedCornerShape(17.dp)).padding(horizontal=10.dp,vertical=7.dp)) {
        if(profile!=null) Label(profile,size=14,color=Accent)
        if(a.needsReview) {
            Note(t("Some files could not be opened. Reconnect sources or check up to five more items.",
                "تعذر فتح بعض الملفات. أعد ربط المصادر أو افحص حتى خمسة عناصر إضافية."))
            TextButton(onClick={ui.step(a,Action.REPAIR)}) {
                Text(t("Check remaining items","فحص العناصر المتبقية"))
            }
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Label(detail,Modifier.weight(1f).padding(start=4.dp),size=13)
            IconTap(Glyph.PREV,t("Previous","السابق"),{ui.step(a,Action.PREVIOUS)},enabled=d.cursor>0)
            if(p.mode.timed) IconTap(if(running)Glyph.PAUSE else Glyph.PLAY,
                if(running)t("Pause rotation","إيقاف التبديل مؤقتًا") else t("Resume rotation","استئناف التبديل"),
                {ui.step(a,if(running)Action.PAUSE else Action.RESUME)},Paper,Accent)
            IconTap(Glyph.NEXT,t("Next","التالي"),{ui.step(a,Action.NEXT)})
            IconTap(Glyph.PIN,if(pin)t("Unpin","إلغاء التثبيت") else t("Pin","تثبيت"),{ui.step(a,if(pin)Action.UNPIN else Action.PIN)},tint=Accent,fill=pin)
        }
    }
}

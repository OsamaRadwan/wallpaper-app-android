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
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.saveable.Saver
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import studio.offline.wallpaper.live.Scene
import studio.offline.wallpaper.live.SoundState
import kotlin.math.roundToInt
import java.text.SimpleDateFormat
import java.util.*

private class SceneView @JvmOverloads constructor(android:android.content.Context,issue:(Issue)->Unit={}) :
    SurfaceView(android), SurfaceHolder.Callback {
    val scene=Scene(android.app,Scene.PREVIEW,onIssue=issue)
    init { holder.addCallback(this) }
    override fun surfaceCreated(holder:SurfaceHolder)=scene.attach(holder.surface,width,height)
    override fun surfaceChanged(holder:SurfaceHolder,format:Int,width:Int,height:Int)=scene.resize(width,height)
    override fun surfaceDestroyed(holder:SurfaceHolder)=scene.detach()
    fun close() { holder.removeCallback(this);scene.close() }
}

@Composable fun PreviewPage() {
    val w=LocalWorld.current
    val ui=LocalUi.current
    val base=LocalPlan
    val m=w.selected(base) ?: w.eligible(base).firstOrNull()
    if (m==null) {
        Page(t("Preview","معاينة"),ui::close) {Note(feedback("NO_SOURCE"))}
        return
    }
    val prefs = LocalPrefs.current
    val info by produceState<Info?>(null,m.revision,prefs.energy) {value=ui.app.media.inspect(m,prefs.energy)}
    val initial=base.edit(m.key)
    val saver=remember { Saver<MutableState<Edit>,String>(save={wire.encodeToString(it.value)},restore={ mutableStateOf(wire.decodeFromString<Edit>(it)) }) }
    var edit by rememberSaveable(m.key,saver=saver) { mutableStateOf(initial) }
    var dest by rememberSaveable(m.key) { mutableStateOf(base.target) }
    val size=LocalWindowInfo.current.containerSize
    val landscape=size.width>size.height
    var sheet by rememberSaveable { mutableStateOf(false) }
    var guides by rememberSaveable { mutableStateOf(false) }
    var paused by rememberSaveable { mutableStateOf(false) }
    var audio by remember { mutableStateOf(false) }
    var issue by remember { mutableStateOf(Issue.NONE) }
    var started by remember { mutableStateOf(false) }
    val session by ui.app.playback.status.collectAsState()
    LaunchedEffect(session) {
        if(session in setOf(SoundState.OFF,SoundState.EXPIRED,SoundState.NO_FOCUS,SoundState.DENIED,SoundState.DISCONNECTED)) {
            audio=false
            started=false
        }
    }
    val history=remember { mutableStateListOf<Edit>() }
    val future=remember { mutableStateListOf<Edit>() }
    val crop=if (landscape) edit.landscape ?: edit.portrait else edit.portrait
    val plan=base.copy(selected=m.key,edits=base.edits+(m.key to edit),target=dest)
    fun update(value:Edit) {
        if(edit==value) return
        if(history.size==25) history.removeAt(0)
        history.add(edit);future.clear();edit=value
    }
    fun setCrop(c:Placement) { update(if(landscape) edit.copy(landscape=c) else edit.copy(portrait=c)) }
    val owner=LocalLifecycleOwner.current
    val life=owner.lifecycle
    val gesture=rememberUpdatedState(crop)
    val onChange=rememberUpdatedState<(Placement)->Unit>(::setCrop)
    var view by remember { mutableStateOf<SceneView?>(null) }
    val busy by ui.app.control.busy.collectAsState()
    val pending by ui.app.control.pending.collectAsState()
    val canPreview=rememberUpdatedState(!busy && pending==null && ui.modal!=Modal.APPLY && ui.modal!=Modal.LIVE_FALLBACK)
    DisposableEffect(owner) {
        val obs=LifecycleEventObserver { _,event ->
            if(event==Lifecycle.Event.ON_RESUME) view?.scene?.setVisible(canPreview.value)
            if(event==Lifecycle.Event.ON_PAUSE) view?.scene?.setVisible(false)
        }
        life.addObserver(obs)
        onDispose {
            life.removeObserver(obs)
            view?.scene?.setVisible(false)
            if(started) ui.app.playback.stopPreviewSound()
        }
    }
    Box(Modifier.fillMaxSize().background(Ink)) {
        AndroidView(factory={context->
            SceneView(context){issue=it}.also { view=it }
        },modifier=Modifier.fillMaxSize(),onRelease={it.close()},update={ host->
            host.scene.setPreview(plan,paused,audio)
            host.scene.setVisible(life.currentState.isAtLeast(Lifecycle.State.RESUMED) && canPreview.value)
        })
        Box(Modifier.fillMaxSize().pointerInput(m.key) {
            detectTransformGestures { _,pan,zoom,_ ->
                val c=gesture.value
                onChange.value(c.copy(zoom=(c.zoom*zoom).coerceIn(1f,4f),
                    x=(c.x-pan.x/size.width).coerceIn(0f,1f),y=(c.y-pan.y/size.height).coerceIn(0f,1f)))
            }
        })
        if(guides) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(top=88.dp,bottom=176.dp),
                horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.SpaceBetween) {
                val time=remember {SimpleDateFormat("HH:mm",Locale.getDefault()).format(Date())}
                Label(time,weight=FontWeight.Medium,size=58,color=Paper)
                Row(horizontalArrangement=Arrangement.spacedBy(24.dp)) {
                    repeat(4) { Box(Modifier.size(46.dp).background(Paper.copy(.68f),RoundedCornerShape(13.dp))) }
                }
            }
        }
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Ink.copy(.55f),Color.Transparent)))
            .statusBarsPadding().padding(12.dp),verticalAlignment=Alignment.CenterVertically) {
            IconTap(Glyph.CLOSE,t("Discard edits","تجاهل التغييرات"),ui::close,Color(0x55000000),Paper)
            Spacer(Modifier.weight(1f))
            if(m.video) {
                val moving = info?.motion == true && !prefs.reduceMotion && !plan.asPoster &&
                    (plan.mode == Mode.FIXED || plan.policy != Policy.POSTERS)
                IconTap(if(paused)Glyph.PLAY else Glyph.PAUSE,if(paused)t("Resume video","استئناف الفيديو") else t("Pause video","إيقاف الفيديو مؤقتًا"),
                    {paused=!paused},Color(0x55000000),Paper,enabled=moving)
                IconTap(if(audio)Glyph.SOUND else Glyph.MUTE,t("Preview sound","صوت المعاينة"),{
                    audio=!audio
                    if(audio) {
                        if(!ui.app.playback.sessionActive) {
                            started=true;ui.app.playback.requestSound(ui.app, preview = true)
                        } else ui.app.playback.mute(false)
                    } else if(started) { ui.app.playback.stopPreviewSound();started=false }
                },Color(0x55000000),Paper,enabled=audio || (moving && !paused && !edit.mute &&
                    info?.sound == true && (edit.gain ?: plan.volume ?: prefs.volume) > 0))
            }
            IconTap(Glyph.CLOCK,t("Clock and icon guides","معاينة الساعة والأيقونات"),{guides=!guides},if(guides)Accent else Color(0x55000000),Paper)
            IconTap(Glyph.UNDO,t("Undo","تراجع"),{future.add(edit);edit=history.removeAt(history.lastIndex)},Color(0x55000000),Paper,enabled=history.isNotEmpty())
            IconTap(Glyph.REDO,t("Redo","إعادة"),{history.add(edit);edit=future.removeAt(future.lastIndex)},Color(0x55000000),Paper,enabled=future.isNotEmpty())
        }
        BoxWithConstraints(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().imePadding()) {
            val maxSheet=(maxHeight*.67f).coerceAtLeast(175.dp)
            Column(Modifier.align(if(landscape)Alignment.BottomEnd else Alignment.BottomCenter)
                .widthIn(max=if(landscape)420.dp else 600.dp).fillMaxWidth().padding(12.dp)
                .clip(RoundedCornerShape(25.dp)).background(Paper.copy(.97f)).heightIn(max=maxSheet)
                .verticalScroll(rememberScrollState()).padding(15.dp),verticalArrangement=Arrangement.spacedBy(9.dp)) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Label(m.label(),size=18,weight=FontWeight.Bold,lines=1)
                        Note(targetText(dest)+" · "+if(landscape)t("Landscape","أفقي") else t("Portrait","عمودي"))
                    }
                    IconTap(Glyph.SLIDERS,t("Adjust placement","ضبط الموضع"),{sheet=!sheet},if(sheet)Accent else Soft,if(sheet)Paper else Accent)
                    IconTap(Glyph.TICK,t("Save draft","حفظ المسودة"),{
                        ui.draft { plan };ui.message="saved";ui.switch(Tab.STUDIO)
                    },Soft,Accent)
                }
                if(issue!=Issue.NONE) Note(issueText(issue),color=Danger)
                else if(m.video && prefs.reduceMotion)
                    Note(t("Reduce motion is on. Showing a still frame.","تقليل الحركة مفعّل. تظهر لقطة ثابتة."))
                else if(m.video && (plan.asPoster || (plan.mode != Mode.FIXED && plan.policy == Policy.POSTERS)))
                    Note(t("Still frame selected.","تم اختيار لقطة ثابتة."))
                if(sheet) {
                    Segments(Target.entries,dest,{targetText(it)},::targetGlyph){dest=it}
                    Segments(Fit.entries,crop.fit,{if(it==Fit.FILL)t("Fill","ملء")else t("Fit","احتواء")}) {setCrop(crop.copy(fit=it))}
                    Note(t("Pinch to zoom or drag to position. Android may crop differently.","قرّب بإصبعين أو اسحب لضبط الموضع. قد يختلف اقتصاص أندرويد."))
                    Scale(t("Zoom","تكبير"),crop.zoom,1f..4f,"${(crop.zoom*100).roundToInt()}%") {setCrop(crop.copy(zoom=it))}
                    Scale(t("Horizontal position","الموضع الأفقي"),crop.x,0f..1f,"${(crop.x*100).roundToInt()}%") {setCrop(crop.copy(x=it))}
                    Scale(t("Vertical position","الموضع العمودي"),crop.y,0f..1f,"${(crop.y*100).roundToInt()}%") {setCrop(crop.copy(y=it))}
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                        IconTap(Glyph.ROTATE,t("Rotate 90 degrees","تدوير ٩٠ درجة"),{setCrop(crop.copy(quarterTurns=(crop.quarterTurns+1)%4))},Soft,Accent)
                        IconTap(Glyph.FLIP,t("Flip horizontally","عكس أفقي"),{setCrop(crop.copy(mirror=!crop.mirror))},Soft,Accent)
                        Box(Modifier.graphicsLayer(rotationZ=90f)) {IconTap(Glyph.FLIP,t("Flip vertically","عكس عمودي"),{setCrop(crop.copy(flip=!crop.flip))},Soft,Accent)}
                    }
                    if(crop.fit==Fit.FIT) {
                        Label(t("Background","الخلفية"))
                        Choices(listOf(0xff162522.toInt(),0xff000000.toInt(),0xfff9efe0.toInt()),crop.background,{
                            when(it) { 0xff000000.toInt()->t("Black","أسود");0xff162522.toInt()->t("Pine","أخضر داكن");else->t("Ivory","عاجي") }
                        }) {setCrop(crop.copy(background=it))}
                    }
                    Scale(t("Dim","تعتيم"),crop.dim,0f..0.85f,"${(crop.dim*100).roundToInt()}%"){setCrop(crop.copy(dim=it))}
                    Scale(t("Warmth","دفء اللون"),crop.warmth,-1f..1f,"${(crop.warmth*100).roundToInt()}"){setCrop(crop.copy(warmth=it))}
                    Toggle(t("Grayscale","تدرج رمادي"),crop.gray){setCrop(crop.copy(gray=it))}
                    val clip=info
                    if(m.video && clip!=null && clip.duration>0) VideoEdit(clip,edit,::update)
                    Label(t("Display time override","تخصيص مدة العرض"))
                    Choices(listOf(0,30,60,300,900,3600),edit.durationSec ?: 0,
                        {if(it==0)t("Default","افتراضي") else shortTime(it)}) {update(edit.copy(durationSec=it.takeIf { n->n>0 }))}
                    TextButton(onClick={update(base.defaults)}) {Text(t("Reset to collection defaults","العودة لإعدادات المجموعة"))}
                    ActionButton(t("Done adjusting","تم التعديل"),{sheet=false},Modifier.fillMaxWidth(),primary=false)
                }
                ActionButton(t("Set wallpaper","تعيين الخلفية"),{ui.ask(plan)},Modifier.fillMaxWidth(),Glyph.TICK,
                    enabled=!m.video || info?.let {validate(edit,it.duration)}==true)
            }
        }
    }
}
@Composable private fun VideoEdit(info:Info,edit:Edit,set:(Edit)->Unit) {
    val duration=info.duration.coerceAtMost(Int.MAX_VALUE.toLong())
    val end=edit.endMs ?:duration
    fun label(ms:Long)="%.1f s".format(ms/1000.0)
    Section(t("Clip and poster","المقطع واللقطة"))
    Scale(t("Start","البداية"),edit.startMs.toFloat(),0f..duration.toFloat(),label(edit.startMs)){
        set(edit.copy(startMs=it.toLong().coerceIn(0,end-1)))
    }
    Scale(t("End","النهاية"),end.toFloat(),0f..duration.toFloat(),label(end)){
        set(edit.copy(endMs=it.toLong().coerceIn(edit.startMs+1,duration)))
    }
    Scale(t("Poster frame","اللقطة الثابتة"),edit.posterMs.toFloat(),0f..duration.toFloat(),label(edit.posterMs)){
        set(edit.copy(posterMs=it.toLong().coerceIn(0,duration-1)))
    }
    Toggle(t("Play once, then hold poster","تشغيل مرة واحدة ثم تثبيت اللقطة"),edit.hold){set(edit.copy(hold=it))}
    if(info.sound) {
        Toggle(t("Mute this video","كتم هذا الفيديو"),edit.mute){set(edit.copy(mute=it))}
        if(info.tracks>1) {
            Label(t("Audio track","المسار الصوتي"))
            Choices((0 until info.tracks).toList(),edit.audioTrack,{(it+1).toString()}) {set(edit.copy(audioTrack=it))}
        }
        Toggle(t("Custom volume","مستوى صوت مخصص"),edit.gain!=null) {set(edit.copy(gain=if(it)25 else null))}
        edit.gain?.let { gain-> Scale(t("Volume","مستوى الصوت"),gain.toFloat(),0f..100f,"$gain%"){set(edit.copy(gain=it.roundToInt()))} }
    } else Note(t("No playable audio track","لا يوجد مسار صوتي قابل للتشغيل"))
}

package studio.offline.wallpaper.live

import android.app.KeyguardManager
import android.content.*
import android.hardware.display.DisplayManager
import android.os.*
import android.view.Display
import android.view.Surface
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import studio.offline.wallpaper.WallpaperApp
import studio.offline.wallpaper.data.Info
import studio.offline.wallpaper.data.now
import studio.offline.wallpaper.domain.*
import studio.offline.wallpaper.domain.Target
import java.time.ZonedDateTime

/** One lifecycle per engine/preview. Timers exist only while an eligible surface is visible. */
class Scene(
    private val app: WallpaperApp, private val role:Int, private val instance:String?=null, private var flags:Int=0,
    private val onIssue:(Issue)->Unit = {}
) {
    companion object { const val ACTIVE=1;const val SYSTEM=2;const val PREVIEW=3 }
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val power=app.getSystemService(PowerManager::class.java)
    private val keyguard=app.getSystemService(KeyguardManager::class.java)
    private val displays=app.getSystemService(DisplayManager::class.java)
    private var energyLow=false
    private var charging=false
    private var severe=false
    private var visible=false
    private var watching=false
    private var active=false
    private var closed=false
    private var out:Surface?=null
    private var codec:Surface?=null
    @Volatile private var view:Compositor?=null
    val presentedFrames: Long get() = view?.presentedFrames ?: 0L
    private var w=1
    private var h=1
    private var load:Job?=null
    private var timer:Job?=null
    private var observers:Job?=null
    private var revision=0L
    private var signature=""
    private var key=""
    private var info:Info?=null
    private var liveId:String?=null
    private var previewPlan:Plan?=null
    private var previewAudio=false
    private var previewPaused=false
    private var restored=false
    private var lastError=""
    private var lastLoad=""
    private var screenOff=false
    private val receiver=object:BroadcastReceiver() {
        override fun onReceive(context:Context,intent:Intent) {
            when(intent.action) {
                Intent.ACTION_BATTERY_CHANGED -> battery(intent)
                Intent.ACTION_SCREEN_OFF -> screenOff=true
                Intent.ACTION_SCREEN_ON,Intent.ACTION_USER_PRESENT -> screenOff=false
            }
            sync()
        }
    }
    private val displayListener=object:DisplayManager.DisplayListener {
        override fun onDisplayChanged(id:Int) { if(id==Display.DEFAULT_DISPLAY) sync() }
        override fun onDisplayRemoved(id:Int) { sync() }
        override fun onDisplayAdded(id:Int) { sync() }
    }
    private val thermal=PowerManager.OnThermalStatusChangedListener {
        severe=it>=PowerManager.THERMAL_STATUS_SEVERE
        sync()
    }
    private fun battery(i:Intent) {
        val value=i.getIntExtra(BatteryManager.EXTRA_LEVEL,-1)
        val scale=i.getIntExtra(BatteryManager.EXTRA_SCALE,100).coerceAtLeast(1)
        charging=i.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)!=0
        if(value>=0) energyLow=lowBattery(energyLow,value*100/scale,app.repo.config.threshold)
    }
    private fun watch(value:Boolean) {
        if(watching==value) return
        watching=value
        if(value) {
            screenOff=!power.isInteractive
            severe=power.currentThermalStatus>=PowerManager.THERMAL_STATUS_SEVERE
            val filter=IntentFilter().apply {
                addAction(Intent.ACTION_BATTERY_CHANGED);addAction(Intent.ACTION_SCREEN_ON);addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT);addAction(Intent.ACTION_TIME_CHANGED);addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            }
            ContextCompat.registerReceiver(app,receiver,filter,ContextCompat.RECEIVER_NOT_EXPORTED)?.let { battery(it) }
            displays.registerDisplayListener(displayListener,Handler(Looper.getMainLooper()))
            power.addThermalStatusListener(app.mainExecutor,thermal)
            observers=scope.launch {
                combine(app.repo.world,app.repo.prefs,app.control.pending) { _,_,_-> Unit }.collect { sync() }
            }
        } else {
            observers?.cancel();observers=null
            app.unregisterReceiver(receiver)
            displays.unregisterDisplayListener(displayListener)
            power.removeThermalStatusListener(thermal)
        }
    }
    private fun gate()=Gate(!screenOff && power.isInteractive,
        displays.getDisplay(Display.DEFAULT_DISPLAY)?.state==Display.STATE_ON,
        visible,out?.isValid==true && codec?.isValid==true,severe,power.isPowerSaveMode,energyLow,charging)

    fun onAssignment(which:Int) { flags=which;sync() }
    fun setPreview(p:Plan,paused:Boolean,audio:Boolean) {
        if (p==previewPlan && paused==previewPaused && audio==previewAudio) return
        previewPlan=p;previewPaused=paused;previewAudio=audio;sync()
    }
    fun attach(surface:Surface,width:Int,height:Int) {
        detach()
        out=surface
        w=width.coerceAtLeast(1);h=height.coerceAtLeast(1)
        restored=false
        create()
        watch(visible)
    }
    private fun create() {
        val surface=out ?:return
        val renderer=Compositor(surface,{ codec=it;sync() },{
            codec=null
            sync()
            view?.close();view=null
            if(!restored && surface.isValid && !closed) {
                restored=true;signature="";create()
            } else { onIssue(Issue.FORMAT);app.repo.task { app.repo.diagnostics.log("gl_init") } }
        })
        view=renderer
        renderer.start()
        renderer.size(w,h)
    }
    fun resize(width:Int,height:Int) {
        if(width==w && height==h) return
        w=width.coerceAtLeast(1);h=height.coerceAtLeast(1)
        view?.size(w,h);sync()
    }
    fun setVisible(value:Boolean) {
        visible=value
        watch(value && out!=null)
        sync()
    }
    fun repost() { if(active) view?.size(w,h) }
    fun detach() {
        watch(false)
        out=null; codec=null
        deactivate()
        view?.close()
        view=null
        signature="";key="";info=null
    }
    fun close() {
        if(closed) return
        detach();closed=true
        app.playback.withdraw(this,true)
        scope.cancel()
    }
    private fun deactivate() {
        if(!active) return
        active=false
        revision++
        load?.cancel();load=null
        timer?.cancel();timer=null
        app.playback.withdraw(this)
        view?.visible(false)
        liveId?.let { id -> app.repo.task { app.control.visibility(id,false) } }
        liveId=null
        if(info==null) signature=""
    }

    private fun assignment(world:World):Applied? {
        if(role==PREVIEW) return null
        if (role == SYSTEM) {
            app.control.pending.value?.let { return it }
            world.lib.pendingLock?.takeIf { it.fresh(app.now()) }?.let { return it.draft }
        }
        val list=world.lib.applied.filter { it.renderer==Renderer.LIVE && it.running }
        val match=instance?.let { id-> list.lastOrNull { it.instanceId==id } }
        if (match!=null) return match
        if(flags!=0) return list.lastOrNull { (it.plan.target.mask and flags)!=0 }
        return list.lastOrNull()
    }

    private fun sync() {
        if(closed) return
        val state=gate()
        if(!state.draw) { deactivate();return }
        val world=app.repo.state
        if (!world.loaded) return
        val a=assignment(world)
        val p=when(role) {
            PREVIEW -> previewPlan ?: return
            SYSTEM -> a?.let { world.lib.effective(it) } ?: world.lib.draft
            else -> a?.let { world.lib.effective(it) } ?: Plan()
        }
        if (!active) { active=true;view?.visible(true) }
        if (role==ACTIVE && a!=null && liveId!=a.id) {
            liveId=a.id
            scope.launch {
                app.control.visibility(a.id,true)
                if(active && liveId==a.id) app.control.advance(a.id,Action.AUTO)
            }
        }
        val prefs=app.repo.config
        val id=a?.deck?.current ?: p.selected
        val items=world.eligible(p)
        val m=items.firstOrNull { it.key==id }
        schedule(a,p,prefs,items.size)
        if(m==null) {
            if(signature!="empty:$id") {
                app.playback.withdraw(this)
                signature="empty:$id";info=null;key=""
                revision++;load?.cancel()
                load=scope.launch {
                    val b=if (a!=null) withContext(Dispatchers.IO) { app.media.fallback(a.id) } else null
                    if(isActive && active) view?.post(b,Placement(background=p.fallback)) else b?.recycle()
                    if (role==ACTIVE && a!=null && !a.needsReview && items.isNotEmpty() && p.mode!=Mode.FIXED)
                        app.control.advance(a.id,Action.REPAIR)
                }
                onIssue(Issue.MISSING)
            }
            return
        }
        val edit=p.edit(id)
        val crop=edit.place(w,h)
        val sig="${m.revision}/$w/$h/${edit.posterMs}/${prefs.energy}"
        val videoKey="${a?.id ?: role}/${m.revision}/${edit.startMs}/${edit.endMs}/${edit.hold}"
        if(sig!=signature) {
            signature=sig
            revision++
            val rev=revision
            key=videoKey
            info=null
            load?.cancel()
            app.playback.withdraw(this)
            val width=w;val height=h
            load=scope.launch {
                val meta=app.media.inspect(m,prefs.energy)
                if(rev!=revision || !active) return@launch
                val b=app.media.bitmap(m,width,height,edit.posterMs)
                if(rev!=revision || !active) { b?.recycle();return@launch }
                info=meta
                if (b==null && (!m.video || !meta.motion)) {
                    val reason=if(meta.issue==Issue.NONE) Issue.MISSING else meta.issue
                    onIssue(reason)
                    if(role==ACTIVE && a!=null && lastError!=sig) {
                        lastError=sig
                        app.repo.mark(m.key,if(reason==Issue.CORRUPT) reason else Issue.MISSING)
                    }
                    return@launch
                }
                if(role==ACTIVE && a!=null && b!=null && lastLoad!=sig) {
                    lastLoad=sig
                    withContext(Dispatchers.IO) { runCatching { app.media.saveFallback(a.id,b) } }
                    if(rev!=revision || !active) { b.recycle();return@launch }
                }
                view?.post(b,crop)
                onIssue(meta.issue)
                sync()
            }
            return
        }
        val meta=info ?: return
        view?.style(crop)
        key=videoKey
        if(!m.video || p.asPoster || (p.mode!=Mode.FIXED && p.policy==Policy.POSTERS)) {
            app.playback.withdraw(this)
            return
        }
        val showing = keyguard.isKeyguardLocked
        val locked = keyguard.isDeviceLocked
        val hasFlags = Build.VERSION.SDK_INT >= 34
        val audio = when {
            role == ACTIVE -> wallpaperSurface(a?.soundDestinations(hasFlags), flags, hasFlags, showing, locked)
            role == PREVIEW && previewAudio && !showing && !locked -> SoundSurface.PREVIEW
            else -> SoundSurface.NONE
        }
        app.playback.offer(this,Request(key,m,p,edit,meta,codec ?: return,role,audio,state.motion(prefs),
            a?.deck?.videoPaused==true || previewPaused,
            { enabled,x,y->view?.motion(enabled,x,y) },{problem->onIssue(problem)},
            live = a.takeIf { role == ACTIVE && hasFlags && audio == SoundSurface.LOCK }))
    }

    private fun schedule(a:Applied?,p:Plan,prefs:Prefs,count:Int) {
        timer?.cancel();timer=null
        val visual=role==ACTIVE && a!=null && !a.needsReview
        val now=app.now()
        val periods=buildList {
            prefs.quiet?.let { add(it) }
            if(visual) addAll(app.repo.state.lib.profiles.filter { it.scheduleEnabled && it.plan.target==a?.plan?.target }.mapNotNull { it.window })
        }
        val next=nextBoundary(periods,ZonedDateTime.now()) ?: Long.MAX_VALUE
        var wake=next
        var due=Long.MAX_VALUE
        if (visual) {
            if (a.deck.canAdvance(p,now) && count>1)
                due=a.deck.remaining(now,p.interval(a.deck.current.orEmpty(),Renderer.LIVE))
            a.deck.pinUntil?.takeIf { it>now.wall }?.let { wake=minOf(wake,it-now.wall) }
            a.overrideUntil?.takeIf { it>now.wall }?.let { wake=minOf(wake,it-now.wall) }
        }
        val wait=minOf(wake,due)
        if (wait==Long.MAX_VALUE) return
        timer=scope.launch {
            delay(wait.coerceAtLeast(80))
            if (!active) return@launch
            if (due<wake && p.finishSegment) {
                val extra=app.playback.remaining(this@Scene)?.coerceAtMost(30000) ?: 0
                delay(minOf(extra, wake-wait))
            }
            if(!active) return@launch
            app.playback.updateGain()
            if (visual) app.control.advance(a.id,Action.AUTO)
            if(isActive && active) sync()
        }
    }
}

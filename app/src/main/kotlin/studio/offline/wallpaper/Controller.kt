package studio.offline.wallpaper

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.view.WindowManager
import androidx.core.net.toUri
import androidx.work.WorkManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import studio.offline.wallpaper.data.now
import studio.offline.wallpaper.domain.*
import studio.offline.wallpaper.domain.Target
import studio.offline.wallpaper.live.WallpaperHost
import java.time.ZonedDateTime

enum class ResultCode { SUCCESS, UNVERIFIED, LINKED, CANCELED, NO_SOURCE, POLICY, FAILED, REPLACED, WRONG_MODE, UNSUPPORTED, PENDING, PICK_LOCK, LOCK_READY, LOCK_UNCONFIRMED }

class Controller(private val app: WallpaperApp) {
    private val lock=Mutex()
    private val repo get() = app.repo
    private val wm by lazy { WallpaperManager.getInstance(app) }
    private val component get()=ComponentName(app,WallpaperHost::class.java)
    val pending=MutableStateFlow<Applied?>(null)
    val lockOutcome = MutableStateFlow<ResultCode?>(null)
    @Volatile var assignment: Target? = null
    val busy=MutableStateFlow(false)
    private fun allowed()=runCatching { wm.isWallpaperSupported && wm.isSetWallpaperAllowed }.getOrDefault(false)
    private fun nativeId(flag:Int) = runCatching { wm.getWallpaperId(flag) }.getOrDefault(-1)
    fun liveIntent()=Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
        .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,component)

    /** An explicit local collection link, never a browser or implicit web fallback. */
    fun lockPicker(): Intent? {
        if (Build.VERSION.SDK_INT < 34) return null
        val pkg = "com.google.android.apps.wallpaper"
        val intent = Intent(Intent.ACTION_VIEW, "https://g.co/wallpaper?collection_id=live_wallpapers".toUri())
            .setPackage(pkg)
        return intent.takeIf { it.resolveActivity(app.packageManager)?.packageName == pkg }
    }

    suspend fun abandonLockSetup() = withContext(Dispatchers.IO) {
        lock.withLock { repo.mutate { it.copy(pendingLock = null) } }
    }

    private fun observed(): Target? = runCatching {
        val home=if (Build.VERSION.SDK_INT>=34) wm.getWallpaperInfo(WallpaperManager.FLAG_SYSTEM)
            else wm.wallpaperInfo
        val lock=if (Build.VERSION.SDK_INT>=34) wm.getWallpaperInfo(WallpaperManager.FLAG_LOCK) else null
        liveDestination(home?.component==component,lock?.component==component,
            wm.getWallpaperId(WallpaperManager.FLAG_SYSTEM),wm.getWallpaperId(WallpaperManager.FLAG_LOCK))
    }.getOrNull()

    private fun owns(a: Applied) = a.sameWallpaperIds(nativeId(1), nativeId(2))

    // The active engine already confirms the component and flags. Recheck the saved
    // system IDs before an automatic start so a replaced wallpaper cannot inherit sound.
    internal fun ownsLock(a: Applied) = Build.VERSION.SDK_INT >= 34 &&
        a.plan.target.includes(Target.LOCK) && owns(a)

    suspend fun verify(bound: Target? = null) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (pending.value != null) return@withLock
            val w=repo.read()
            // An actual non-preview engine also confirms ownership during a package rebind.
            // Only reconcile the live entry on that callback. Native checks belong to resume.
            val current = observed()
            val setup = w.lib.pendingLock
            if (setup != null) {
                val now = app.now()
                val home = nativeId(1)
                val lockId = nativeId(2)
                val confirmed = setup.confirmed(current ?: bound, home, lockId, now)
                if (confirmed != null) {
                    // The system has already assigned our engine to Lock only. This
                    // changes our content and does not perform a second Android write.
                    withContext(NonCancellable) { commit(confirmed) }
                    lockOutcome.value = ResultCode.LOCK_READY
                    return@withLock
                }
                if (bound == null || !setup.fresh(now)) {
                    repo.mutate { it.copy(pendingLock = null) }
                    lockOutcome.value = if (home == setup.draft.homeId && lockId == setup.draft.lockId)
                        ResultCode.CANCELED else ResultCode.LOCK_UNCONFIRMED
                }
            }
            if (Build.VERSION.SDK_INT >= 34 && w.lib.applied.any {
                it.renderer == Renderer.LIVE && it.status == Status.REPLACED
            }) {
                val home = nativeId(1)
                val lockId = nativeId(2)
                repo.mutate { it.recoverLiveStatus(current ?: bound, home, lockId) }
            }
            if (bound != null) return@withLock
            val invalid=w.lib.applied.filter { it.renderer==Renderer.NATIVE && it.running && !owns(it) }
            invalid.forEach { suspendOwnership(it) }
            val oldLive= w.lib.applied.filter { it.renderer==Renderer.LIVE && it.running }
            for(a in oldLive) {
                if(a.plan.target==Target.BOTH && current!=null && current!=Target.BOTH &&
                    (current==Target.HOME && nativeId(2)>0 || current==Target.LOCK && nativeId(1)>0)) {
                    repo.mutate { lib -> lib.replace(a.copy(plan=a.plan.copy(target=current),revision=a.revision+1)) }
                    continue
                }
                val different=runCatching {
                    if(Build.VERSION.SDK_INT>=34) {
                        listOf(Target.HOME,Target.LOCK).filter { a.plan.target.includes(it) }
                            .all { wm.getWallpaperInfo(it.mask)?.component?.let { c-> c!=component } == true ||
                                (wm.getWallpaperInfo(it.mask)==null && nativeId(it.mask)>0) }
                    } else wm.wallpaperInfo?.component!=component && nativeId(1)>0
                }.getOrDefault(false)
                // A temporarily null component with the same Android ID is not a replacement.
                if (different && current?.includes(a.plan.target)!=true && !owns(a)) suspendOwnership(a)
            }
        }
    }
    private suspend fun suspendOwnership(a:Applied) {
        repo.mutate { it.replace(a.copy(status=Status.REPLACED)) }
        cancel(a.id)
        if (a.renderer==Renderer.LIVE) withContext(Dispatchers.Main) { app.playback.stopSound() }
    }
    private fun cancel(id:String) { WorkManager.getInstance(app).cancelUniqueWork("wallpaper:$id") }

    internal fun needsWork(id: String): Boolean =
        if (id == "refresh") repo.config.refreshDaily else repo.state.lib.nativePeriod(id) != null

    /**
     * WorkManager and the catalog have separate databases. A process can exit between
     * a committed replacement and cancellation of the previous assignment's work.
     * Reconcile exact request IDs on startup so a newer request cannot be canceled by name.
     */
    internal suspend fun reconcileWork() {
        repo.read()
        val manager = WorkManager.getInstance(app)
        val requests = manager.getWorkInfosByTagFlow(ChangeWork::class.java.name).first()
        for (request in requests) {
            if (request.state.isFinished) continue
            val tag = request.tags.firstOrNull { it.startsWith("wallpaper:") } ?: continue
            if (!needsWork(tag.removePrefix("wallpaper:"))) manager.cancelWorkById(request.id)
        }
        schedule()
    }

    fun schedule() {
        val w = repo.state
        if (!w.loaded) return
        for (a in w.lib.applied) {
            if (a.renderer != Renderer.NATIVE) continue
            val interval = w.lib.nativePeriod(a.id)
            if (interval == null) cancel(a.id) else app.enqueue(a.id, interval)
        }
        if (repo.config.refreshDaily) app.enqueue("refresh", 86400) else cancel("refresh")
    }

    @Suppress("DEPRECATION")
    fun screen(): Pair<Int,Int> {
        val dm=app.resources.displayMetrics
        val r=runCatching {
            if(Build.VERSION.SDK_INT>=30) {
                val display=app.getSystemService(android.hardware.display.DisplayManager::class.java)
                    .getDisplay(android.view.Display.DEFAULT_DISPLAY)
                val context=app.createDisplayContext(display)
                    .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION,null)
                val rect=context.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
                rect.width() to rect.height()
            } else android.util.DisplayMetrics().let {
                app.getSystemService(WindowManager::class.java).defaultDisplay.getRealMetrics(it)
                it.widthPixels to it.heightPixels
            }
        }.getOrDefault(dm.widthPixels to dm.heightPixels)
        return r.first.coerceAtLeast(1) to r.second.coerceAtLeast(1)
    }

    private fun stillAssigned(a: Applied): Boolean =
        Build.VERSION.SDK_INT >= 34 && a.matchesLiveScreen(observed(), nativeId(1), nativeId(2))

    suspend fun mayUpdate(a: Applied): Boolean = withContext(Dispatchers.IO) {
        app.repo.read().lib.liveCandidate(a.plan.target)?.id == a.id && stillAssigned(a)
    }

    suspend fun begin(p:Plan, updateId: String? = null, pickLock: Boolean = false):ResultCode=withContext(Dispatchers.IO) {
        lock.withLock {
            if(pending.value!=null) return@withLock ResultCode.PENDING
            busy.value=true
            try {
                if(!allowed()) return@withLock ResultCode.POLICY
                val w=repo.read()
                val candidates=w.eligible(p)
                val m=candidates.find { it.key==p.selected } ?: (if (p.mode!=Mode.FIXED) candidates.firstOrNull() else null)
                    ?: return@withLock ResultCode.NO_SOURCE
                val plan=p.copy(selected=m.key)
                val route=plan.route(m)
                if(m.video && !app.media.readable(m)) {
                    repo.mark(m.key,Issue.MISSING)
                    return@withLock ResultCode.NO_SOURCE
                }
                val meta=app.media.inspect(m)
                if (meta.issue in setOf(Issue.MISSING,Issue.CORRUPT,Issue.PROTECTED)) {
                    repo.mark(m.key,meta.issue)
                    return@withLock ResultCode.NO_SOURCE
                }
                if(m.video && !validate(plan.edit(m.key),meta.duration)) return@withLock ResultCode.FAILED
                if (updateId != null) {
                    // An update never launches the picker or writes a different destination.
                    // Recheck after media inspection in case the user changed wallpapers.
                    if (route != Renderer.LIVE) return@withLock ResultCode.WRONG_MODE
                    val current = repo.state
                    val active = current.lib.liveCandidate(plan.target)
                    if (active == null || active.id != updateId || !stillAssigned(active))
                        return@withLock ResultCode.REPLACED
                    val keys = current.eligible(plan).map { it.key }
                    if (m.key !in keys) return@withLock ResultCode.NO_SOURCE
                    val next = active.withLiveContent(plan, keys, app.now())
                    withContext(NonCancellable) { commit(next) }
                    return@withLock ResultCode.SUCCESS
                }
                val deck=Deck.start(m.key,candidates.map { it.key },plan,app.now(),route)
                var a=Applied(plan=plan,renderer=route,deck=deck)
                if(route==Renderer.LIVE) {
                    if(!app.packageManager.hasSystemFeature("android.software.live_wallpaper")) return@withLock ResultCode.UNSUPPORTED
                    if (pickLock) {
                        if (plan.target != Target.LOCK || lockPicker() == null) return@withLock ResultCode.UNSUPPORTED
                        val home = nativeId(1)
                        if (home < 0) return@withLock ResultCode.LOCK_UNCONFIRMED
                        val now = app.now()
                        val staged = a.copy(homeId = home, lockId = nativeId(2), status = Status.WAITING)
                        lockOutcome.value = null
                        repo.mutate { it.copy(pendingLock = LockSetup(staged, now.elapsed, now.boot)) }
                        return@withLock ResultCode.PICK_LOCK
                    }
                    assignment=null
                    pending.value=a
                    return@withLock ResultCode.PENDING
                }
                val (x,y)=screen()
                val b=app.media.prepared(m,x,y,plan.edit(m.key)) ?: return@withLock ResultCode.NO_SOURCE
                try {
                    currentCoroutineContext().ensureActive()
                    a=write(a,b) ?: return@withLock ResultCode.FAILED
                    withContext(NonCancellable) { commit(a) }
                } finally { b.recycle() }
                if (a.status==Status.UNVERIFIED) ResultCode.UNVERIFIED else ResultCode.SUCCESS
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) { repo.diagnostics.log("apply_native",e);ResultCode.FAILED }
            finally { busy.value=false }
        }
    }
    private fun write(a:Applied,bitmap:Bitmap):Applied? {
        if(!allowed()) return null
        val result=wm.setBitmap(bitmap,null,false,a.plan.target.mask)
        if(result<=0) return null
        val home=nativeId(1)
        val lock=nativeId(2)
        val checked=when(a.plan.target) {
            Target.HOME -> result==home
            Target.LOCK -> result==lock
            Target.BOTH -> result==home && (lock==result || lock<0)
        }
        return a.copy(homeId=home,lockId=lock,status=if(checked) Status.APPLIED else Status.UNVERIFIED)
    }
    suspend fun finishLive(confirmed:Boolean):ResultCode=withContext(Dispatchers.IO) {
        lock.withLock {
            val a=pending.value ?: return@withLock ResultCode.CANCELED
            try {
                if(!confirmed) return@withLock ResultCode.CANCELED
                val destination=assignment ?: observed()
                if(destination==null) return@withLock ResultCode.UNVERIFIED
                if (a.plan.target == Target.LOCK && destination != Target.LOCK)
                    return@withLock ResultCode.LOCK_UNCONFIRMED
                val linked=destination==Target.BOTH && a.plan.target!=Target.BOTH
                val verified=Build.VERSION.SDK_INT>=34 && (destination==a.plan.target || linked)
                val plan=a.plan.copy(target=destination)
                // Time spent in the picker does not count towards the first rotation.
                val interval=plan.interval(plan.selected,Renderer.LIVE)
                val deck=a.deck.reset(app.now(),interval).copy(savedRemaining=if(plan.visibleOnly) interval else null)
                val applied=a.copy(plan=plan,deck=deck,homeId=nativeId(1),lockId=nativeId(2),
                    status=if(verified) Status.APPLIED else Status.UNVERIFIED)
                withContext(NonCancellable) { commit(applied,linked) }
                when {
                    linked -> ResultCode.LINKED
                    verified -> ResultCode.SUCCESS
                    else -> ResultCode.UNVERIFIED
                }
            } finally { pending.value=null;assignment=null }
        }
    }

    private suspend fun commit(a:Applied,linked:Boolean=false) {
        val old=repo.state.lib.applied
        repo.transact { it.commitAssignment(a,linked) }
        val ids=repo.state.lib.applied.map { it.id }
        old.filter { it.id !in ids }.forEach { cancel(it.id) }
        if(a.renderer==Renderer.NATIVE && old.any { it.renderer==Renderer.LIVE && it.id !in ids })
            withContext(Dispatchers.Main) { app.playback.stopSound() }
        schedule()
        repo.diagnostics.log("applied_${a.renderer}_${a.plan.target}")
    }

    private fun profile(w:World,a:Applied,now:Now):Applied {
        if(a.deck.paused || a.deck.browsing || a.deck.pinned(now) || a.overrideUntil==0L ||
            (a.overrideUntil ?: 0L)>now.wall) return a
        val winner=winner(w.lib.profiles.filter { it.plan.target==a.plan.target },ZonedDateTime.now())
        if(winner?.id==a.profileId) return a
        val p=winner?.plan ?: a.plan
        val items=w.eligible(p)
        val m=items.firstOrNull { it.key==p.selected } ?: (if(p.mode==Mode.FIXED) null else items.firstOrNull()) ?: return a
        if(p.route(m)!=a.renderer) return a
        return a.copy(profileId=winner?.id,deck=Deck.start(m.key,items.map { it.key },p,now,a.renderer),
            overrideUntil=null)
    }

    /** All writes share this lock. Recheck both OS ownership and config just before the side effect. */
    suspend fun advance(id:String,action:Action,until:Long=0,worker:Boolean=false):ResultCode=withContext(Dispatchers.IO) {
        lock.withLock {
            val w=repo.read()
            val a=w.lib.applied.firstOrNull { it.id==id && it.running } ?: return@withLock ResultCode.REPLACED
            if(worker && a.renderer!=Renderer.NATIVE) return@withLock ResultCode.CANCELED
            if(a.needsReview && action==Action.AUTO) return@withLock ResultCode.NO_SOURCE
            if(a.renderer==Renderer.NATIVE && (!owns(a) || a.status!=Status.APPLIED)) {
                suspendOwnership(a);return@withLock ResultCode.REPLACED
            }
            val now=app.now()
            val target=if (action==Action.AUTO) profile(w,a,now) else a
            val p=w.lib.effective(target)
            var candidates=w.eligible(p)
            var deck=if (target.profileId!=a.profileId) target.deck
                else target.deck.move(action,candidates.map { it.key },p,now,a.renderer,until)
            if (deck.current==a.deck.current && a.profileId==target.profileId && action!=Action.REPAIR) {
                if (deck!=a.deck) repo.mutate { it.replace(a.copy(deck=deck)) }
                if (!worker && a.renderer==Renderer.NATIVE) schedule()
                return@withLock ResultCode.SUCCESS
            }
            repeat(5) {
                if (candidates.isEmpty()) return@repeat
                val m=candidates.firstOrNull { it.key==deck.current } ?: candidates.first()
                if (p.mode==Mode.FIXED && action==Action.REPAIR) return@repeat
                if (a.renderer==Renderer.NATIVE && m.video && !p.asPoster && p.policy!=Policy.POSTERS) return@withLock ResultCode.WRONG_MODE
                val readable=!m.video || app.media.readable(m)
                if (readable && a.renderer==Renderer.LIVE) {
                    val info=app.media.inspect(m)
                    if(info.issue !in setOf(Issue.CORRUPT,Issue.MISSING,Issue.PROTECTED)) {
                        // The old video may still hold the decoder. Defer the new poster until
                        // Scene releases that owner, instead of marking a busy video missing.
                        val ready=if(m.video) validate(p.edit(m.key),info.duration)
                            else app.media.bitmap(m,360,640)?.let { it.recycle();true } ?: false
                        if (ready) {
                            if (repo.state.lib.applied.firstOrNull { it.id==a.id }!=a ||
                                repo.state.eligible(p).none { it.key==m.key }) return@withLock ResultCode.CANCELED
                            repo.mutate { it.replace(target.copy(deck=deck,revision=a.revision+1,needsReview=false)) }
                            return@withLock ResultCode.SUCCESS
                        }
                    }
                } else if(readable) {
                    val (x,y)=screen()
                    val b=app.media.prepared(m,x,y,p.edit(m.key))
                    if(b!=null) try {
                        currentCoroutineContext().ensureActive()
                        if (repo.state.lib.applied.firstOrNull { it.id==a.id }!=a ||
                            repo.state.eligible(p).none { it.key==m.key }) return@withLock ResultCode.CANCELED
                        if(!owns(a)) { suspendOwnership(a);return@withLock ResultCode.REPLACED }
                        val updated=write(target.copy(deck=deck,revision=a.revision+1,needsReview=false),b) ?: return@withLock ResultCode.FAILED
                        withContext(NonCancellable) { repo.mutate { it.replace(updated) } }
                        if(!worker) schedule()
                        return@withLock ResultCode.SUCCESS
                    } finally { b.recycle() }
                }
                repo.mark(m.key,Issue.MISSING)
                candidates=candidates.filterNot { it.key==m.key }
                deck=target.deck.move(Action.REPAIR,candidates.map { it.key },p,now,a.renderer)
            }
            // Do not let a due timer immediately start another batch of failures.
            repo.mutate { lib -> lib.replace(a.copy(needsReview=true)) }
            if(a.renderer==Renderer.NATIVE && !worker) schedule()
            repo.errors.tryEmit("repair")
            ResultCode.NO_SOURCE
        }
    }
    suspend fun visibility(id:String,visible:Boolean)=withContext(Dispatchers.IO) {
        lock.withLock {
            repo.mutate { lib ->
                val a=lib.applied.firstOrNull { it.id==id && it.renderer==Renderer.LIVE } ?: return@mutate lib
                val p=lib.effective(a)
                if(!p.mode.timed || !p.visibleOnly) return@mutate lib
                val ms=p.interval(a.deck.current.orEmpty(),Renderer.LIVE)
                val d=if(visible) a.deck.show(app.now(),ms) else a.deck.hide(app.now(),ms)
                lib.replace(a.copy(deck=d))
            }
        }
    }
}

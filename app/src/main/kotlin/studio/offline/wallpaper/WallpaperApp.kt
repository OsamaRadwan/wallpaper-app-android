package studio.offline.wallpaper

import android.app.Application
import android.content.Context
import androidx.work.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import studio.offline.wallpaper.data.*
import studio.offline.wallpaper.domain.*
import studio.offline.wallpaper.live.Playback
import java.util.concurrent.TimeUnit

class WallpaperApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    lateinit var repo: Repository
    lateinit var media: MediaKit
    lateinit var sources: Sources
    lateinit var control: Controller
    lateinit var playback: Playback
    override fun onCreate() {
        super.onCreate()
        repo = Repository(this,scope)
        media = MediaKit(this) { repo.config }
        sources = Sources(this,repo,media)
        control = Controller(this)
        playback = Playback(this)
        connectCatalog()
    }
    fun connectCatalog() {
        repo.task {
            val w=repo.read()
            w.lib.sources.filter { it.kind==Origin.TREE && it.enabled }.forEach { sources.observe(it) }
            media.imports.listFiles()?.filter { it.name.endsWith(".part") &&
                System.currentTimeMillis() - it.lastModified() > 86_400_000 }?.forEach { it.delete() }
            control.reconcileWork()
        }
    }
    @Suppress("DEPRECATION") // Still delivered on the older Android versions we support.
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level>=TRIM_MEMORY_UI_HIDDEN || level>=TRIM_MEMORY_RUNNING_LOW) media.trim()
        if (level==TRIM_MEMORY_RUNNING_CRITICAL || level>=TRIM_MEMORY_BACKGROUND) playback.memoryPressure()
    }
}
val Context.app: WallpaperApp get() = applicationContext as WallpaperApp

class ChangeWork(ctx: Context, params: WorkerParameters):CoroutineWorker(ctx,params) {
    override suspend fun doWork():Result {
        val id=inputData.getString("id") ?: return Result.failure()
        val app=applicationContext.app
        return try {
            val w = app.repo.read()
            if (!isStopped && app.control.needsWork(id)) {
                if (id == "refresh") {
                    w.lib.sources.filter { it.enabled && it.kind == Origin.TREE && it.status == State.READY }
                        .forEach { app.sources.refresh(it.id).join() }
                } else app.control.advance(id, Action.AUTO, worker = true)
            }
            // A periodic success alone would enqueue another run, even for an obsolete ID.
            if (!app.control.needsWork(id)) WorkManager.getInstance(app).cancelWorkById(this.id)
            Result.success()
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) { app.repo.diagnostics.log("worker",e); Result.failure() }
    }
}

internal fun Context.enqueue(id:String,seconds:Long) {
    val request=PeriodicWorkRequestBuilder<ChangeWork>(seconds.coerceAtLeast(900),TimeUnit.SECONDS)
        .setInitialDelay(seconds.coerceAtLeast(900),TimeUnit.SECONDS)
        .setInputData(workDataOf("id" to id)).addTag("wallpaper:$id").build()
    WorkManager.getInstance(this).enqueueUniquePeriodicWork("wallpaper:$id",ExistingPeriodicWorkPolicy.UPDATE,request)
}

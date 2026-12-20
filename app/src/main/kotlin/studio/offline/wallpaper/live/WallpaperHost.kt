package studio.offline.wallpaper.live

import android.app.wallpaper.WallpaperDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import android.os.Build
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import androidx.annotation.RequiresApi
import studio.offline.wallpaper.app
import studio.offline.wallpaper.domain.Target
import java.io.FileDescriptor
import java.io.PrintWriter

class WallpaperHost : WallpaperService() {
    // Reset only on a real sleep/unlock boundary. Engine callbacks can repeat many
    // times during one wake, even after another player has taken audio focus.
    private val boundary = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            app.playback.endWake()
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 34) ContextCompat.registerReceiver(this, boundary, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 34) unregisterReceiver(boundary)
        super.onDestroy()
    }

    override fun onCreateEngine():Engine = Host(null)
    @RequiresApi(36)
    override fun onCreateEngine(description:WallpaperDescription):Engine = Host(description.id)

    inner class Host(private val instance:String?):Engine() {
        private lateinit var scene:Scene
        private fun flags()=if(Build.VERSION.SDK_INT>=34) wallpaperFlags else 0
        override fun onCreate(surfaceHolder:SurfaceHolder) {
            super.onCreate(surfaceHolder)
            setTouchEventsEnabled(false)
            setOffsetNotificationsEnabled(false)
            val destinations = flags()
            scene=Scene(app,if(isPreview) Scene.SYSTEM else Scene.ACTIVE,instance,destinations)
            if (!isPreview) Target.of(destinations)?.let { bound ->
                app.repo.task { app.control.verify(bound) }
            }
        }
        @RequiresApi(36)
        override fun onApplyWallpaper(which:Int):WallpaperDescription {
            val a = app.control.pending.value ?: app.repo.state.lib.pendingLock
                ?.takeIf { which == Target.LOCK.mask }?.draft
            val id=a?.instanceId ?: instance ?: app.repo.state.lib.applied.lastOrNull {
                it.renderer==studio.offline.wallpaper.domain.Renderer.LIVE }?.instanceId ?: "default"
            if (app.control.pending.value != null) app.control.assignment=Target.of(which)
            return WallpaperDescription.Builder().setId(id).build()
        }
        override fun onWallpaperFlagsChanged(which:Int) {
            if(::scene.isInitialized) scene.onAssignment(which)
            if (!isPreview && which == Target.LOCK.mask && app.repo.state.lib.pendingLock != null) {
                app.repo.task { app.control.verify(Target.LOCK) }
            }
        }
        // Android's service diagnostic only. Keep media names, paths and images private.
        override fun dump(prefix: String, fd: FileDescriptor, out: PrintWriter, args: Array<out String>?) {
            super.dump(prefix, fd, out, args)
            if (::scene.isInitialized) {
                out.println("${prefix}Wallpaper App preview=$isPreview flags=${flags()} videoFrames=${scene.presentedFrames} sessionAudio=${app.playback.soundingOn}")
            }
        }
        override fun onSurfaceCreated(holder:SurfaceHolder) {
            super.onSurfaceCreated(holder)
            scene.attach(holder.surface,holder.surfaceFrame.width(),holder.surfaceFrame.height())
        }
        override fun onSurfaceChanged(holder:SurfaceHolder,format:Int,width:Int,height:Int) {
            scene.resize(width,height)
        }
        override fun onVisibilityChanged(visible:Boolean) {
            if(::scene.isInitialized) scene.setVisible(visible)
        }
        override fun onSurfaceRedrawNeeded(holder:SurfaceHolder) {
            if(::scene.isInitialized) scene.repost()
        }
        override fun onSurfaceDestroyed(holder:SurfaceHolder) {
            if(::scene.isInitialized) scene.detach()
            super.onSurfaceDestroyed(holder)
        }
        override fun onDestroy() {
            if(::scene.isInitialized) scene.close()
            super.onDestroy()
        }
    }
}

package studio.offline.wallpaper.live

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.*
import android.content.pm.ServiceInfo
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat

import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import studio.offline.wallpaper.*

@androidx.annotation.OptIn(UnstableApi::class)
class SoundService : MediaSessionService() {
    companion object {
        const val START="studio.offline.wallpaper.SOUND"
        private const val STOP="studio.offline.wallpaper.STOP"
        private const val TOGGLE="studio.offline.wallpaper.MUTE"
        private const val CHANNEL="wallpaper_playback"
        private const val ID=417
    }
    private var session:MediaSession?=null
    private var foreground=false
    private val receiver=object:BroadcastReceiver() {
        override fun onReceive(context:Context,intent:Intent) {
            if(intent.action==AudioManager.ACTION_AUDIO_BECOMING_NOISY) app.playback.stopByUser(SoundState.DISCONNECTED)
        }
    }
    private val devices=object:AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removed:Array<out AudioDeviceInfo>) {
            if(removed.any { it.isSink && it.type!=AudioDeviceInfo.TYPE_BUILTIN_SPEAKER })
                app.playback.stopByUser(SoundState.DISCONNECTED)
        }
        override fun onAudioDevicesAdded(added:Array<out AudioDeviceInfo>) {
            if(foreground) app.playback.updateGain()
        }
    }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL,getString(R.string.playback),NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false);setSound(null,null)
            })
        ContextCompat.registerReceiver(this,receiver,IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        getSystemService(AudioManager::class.java).registerAudioDeviceCallback(devices,Handler(Looper.getMainLooper()))
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        when(intent?.action) {
            START -> if (!foreground && app.playback.status.value != SoundState.STARTING) {
                stopSelf()
            } else if (!foreground) {
                try {
                    val controls=app.playback.openSession(this)
                    session=MediaSession.Builder(this,controls).setSessionActivity(openApp()).build()
                    addSession(session!!)
                    startForeground(ID,notification(),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
                    foreground=true
                    app.playback.promoted()
                } catch(e:Exception) {
                    app.repo.task { app.repo.diagnostics.log("sound_denied",e) }
                    app.playback.stopSound(SoundState.DENIED)
                    stopSelf()
                }
            }
            STOP -> app.playback.stopByUser()
            TOGGLE -> if (foreground) app.playback.mute(!app.playback.isMuted) else stopSelf()
            else -> if (foreground) super.onStartCommand(intent,flags,startId) else stopSelf()
        }
        return Service.START_NOT_STICKY
    }
    override fun onGetSession(controllerInfo:MediaSession.ControllerInfo):MediaSession? =
        session?.takeIf { controllerInfo.isTrusted || controllerInfo.packageName==packageName }

    override fun onUpdateNotification(session:MediaSession,startInForegroundRequired:Boolean) { refresh() }
    internal fun refresh() {
        if(foreground && session!=null) runCatching {
            startForeground(ID,notification(),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        }.onFailure { app.playback.stopSound(SoundState.DENIED) }
    }
    private fun openApp()=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun control(action:String)=PendingIntent.getService(this,0,
        Intent(this,SoundService::class.java).setAction(action),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun notification():Notification {
        val muted=app.playback.isMuted
        return Notification.Builder(this,CHANNEL)
            .setContentTitle(getString(R.string.playback))
            .setSmallIcon(R.drawable.ic_sound)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setContentIntent(openApp())
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setStyle(Notification.MediaStyle().setMediaSession(session!!.platformToken).setShowActionsInCompactView(0,1))
            .addAction(Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(this,if (muted) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause),
                getString(if(muted) R.string.resume_sound else R.string.mute),control(TOGGLE)).build())
            .addAction(Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(this,android.R.drawable.ic_menu_close_clear_cancel),
                getString(R.string.stop_sound),control(STOP)).build()).build()
    }
    private fun closeSession() {
        foreground=false
        session?.let { session=null;removeSession(it);it.release() }
        app.playback.detach(this)
    }
    internal fun finish() {
        closeSession()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    override fun onDestroy() {
        closeSession()
        unregisterReceiver(receiver)
        getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(devices)
        super.onDestroy()
    }
}

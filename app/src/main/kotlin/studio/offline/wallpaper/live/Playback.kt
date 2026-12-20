package studio.offline.wallpaper.live

import android.app.KeyguardManager
import android.content.*
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.UserManager
import android.os.SystemClock
import android.view.Surface
import androidx.core.content.ContextCompat
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import studio.offline.wallpaper.WallpaperApp
import studio.offline.wallpaper.data.Info
import studio.offline.wallpaper.domain.*
import studio.offline.wallpaper.domain.Target
import java.time.ZonedDateTime
import android.media.AudioAttributes as PlatformAttributes

enum class SoundState { OFF, STARTING, READY, PLAYING, MUTED, QUIET, PRIVATE_ONLY, NO_FOCUS, DISCONNECTED, EXPIRED, DENIED, PAUSED }

internal data class Request(
    val key: String, val media: Media, val plan: Plan, val edit: Edit, val info: Info,
    val surface: Surface, val priority: Int, val audio: SoundSurface,
    val eligible: Boolean, val paused: Boolean,
    val motion: (Boolean,Int,Int)->Unit, val problem: (Issue)->Unit,
    val live: Applied? = null
)

/** All player, focus and lease transitions run on main. Only the EGL owner sees decoded frames. */
@androidx.annotation.OptIn(UnstableApi::class)
class Playback internal constructor(private val app: WallpaperApp, private val decoders: MediaCodecSelector) {
    constructor(app: WallpaperApp) : this(app, MediaCodecSelector { mime, secure, tunneling ->
        val choices = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling)
        if (mime.startsWith("video/")) choices.filter { it.hardwareAccelerated && !it.softwareOnly } else choices
    })
    private val requests=linkedMapOf<Any,Request>()
    private var owner:Any?=null
    private var playing:Request?=null
    private val saved=linkedMapOf<String,Long>()
    private var player:ExoPlayer?=null
    private var controls:SoundControls?=null
    private var leaseJob:Job?=null
    private var lease=false
    private val held=mutableSetOf<String>()
    private val broken=mutableSetOf<String>()
    private var audioBroken=false
    private var idle:Job?=null
    private val timeout = SoundTimeout()
    private enum class SessionSource { APP, PREVIEW, TILE, WAKE }
    private var source = SessionSource.APP
    private var wakeAttempted = false
    private var wakeSuspended = false
    @Volatile internal var soundingOn = SoundSurface.NONE
        private set
    private var service: SoundService?=null
    private var muted=false
    private var focus=false
    private var track=-1
    private var throttle=false
    private var safetyJob:Job?=null
    private val am=app.getSystemService(AudioManager::class.java)
    private val attributes=PlatformAttributes.Builder().setUsage(PlatformAttributes.USAGE_MEDIA)
        .setContentType(PlatformAttributes.CONTENT_TYPE_MOVIE).build()
    private val focusRequest=AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(attributes).setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener({ change ->
            if (change<=AudioManager.AUDIOFOCUS_LOSS && focus) {
                stopSound(SoundState.NO_FOCUS)
            }
        },Handler(Looper.getMainLooper())).build()

    val status=MutableStateFlow(SoundState.OFF)
    val sessionActive get()=service!=null
    val hasDecoder get()=lease && player?.mediaItemCount!=0
    internal val outputGain get()=player?.volume ?: 0f
    val isAudible get()=status.value==SoundState.PLAYING && outputGain>0 &&
        player?.currentTracks?.isTypeSelected(C.TRACK_TYPE_AUDIO)==true
    private val listener=object:Player.Listener {
        override fun onPlaybackStateChanged(playbackState:Int) {
            if (playbackState==Player.STATE_ENDED) {
                val r=playing ?: return
                if(r.edit.hold) {
                    held.add(r.key)
                    saved.remove(r.key)
                    app.scope.launch { reconcile() }
                }
            }
        }
        override fun onPlayerError(error:PlaybackException) {
            val r=playing ?: return
            val audio=error.errorCode in 5000..5999 ||
                error.cause?.message?.contains("audio",ignoreCase=true)==true
            app.repo.task { app.repo.diagnostics.log("playback_${error.errorCode}") }
            app.scope.launch {
                if (playing?.key!=r.key) return@launch
                if (audio && !audioBroken) {
                    audioBroken=true
                    stopSound(SoundState.DENIED)
                    player?.prepare()
                    player?.play()
                    r.problem(Issue.AUDIO)
                } else {
                    broken.add(r.key)
                    r.problem(Issue.FORMAT)
                    stopSound(SoundState.DENIED)
                    reconcile()
                }
            }
        }
        override fun onIsPlayingChanged(isPlaying:Boolean) {
            if (service!=null && !isPlaying && playing!=null) armIdle()
            if (isPlaying && playing!=null) updateGain()
        }
        override fun onTracksChanged(tracks:Tracks) {
            if(service==null || track<0) return
            val groups=tracks.groups.filter { it.type==C.TRACK_TYPE_AUDIO && it.isSupported }
            val group=groups.getOrNull(track) ?: return
            val p=player ?: return
            val override=TrackSelectionOverride(group.mediaTrackGroup,0)
            if(p.trackSelectionParameters.overrides[group.mediaTrackGroup]!=override)
                p.trackSelectionParameters=p.trackSelectionParameters.buildUpon().setOverrideForType(override).build()
            if (tracks.isTypeSelected(C.TRACK_TYPE_AUDIO)) updateGain()
        }
    }
    private fun ensurePlayer():ExoPlayer {
        player?.let { return it }
        val factory=DefaultRenderersFactory(app)
            .setEnableDecoderFallback(false)
            .setMediaCodecSelector(decoders)
        val load=DefaultLoadControl.Builder().setBufferDurationsMs(1000,4500,300,650)
            .setTargetBufferBytes(16*1024*1024).setPrioritizeTimeOverSizeThresholds(false).build()
        return ExoPlayer.Builder(app,factory).setLoadControl(load).build().apply {
            volume=0f
            setAudioAttributes(androidx.media3.common.AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),false)
            trackSelectionParameters=trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,true).build()
            addListener(listener)
            player=this
        }
    }
    internal fun offer(token:Any,request:Request) {
        val old=requests.put(token,request)
        if (old?.key!=request.key) {
            old?.let { held.remove(it.key);broken.remove(it.key) }
        }
        reconcile()
    }
    internal fun withdraw(token:Any,forever:Boolean=false) {
        val old=requests.remove(token)
        if (old != null) {
            // A "play once" Lock clip should play once on each new wake, even if
            // the previous wake ended with its poster held on screen.
            if (forever || app.repo.config.wakeEnabled(old.live)) held.remove(old.key)
            if (forever) broken.remove(old.key)
        }
        reconcile()
    }
    fun remaining(token:Any):Long? {
        if (owner!==token) return null
        val p=player ?:return null
        return (p.duration-p.currentPosition).takeIf { it>0 && p.duration!=C.TIME_UNSET }
    }
    fun memoryPressure() {
        if(requests.isEmpty()) return
        throttle=true
        reconcile()
        safetyJob?.cancel()
        safetyJob=app.scope.launch { delay(30000);throttle=false;reconcile() }
    }
    private fun pick()=if(throttle) null else requests.entries
        .filter { (_,r)-> r.eligible && r.surface.isValid && r.info.motion && r.key !in broken && r.key !in held && !r.paused }
        .maxByOrNull { it.value.priority }

    private fun reconcile() {
        val best=pick()
        val next=best?.value
        if (owner===best?.key && next!=null && playing?.key==next.key && next.surface===playing?.surface) {
            playing=next
            updateGain()
            return
        }
        if (playing!=null) {
            val was=playing!!
            val keep = was.plan.resumePosition || requests.containsKey(owner)
            terminate(keep)
        }
        if (best==null) {
            leaseJob?.cancel();leaseJob=null
            armIdle()
            return
        }
        if (leaseJob?.isActive==true) return
        val job=app.scope.launch(start=CoroutineStart.LAZY) {
            app.media.decoder.lock(this@Playback)
            lease=true
            try {
                val chosen=pick() ?: run { releaseLease();return@launch }
                val r=chosen.value
                owner=chosen.key
                playing=r
                audioBroken=false
                val p=ensurePlayer()
                val clip=MediaItem.ClippingConfiguration.Builder().setStartPositionMs(r.edit.startMs)
                r.edit.endMs?.let { clip.setEndPositionMs(it) }
                val media=MediaItem.Builder().setMediaId("wallpaper")
                    .setUri(app.media.uri(r.media)).setClippingConfiguration(clip.build())
                    .setMediaMetadata(MediaMetadata.Builder().setTitle(app.getString(studio.offline.wallpaper.R.string.playback)).build())
                    .build()
                p.setVideoSurface(r.surface)
                p.repeatMode=if(r.edit.hold) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
                r.motion(true,r.info.width,r.info.height)
                p.setMediaItem(media,saved.remove(r.key) ?: 0)
                updateGain()
                p.prepare()
                p.play()
            } catch (e:Exception) {
                app.repo.task { app.repo.diagnostics.log("decoder_start",e) }
                playing?.let { broken.add(it.key);it.problem(Issue.FORMAT) }
                terminate(false)
                stopSound(SoundState.DENIED)
            }
        }
        leaseJob=job
        job.start()
    }
    private fun releaseLease() {
        if(lease) { lease=false;app.media.decoder.unlock(this) }
    }
    private fun terminate(keep:Boolean) {
        val r=playing
        val p=player
        playing=null
        owner=null
        if (r!=null && p!=null) {
            if (keep && r.key !in held) {
                saved[r.key]=p.currentPosition.coerceAtLeast(0)
                if(saved.size>12) saved.remove(saved.keys.first())
            }
            quiet()
            p.pause()
            p.stop()
            p.clearVideoSurface()
            p.clearMediaItems()
            r.motion(false,1,1)
        }
        if(service==null) disposePlayer()
        releaseLease()
        armIdle()
    }
    private fun disposePlayer() {
        val p=player ?: return
        controls?.release()
        controls=null
        player=null
        p.removeListener(listener)
        p.release()
    }

    /** App, preview and tile requests come directly from an explicit user gesture. */
    fun requestSound(context:Context, preview: Boolean = false, lockOnly: Boolean = false) {
        if (sessionActive && timeout.expired(SystemClock.elapsedRealtime())) stopSound(SoundState.EXPIRED)
        if (sessionActive) {
            if (!preview && !lockOnly) source = SessionSource.APP
            mute(false)
            return
        }
        source = when {
            preview -> SessionSource.PREVIEW
            lockOnly -> SessionSource.TILE
            else -> SessionSource.APP
        }
        startService(context)
    }

    private fun startService(context: Context) {
        status.value = SoundState.STARTING
        runCatching { ContextCompat.startForegroundService(context,Intent(context,SoundService::class.java)
            .setAction(SoundService.START)) }.onFailure { error ->
            app.repo.task { app.repo.diagnostics.log("sound_denied",error) }
            status.value = SoundState.DENIED
        }
    }

    /** A wake is an opportunity for a new Lock-only session, never a keep-alive. */
    private fun tryWake(r: Request, prefs: Prefs) {
        if (wakeAttempted || wakeSuspended || Build.VERSION.SDK_INT < 34 ||
            status.value == SoundState.STARTING || !prefs.canWake(r.live, r.audio, r.priority == Scene.ACTIVE) ||
            !r.eligible || r.paused || !r.surface.isValid || !r.info.sound || audioBroken) return
        val live = r.live ?: return
        if (!app.getSystemService(PowerManager::class.java).isInteractive ||
            !app.getSystemService(UserManager::class.java).isUserUnlocked ||
            !app.getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
        val private = !prefs.headphonesOnly || privateRoute()
        val quietTime = prefs.quiet?.contains(ZonedDateTime.now()) == true
        if (audibleGain(prefs, r.plan, r.edit, true, true, r.audio, private, quietTime) <= 0f) return
        // Never fight a call or an existing media player, or retry a denial in a loop.
        wakeAttempted = true
        if (!app.control.ownsLock(live)) return
        if (am.mode != AudioManager.MODE_NORMAL || am.isMusicActive) {
            status.value = SoundState.NO_FOCUS
            return
        }
        source = SessionSource.WAKE
        startService(app)
    }

    internal fun endWake() {
        wakeAttempted = false
        if (!sessionActive && status.value != SoundState.STARTING) return
        val prefs = app.repo.config
        // A paused preview otherwise occupies the sole session during a quick wake.
        // End it at screen off, keeping preview gestures separate from Lock consent.
        if (source == SessionSource.WAKE || (source == SessionSource.PREVIEW &&
                !prefs.wakePaused && prefs.wakeSoundFor != null && prefs.soundEnabled(Target.LOCK))) {
            stopSound()
        }
    }

    fun stopPreviewSound() {
        if (source == SessionSource.PREVIEW) stopSound()
    }

    /** Stop and notification controls pause future wakes as well as the current one. */
    fun stopByUser(reason: SoundState = SoundState.OFF) {
        if (source != SessionSource.PREVIEW || !sessionActive) pauseWakes(true)
        stopSound(reason)
    }

    private fun pauseWakes(paused: Boolean) {
        val instance = app.repo.config.wakeSoundFor ?: return
        wakeSuspended = paused
        app.repo.task {
            app.repo.configure { if (it.wakeSoundFor == instance) it.copy(wakePaused = paused) else it }
        }
    }

    fun removeTile() {
        if (source == SessionSource.TILE) stopSound()
    }

    fun wakeSettingChanged() {
        wakeSuspended = false
        wakeAttempted = false
        if (source == SessionSource.WAKE || !app.repo.config.soundEnabled(Target.HOME)) stopSound()
        else updateGain()
    }
    internal fun openSession(host:SoundService):Player {
        service=host
        muted=false
        status.value=SoundState.READY
        val current=controls ?: SoundControls(ensurePlayer(),this).also { controls=it }
        current.refresh()
        return current
    }
    internal fun promoted() { updateGain() }
    internal fun detach(host:SoundService) {
        if(host!==service) return
        service=null
        quiet()
        clearIdle()
        if (playing==null) disposePlayer()
        if (status.value in setOf(SoundState.PLAYING,SoundState.READY,SoundState.STARTING)) status.value=SoundState.OFF
    }
    fun stopSound(reason:SoundState=SoundState.OFF) {
        quiet()
        status.value=reason
        clearIdle()
        service?.finish()
    }
    fun mute(value:Boolean) {
        if (source != SessionSource.PREVIEW && (value || muted)) pauseWakes(value)
        muted=value
        updateGain()
        controls?.refresh()
        service?.refresh()
    }
    val isMuted get()=muted
    private fun clearIdle() {
        idle?.cancel()
        idle = null
        timeout.clear()
    }
    private fun armIdle() {
        soundingOn = SoundSurface.NONE
        if (service == null) return
        if (source == SessionSource.WAKE && playing == null) { stopSound(); return }
        if (playing==null && !muted) status.value=SoundState.READY
        if (idle?.isActive == true) return
        timeout.waitForPlayback(SystemClock.elapsedRealtime())
        idle=app.scope.launch { delay(SoundTimeout.LIMIT_MS);stopSound(SoundState.EXPIRED) }
    }
    private fun quiet() {
        soundingOn = SoundSurface.NONE
        val p=player
        p?.volume=0f
        if (p!=null && track!=-1) p.trackSelectionParameters=p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,true).clearOverridesOfType(C.TRACK_TYPE_AUDIO).build()
        track=-1
        if(focus) { focus=false;am.abandonAudioFocusRequest(focusRequest) }
    }
    private fun privateRoute():Boolean {
        // Routing device APIs before 33 cannot reliably prove a private route.
        if(Build.VERSION.SDK_INT<33) return false
        val routes=runCatching { am.getAudioDevicesForAttributes(attributes) }.getOrNull() ?:return false
        return routes.isNotEmpty() && routes.all { it.type in setOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,AudioDeviceInfo.TYPE_BLE_HEADSET,AudioDeviceInfo.TYPE_HEARING_AID) }
    }
    fun updateGain() {
        if (service != null && timeout.expired(SystemClock.elapsedRealtime())) stopSound(SoundState.EXPIRED)
        val p=player ?: return
        val r=playing
        val prefs=app.repo.config
        if (service==null || r==null) {
            quiet()
            armIdle()
            if (r != null) tryWake(r, prefs)
            return
        }
        if (source == SessionSource.WAKE && !prefs.canWake(r.live, r.audio, r.priority == Scene.ACTIVE)) {
            stopSound()
            return
        }
        val private=!prefs.headphonesOnly || privateRoute()
        val quietTime=prefs.quiet?.contains(ZonedDateTime.now())==true
        val surface = when {
            source == SessionSource.TILE && (!prefs.lockTile || r.audio != SoundSurface.LOCK) -> SoundSurface.NONE
            r.audio == SoundSurface.LOCK && prefs.wakeEnabled(r.live) && (prefs.wakePaused || wakeSuspended) -> SoundSurface.NONE
            r.priority == Scene.PREVIEW && r.audio == SoundSurface.PREVIEW -> SoundSurface.PREVIEW
            r.priority == Scene.ACTIVE && source != SessionSource.PREVIEW && r.audio != SoundSurface.PREVIEW -> r.audio
            else -> SoundSurface.NONE
        }
        val wanted=audibleGain(prefs,r.plan,r.edit,true,true,surface,private,quietTime)
        if(muted || wanted<=0 || !r.info.sound || audioBroken || !r.eligible || !r.surface.isValid) {
            quiet()
            status.value=when {
                quietTime -> SoundState.QUIET
                !private -> SoundState.PRIVATE_ONLY
                muted || r.edit.mute || prefs.volume==0 -> SoundState.MUTED
                else -> SoundState.READY
            }
            if (source == SessionSource.WAKE && !muted) stopSound(status.value) else armIdle()
            return
        }
        // A manually started Lock session also counts for this wake. Focus loss
        // must not cause an immediate automatic retry on a later player callback.
        if (surface == SoundSurface.LOCK) wakeAttempted = true
        if (!focus) {
            focus=runCatching { am.requestAudioFocus(focusRequest)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED }.getOrDefault(false)
            if(!focus) { stopSound(SoundState.NO_FOCUS);return }
        }
        if (track!=r.edit.audioTrack) {
            track=r.edit.audioTrack
            p.trackSelectionParameters=p.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO).setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,false).build()
            listener.onTracksChanged(p.currentTracks)
        }
        p.volume=wanted
        if (p.isPlaying && p.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO)) {
            soundingOn = surface
            status.value=SoundState.PLAYING
            clearIdle()
        } else armIdle()
    }
}

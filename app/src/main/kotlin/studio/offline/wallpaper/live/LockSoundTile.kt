package studio.offline.wallpaper.live

import android.app.Activity
import android.app.StatusBarManager
import android.content.ComponentName
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.combine
import studio.offline.wallpaper.R
import studio.offline.wallpaper.app
import studio.offline.wallpaper.domain.*
import studio.offline.wallpaper.domain.Target

/** Only a deliberate tap may start playback. Opening the shade only updates the tile's label. */
@RequiresApi(34)
class LockSoundTile : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var listening: Job? = null
    private var tap: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        listening?.cancel()
        listening = scope.launch {
            combine(app.repo.world, app.repo.prefs, app.playback.status) { world, prefs, state ->
                val ready = world.lockSoundItem(prefs) != null
                val armed = !prefs.wakePaused && world.lib.applied.any { prefs.wakeEnabled(it) }
                when {
                    !prefs.lockTile -> Tile.STATE_UNAVAILABLE to R.string.tile_setup
                    app.playback.sessionActive || state == SoundState.STARTING || armed -> Tile.STATE_ACTIVE to R.string.stop_sound
                    !ready -> Tile.STATE_UNAVAILABLE to R.string.tile_unavailable
                    state == SoundState.DENIED -> Tile.STATE_INACTIVE to R.string.tile_setup
                    else -> Tile.STATE_INACTIVE to R.string.resume_sound
                }
            }.collect { (state, text) ->
                qsTile?.let { tile ->
                    tile.state = state
                    tile.subtitle = getString(text)
                    tile.contentDescription = getString(R.string.lock_sound_tile) + ", " + getString(text)
                    tile.updateTile()
                }
            }
        }
    }

    override fun onStopListening() {
        listening?.cancel()
        listening = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        if (tap?.isActive == true) return
        tap = scope.launch {
            withTimeoutOrNull(2500) {
                val world = app.repo.read()
                if (!app.repo.config.lockTile) return@withTimeoutOrNull
                val prefs = app.repo.config
                val armed = !prefs.wakePaused && world.lib.applied.any { prefs.wakeEnabled(it) }
                if (app.playback.sessionActive || app.playback.status.value == SoundState.STARTING || armed) {
                    app.playback.stopByUser()
                    return@withTimeoutOrNull
                }
                val (entry, item) = world.lockSoundItem(app.repo.config) ?: return@withTimeoutOrNull
                if (!app.control.mayUpdate(entry)) return@withTimeoutOrNull
                val info = app.media.inspect(item)
                if (!info.motion || !info.sound) return@withTimeoutOrNull
                if (app.repo.state.lockSoundItem(app.repo.config) != (entry to item)) return@withTimeoutOrNull
                if (app.repo.config.wakeEnabled(entry)) {
                    app.repo.configure { if (it.wakeEnabled(entry)) it.copy(wakePaused = false) else it }
                    app.playback.wakeSettingChanged()
                }
                app.playback.requestSound(this@LockSoundTile, lockOnly = true)
            }
        }
    }

    override fun onTileRemoved() {
        app.repo.task { app.repo.configure { it.copy(lockTile = false) } }
        super.onTileRemoved()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

/** Android shows its own add confirmation. Merely discovering the tile grants no access. */
@RequiresApi(34)
fun requestLockTile(activity: Activity, onResult: (Boolean) -> Unit) {
    val manager = activity.getSystemService(StatusBarManager::class.java)
    try {
        manager.requestAddTileService(
            ComponentName(activity, LockSoundTile::class.java),
            activity.getString(R.string.lock_sound_tile),
            Icon.createWithResource(activity, R.drawable.ic_sound), activity.mainExecutor
        ) { code ->
            val added = code == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
                code == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED
            if (added) activity.app.repo.task {
                activity.app.repo.configure { it.copy(lockTile = it.soundEnabled(Target.LOCK)) }
            }
            onResult(added)
        }
    } catch (_: RuntimeException) {
        onResult(false)
    }
}

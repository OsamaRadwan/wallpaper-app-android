package studio.offline.wallpaper.live

import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Android's transport button toggles based on the last published session state.
 * Report the state of the audio track even while the wallpaper is animating silently.
 * Share this wrapper for the lifetime of its delegate so repeated sound sessions cannot
 * accumulate player listeners. The playback coordinator owns and releases the delegate.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class SoundControls(player: Player, private val playback: Playback) :
    ForwardingSimpleBasePlayer(player) {
    private val commands = Player.Commands.Builder().addAll(
        Player.COMMAND_PLAY_PAUSE, Player.COMMAND_STOP, Player.COMMAND_RELEASE,
        Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_TIMELINE,
        Player.COMMAND_GET_METADATA, Player.COMMAND_GET_AUDIO_ATTRIBUTES, Player.COMMAND_GET_VOLUME
    ).build()

    override fun getState(): State {
        val source = super.getState()
        val ready = playback.sessionActive && !playback.isMuted && playback.outputGain > 0f
        return source.buildUpon()
            .setPlayWhenReady(source.playWhenReady && ready, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setAvailableCommands(commands)
            .build()
    }

    fun refresh() = invalidateState()

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        playback.mute(!playWhenReady)
        return Futures.immediateVoidFuture()
    }

    override fun handleStop(): ListenableFuture<*> {
        playback.stopByUser()
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> = Futures.immediateVoidFuture()
}

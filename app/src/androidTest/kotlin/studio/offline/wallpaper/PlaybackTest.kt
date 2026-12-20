package studio.offline.wallpaper

import android.graphics.Bitmap
import android.graphics.Color
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import studio.offline.wallpaper.domain.*
import studio.offline.wallpaper.domain.Target
import studio.offline.wallpaper.live.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * The emulator has only a software AVC codec. Inject the platform selector in this test process
 * only. The installed app still requires hardware decoding and shows a poster on this device.
 */
@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val instrument get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrument.targetContext.app

    private fun <T> main(code: () -> T): T = rule.runOnUiThread { code() }

    /** The emulator publishes the media-button route after audio starts. Check the
     * actual route before injecting a global key. No session permissions in the app. */
    private fun receivesMediaKeys(): Boolean {
        val dump = instrument.uiAutomation.executeShellCommand("dumpsys media_session")
        return ParcelFileDescriptor.AutoCloseInputStream(dump).bufferedReader().use { reader ->
            reader.readLines().any { it.trimStart().startsWith("Media button session is ${app.packageName}/") }
        }
    }

    private fun pixels(view: SurfaceView): IntArray {
        val bitmap = Bitmap.createBitmap(64, 96, Bitmap.Config.ARGB_8888)
        val latch = CountDownLatch(1)
        var result = -1
        PixelCopy.request(view, bitmap, { code ->
            result = code
            latch.countDown()
        }, Handler(Looper.getMainLooper()))
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        if (result != PixelCopy.SUCCESS) { bitmap.recycle(); return intArrayOf() }
        val colors = IntArray(64 * 96)
        bitmap.getPixels(colors, 0, 64, 0, 0, 64, 96)
        bitmap.recycle()
        return colors
    }

    @Test fun idleSoundSessionExpiresWithoutRestarting() {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("wallpaperLab") == "yes")
        Assume.assumeTrue(Build.HARDWARE in listOf("ranchu", "goldfish", "cutf_cvm"))
        rule.waitUntil(15000) { app.repo.state.loaded }
        val playback = app.playback
        try {
            main { playback.requestSound(rule.activity) }
            rule.waitUntil(7000) { main { playback.sessionActive } }
            assertFalse(main { playback.hasDecoder })
            rule.waitUntil(40000) { main { !playback.sessionActive } }
            main {
                assertEquals(SoundState.EXPIRED, playback.status.value)
                playback.updateGain()
                assertFalse(playback.sessionActive)
                assertFalse(playback.isAudible)
                assertFalse(app.media.decoder.isLocked)
            }
        } finally { main { playback.stopSound() } }
    }

    @Test fun posterToVideoAudioHandoffAndShutdown() {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("wallpaperLab") == "yes")
        Assume.assumeTrue(Build.HARDWARE in listOf("ranchu", "goldfish", "cutf_cvm"))
        rule.waitUntil(15000) { app.repo.state.loaded }
        val prefs = app.repo.config
        val clip = Media("clip", "import:" + newId(), "Local AVC + AAC", Kind.VIDEO)
        val file = app.media.file(clip)
        val owner = Any()
        val preview = Any()
        val original = app.playback
        val output = main {
            SurfaceView(rule.activity).also {
                rule.activity.addContentView(it, ViewGroup.LayoutParams(320, 480))
            }
        }
        val am = app.getSystemService(AudioManager::class.java)
        val volume = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val competing = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setOnAudioFocusChangeListener { }.build()
        val port = AtomicReference<Surface>()
        val failure = AtomicReference<String>()
        val player = main { Playback(app, MediaCodecSelector.DEFAULT).also { app.playback = it } }
        val mixer = Compositor(output.holder.surface, { port.set(it) }, { failure.set("EGL") })
        try {
            instrument.context.assets.open("fixture.mp4").use { input -> file.outputStream().use { input.copyTo(it) } }
            val originalInfo = runBlocking {
                app.repo.configure { Prefs(language = "en", volume = 32) }
                app.media.inspect(clip)
            }
            assertTrue(originalInfo.issue in setOf(Issue.NO_HARDWARE, Issue.NONE))
            assertTrue(originalInfo.sound)
            val meta = originalInfo.copy(issue = Issue.NONE)
            rule.waitUntil(8000) { output.holder.surface.isValid && output.width == 320 }
            mixer.start()
            mixer.size(320, 480)
            mixer.visible(true)
            rule.waitUntil(8000) { port.get() != null || failure.get() != null }
            assertNull(failure.get())
            mixer.post(Bitmap.createBitmap(320, 480, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }, Placement())
            rule.waitUntil(8000) { pixels(output).firstOrNull() == Color.RED }
            val play = Request("applied", clip, Plan(selected = clip.key), Edit(startMs = 250, endMs = 2250),
                meta, port.get(), Scene.ACTIVE, SoundSurface.HOME, true, false,
                { moving, w, h -> mixer.motion(moving, w, h) }, { failure.set(it.name) })
            main { player.offer(owner, play) }
            rule.waitUntil(15000) { failure.get()!=null || pixels(output).distinct().size > 20 }
            assertNull(failure.get())
            val first = pixels(output)
            rule.waitUntil(7000) {
                val frame = pixels(output)
                frame.size == first.size && !frame.contentEquals(first)
            }
            main {
                assertTrue(player.hasDecoder)
                assertFalse(player.isAudible)
                assertTrue(player.remaining(owner) in 1L..2000L)
                assertTrue(app.media.decoder.isLocked)
                assertFalse(player.sessionActive)
            }
            // Preview obtains the same single lease. Preview audio does not enable wallpaper audio.
            val sample = play.copy(key = "preview", priority = Scene.PREVIEW, audio = SoundSurface.PREVIEW)
            main { player.offer(preview, sample); player.requestSound(rule.activity) }
            rule.waitUntil(15000) { main { player.isAudible || player.status.value == SoundState.DENIED } }
            main {
                assertTrue(player.sessionActive)
                assertTrue(player.isAudible)
                assertEquals(.32f, player.outputGain, .001f)
                assertFalse(app.repo.config.soundWanted)
                assertNull(player.remaining(owner))
                assertTrue(player.remaining(preview) in 1L..2000L)
                player.mute(true)
                assertFalse(player.isAudible)
                assertTrue(player.hasDecoder)
                player.mute(false)
            }
            rule.waitUntil(7000) { main { player.isAudible } }
            fun toggleSound() {
                val key = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
                am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
            }
            rule.waitUntil(7000) { receivesMediaKeys() }
            toggleSound()
            rule.waitUntil(7000) { main { player.isMuted && !player.isAudible } }
            assertTrue(main { player.hasDecoder })
            toggleSound()
            rule.waitUntil(7000) { main { !player.isMuted && player.isAudible } }
            runBlocking { app.repo.configure { it.copy(soundWanted = true, volume = 17) } }
            main { player.withdraw(preview, true) }
            rule.waitUntil(10000) { main { player.isAudible && player.remaining(owner)!=null } }
            // Change only the active surface. A previous Home opt-in never authorizes Lock.
            val lock = play.copy(plan=play.plan.copy(target=Target.LOCK), audio=SoundSurface.LOCK)
            main {
                assertEquals(.17f, player.outputGain, .001f)
                player.offer(owner, lock)
                assertEquals(0f, player.outputGain, .001f)
                assertTrue(player.hasDecoder)
            }
            runBlocking { app.repo.configure { it.withSound(Target.HOME,false).withSound(Target.LOCK,true) } }
            main { player.updateGain() }
            rule.waitUntil(8000) { main { player.isAudible && player.soundingOn == SoundSurface.LOCK } }
            main {
                assertEquals(.17f, player.outputGain, .001f)
                player.offer(owner, lock.copy(audio=SoundSurface.NONE))
                assertFalse(player.isAudible)
                assertTrue(player.hasDecoder)
                player.offer(owner, lock.copy(priority=Scene.SYSTEM))
                assertFalse(player.isAudible)
                player.offer(owner, play)
                assertFalse(player.isAudible)
                player.offer(owner, lock)
            }
            rule.waitUntil(8000) { main { player.isAudible } }
            main {
                assertEquals(volume, am.getStreamVolume(AudioManager.STREAM_MUSIC))
                assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, am.requestAudioFocus(competing))
            }
            rule.waitUntil(8000) { main { player.status.value == SoundState.NO_FOCUS } }
            main {
                assertFalse(player.sessionActive)
                assertFalse(player.isAudible)
                assertTrue(player.hasDecoder)
                am.abandonAudioFocusRequest(competing)
                player.offer(owner, play.copy(paused = true))
                assertFalse(player.hasDecoder)
                assertFalse(app.media.decoder.isLocked)
            }
            rule.waitUntil(8000) { pixels(output).firstOrNull() == Color.RED }
            main { player.offer(owner, play) }
            rule.waitUntil(10000) { pixels(output).distinct().size > 20 }

            // Reproduce a final buffer arriving between visibility loss and codec
            // teardown. The next producer must continue delivering new frames.
            repeat(3) {
                main { mixer.visible(false) }
                Thread.sleep(180)
                main { player.withdraw(owner) }
                val hidden = mixer.presentedFrames
                main { mixer.visible(true); player.offer(owner, play) }
                rule.waitUntil(9000) { mixer.presentedFrames >= hidden + 3 }
                assertFalse(main { player.isAudible })
            }
            // A held Lock clip restarts once per wake, even with resume enabled.
            // This is a test surface in an unlocked Activity, never a real keyguard.
            val entry = Applied(plan = lock.plan, renderer = Renderer.LIVE, deck = Deck())
            runBlocking { app.repo.configure { it.withWakeSound(entry, true) } }
            main {
                player.offer(preview, sample)
                player.requestSound(rule.activity, preview = true)
            }
            rule.waitUntil(9000) { main { player.isAudible } }
            main {
                player.withdraw(preview, true)
                player.endWake()
                assertFalse("A preview cannot block a quick wake", player.sessionActive)
                assertFalse(player.isAudible)
                assertTrue(app.repo.config.wakeEnabled(entry))
            }
            val once = lock.copy(key = "held", edit = Edit(hold = true, endMs = 1200),
                plan = lock.plan.copy(resumePosition = true), live = entry)
            repeat(2) {
                val prior = mixer.presentedFrames
                main { player.offer(owner, once) }
                rule.waitUntil(9000) { mixer.presentedFrames >= prior + 2 }
                rule.waitUntil(9000) { main { !player.hasDecoder } }
                main { player.withdraw(owner) }
            }
            main {
                assertFalse(player.isAudible)
                assertFalse(player.sessionActive)
                player.withdraw(owner, true)
                assertFalse(app.media.decoder.isLocked)
                assertEquals(volume, am.getStreamVolume(AudioManager.STREAM_MUSIC))
            }
            assertNull(failure.get())
        } finally {
            main {
                am.abandonAudioFocusRequest(competing)
                player.withdraw(preview, true)
                player.withdraw(owner, true)
                player.stopSound()
                mixer.close()
                (output.parent as? ViewGroup)?.removeView(output)
                app.playback = original
            }
            file.delete()
            runBlocking { app.repo.configure { prefs } }
        }
    }
}

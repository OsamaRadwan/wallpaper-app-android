package studio.offline.wallpaper.domain

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class WakeSoundTest {
    private val lock = Applied(plan = Plan(target = Target.LOCK), renderer = Renderer.LIVE, deck = Deck())
    private val on = Prefs().withWakeSound(lock, true)

    @Test fun oldLockOrTileConsentDoesNotGrantPlaybackOnWake() {
        val old = wire.decodeFromString<Prefs>(
            """{"soundWanted":true,"soundScreens":"LOCK","lockTile":true}""")
        assertTrue(old.soundEnabled(Target.LOCK))
        assertFalse(old.wakeEnabled(lock))
        assertFalse(Prefs().wakeEnabled(lock))
        assertEquals(on, wire.decodeFromString<Prefs>(wire.encodeToString(on)))
        assertTrue(on.soundEnabled(Target.LOCK))
        assertFalse(on.soundEnabled(Target.HOME))
        assertFalse(on.lockTile)
    }

    @Test fun consentFollowsTheSameEngineButNeverAReplacementOrDraft() {
        assertTrue(on.wakeEnabled(lock))
        assertTrue(on.wakeEnabled(lock.copy(id = newId(), revision = 3)))
        assertFalse(on.wakeEnabled(lock.copy(instanceId = newId())))
        assertFalse(on.wakeEnabled(null))
        assertFalse(on.wakeEnabled(lock.copy(needsReview = true)))
        assertFalse(on.wakeEnabled(lock.copy(renderer = Renderer.NATIVE)))
        assertFalse(on.wakeEnabled(lock.copy(plan = Plan(target = Target.HOME))))
        for (s in Status.entries.filter { it != Status.APPLIED }) {
            val invalid = lock.copy(status = s)
            assertFalse(on.wakeEnabled(invalid))
            assertEquals(Prefs(), Prefs().withWakeSound(invalid, true))
        }
    }

    @Test fun onlyAnActiveVisibleLockVideoCanWakeWithSound() {
        for (target in listOf(Target.LOCK, Target.BOTH)) {
            val live = lock.copy(plan = Plan(target = target))
            for (surface in SoundSurface.entries) {
                assertEquals(surface == SoundSurface.LOCK, on.canWake(live, surface, true))
                assertFalse(on.canWake(live, surface, false))
            }
            val paused = live.copy(deck = live.deck.copy(videoPaused = true))
            assertFalse(on.canWake(paused, SoundSurface.LOCK, true))
            assertFalse(on.copy(reduceMotion = true).canWake(live, SoundSurface.LOCK, true))
        }
    }

    @Test fun stoppingSurvivesProcessDeathAndOptingOutDoesNotDisableHome() {
        val paused = on.copy(wakePaused = true).withSound(Target.HOME, true)
        val restored = wire.decodeFromString<Prefs>(wire.encodeToString(paused))
        assertFalse(restored.canWake(lock, SoundSurface.LOCK, true))
        assertTrue(restored.withWakeSound(lock, true).canWake(lock, SoundSurface.LOCK, true))
        val manual = restored.withWakeSound(lock, false)
        assertFalse(manual.wakeEnabled(lock))
        assertTrue(manual.soundEnabled(Target.BOTH))
        val home = restored.withSound(Target.LOCK, false)
        assertTrue(home.soundEnabled(Target.HOME))
        assertFalse(home.wakePaused)
        assertFalse(home.withSound(Target.LOCK, true).wakeEnabled(lock))
    }

    @Test fun backupDoesNotCarryAutomaticPlaybackPermissions() {
        val before = on.copy(volume = 7, headphonesOnly = true, lockTile = true, wakePaused = true)
        assertEquals(Prefs(volume = 7, headphonesOnly = true), before.withoutSound())
    }
}

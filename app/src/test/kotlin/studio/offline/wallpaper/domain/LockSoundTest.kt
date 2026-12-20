package studio.offline.wallpaper.domain

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class LockSoundTest {
    private val lock = Applied(plan=Plan(target=Target.LOCK), renderer=Renderer.LIVE, deck=Deck())
    private val lockOnly = Prefs().withSound(Target.LOCK, true)

    @Test fun legacyHomeOptInNeverEnablesLockAudio() {
        val old = wire.decodeFromString<Prefs>("""{"soundWanted":true,"volume":12}""")
        assertTrue(old.soundEnabled(Target.HOME))
        assertFalse(old.soundEnabled(Target.LOCK))
        assertFalse(Prefs().soundEnabled(Target.LOCK))
        assertEquals(lockOnly, wire.decodeFromString<Prefs>(wire.encodeToString(lockOnly)))
    }

    @Test fun optInsAreIndependentInBothDirections() {
        assertTrue(lockOnly.soundEnabled(Target.LOCK))
        assertFalse(lockOnly.soundEnabled(Target.HOME))
        val both = lockOnly.withSound(Target.HOME, true)
        assertTrue(both.soundEnabled(Target.BOTH))
        assertEquals(lockOnly, both.withSound(Target.HOME, false))
        val homeOnly = both.withSound(Target.LOCK, false)
        assertTrue(homeOnly.soundEnabled(Target.HOME))
        assertFalse(homeOnly.soundEnabled(Target.LOCK))
        assertFalse(homeOnly.withSound(Target.HOME, false).soundWanted)
        assertEquals(Prefs(), lockOnly.withSound(Target.LOCK, false))
    }

    @Test fun onlyConfirmedLockOrSharedAssignmentsOfferLockSound() {
        assertEquals(Target.LOCK, lock.soundDestinations(true))
        assertNull(lock.soundDestinations(false))
        for (state in Status.entries.filter { it != Status.APPLIED })
            assertNull(lock.copy(status=state).soundDestinations(true))
        assertNull(lock.copy(renderer=Renderer.NATIVE).soundDestinations(true))
        val both = lock.copy(plan=Plan(target=Target.BOTH))
        assertNull(both.soundDestinations(false))
        assertEquals(Target.BOTH, both.soundDestinations(true))
        assertEquals(Target.HOME, lock.copy(plan=Plan()).soundDestinations(false))
    }

    @Test fun flagsAndKeyguardMustAgreeBeforeProducingLockAudio() {
        for (target in listOf(Target.BOTH, Target.LOCK)) {
            for (flags in listOf(2,3)) for (pin in listOf(false, true)) {
                assertEquals(SoundSurface.LOCK,wallpaperSurface(target,flags,true,true,pin))
            }
            for (flags in listOf(0,1,4,7,-1))
                assertEquals(SoundSurface.NONE,wallpaperSurface(target,flags,true,true,true))
            assertEquals(SoundSurface.NONE,wallpaperSurface(target,2,false,true,true))
            assertEquals(SoundSurface.NONE,wallpaperSurface(target,2,true,false,false))
            assertEquals(SoundSurface.NONE,wallpaperSurface(target,3,true,false,true))
        }
        assertEquals(SoundSurface.NONE,wallpaperSurface(Target.HOME,3,true,true,true))
        assertEquals(SoundSurface.NONE,wallpaperSurface(null,2,true,true,true))
        assertEquals(SoundSurface.HOME,wallpaperSurface(Target.BOTH,3,true,false,false))
        assertEquals(SoundSurface.HOME,wallpaperSurface(Target.HOME,0,false,false,false))
    }

    @Test fun allExistingVolumeAndPrivacyLimitsApplyToLock() {
        fun gain(p: Prefs=lockOnly, plan: Plan=lock.plan, edit: Edit=Edit(), active: Boolean=true,
                 focus: Boolean=true, surface: SoundSurface=SoundSurface.LOCK, private: Boolean=false, quiet: Boolean=false) =
            audibleGain(p,plan,edit,active,focus,surface,private,quiet)
        assertEquals(.25f, gain())
        assertEquals(.12f, gain(plan=lock.plan.copy(volume=12)))
        assertEquals(.04f, gain(edit=Edit(gain=4)))
        assertEquals(0f, gain(edit=Edit(gain=70,mute=true)))
        assertEquals(0f, gain(p=Prefs(soundWanted=true)))
        assertEquals(0f, gain(p=lockOnly.copy(soundWanted=false)))
        assertEquals(0f, gain(plan=Plan()))
        assertEquals(0f, gain(active=false))
        assertEquals(0f, gain(focus=false))
        assertEquals(0f, gain(quiet=true))
        assertEquals(0f, gain(surface=SoundSurface.NONE))
        assertEquals(0f, gain(p=lockOnly.copy(headphonesOnly=true)))
        assertEquals(.25f, gain(p=lockOnly.copy(headphonesOnly=true), private=true))
        assertEquals(0f, gain(plan=Plan(target=Target.BOTH),surface=SoundSurface.HOME))
        assertEquals(.25f, gain(plan=Plan(target=Target.BOTH)))
    }

    @Test fun shortcutNeedsConsentAndAnEligibleCurrentLockClip() {
        val item = Media("test", "import:test", "Clip", Kind.VIDEO)
        val plan = Plan(selected=item.key, target=Target.LOCK)
        val live = lock.copy(plan=plan, deck=Deck(history=listOf(item.key),cursor=0))
        val enabled = lockOnly.copy(lockTile=true)
        fun candidate(prefs: Prefs = enabled, active: Applied = live, ready: Boolean = true) =
            World(Library(applied=listOf(active)),mapOf("local-art" to listOf(item)),ready).lockSoundItem(prefs)
        assertEquals(live to item, candidate())
        assertNull(candidate(lockOnly))
        assertFalse(enabled.withSound(Target.LOCK,false).lockTile)
        assertNull(candidate(enabled.copy(soundWanted=false)))
        assertNull(candidate(enabled.copy(reduceMotion=true)))
        assertNull(candidate(enabled.copy(volume=0)))
        assertNull(candidate(ready=false))
        assertNull(candidate(active=live.copy(status=Status.REPLACED)))
        assertNull(candidate(active=live.copy(renderer=Renderer.NATIVE)))
        assertNull(candidate(active=live.copy(plan=plan.copy(target=Target.HOME))))
        assertNull(candidate(active=live.copy(plan=plan.copy(asPoster=true))))
        assertNull(candidate(active=live.copy(plan=plan.copy(defaults=Edit(mute=true)))))
        assertNull(candidate(active=live.copy(deck=live.deck.copy(videoPaused=true))))
        assertNull(candidate(active=live.copy(deck=Deck())))
    }

    @Test fun elapsedSleepCountsAndIncidentalEventsCannotExtendTheWindow() {
        val window = SoundTimeout()
        assertFalse(window.expired(50_000))
        window.waitForPlayback(50_000)
        window.waitForPlayback(79_900)
        assertFalse(window.expired(79_999))
        assertTrue(window.expired(80_000))
        assertTrue(window.expired(900_000))
        window.clear()
        assertFalse(window.expired(900_001))
        window.waitForPlayback(900_002)
        assertFalse(window.expired(900_003))
        assertTrue(window.expired(2))
    }
}

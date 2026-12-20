package studio.offline.wallpaper.domain

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class LockSetupTest {
    private val now = Now(2_000_000, 100_000, 7)
    private val plan = Plan(target = Target.LOCK, selected = "movie", mode = Mode.ORDERED,
        intervalSec = 30, visibleOnly = true, edits = mapOf("movie" to Edit(startMs = 500)))
    private val staged = Applied(plan = plan, renderer = Renderer.LIVE,
        deck = Deck.start("movie", listOf("movie", "second"), plan, now, Renderer.LIVE),
        status = Status.WAITING, homeId = 33, lockId = 34)
    private val request = LockSetup(staged, now.elapsed, now.boot)

    @Test fun confirmedLockNeverReplacesSeparateHomeOrItsPosition() {
        val home = Applied(plan = Plan(), renderer = Renderer.NATIVE,
            deck = Deck(history = listOf("art:RIDGES"), cursor = 0, paused = true),
            homeId = 33, lockId = 34)
        val lock = home.copy(id = "old-lock", plan = Plan(target = Target.LOCK))
        val original = Library(applied = listOf(home, lock), pendingLock = request)
        val later = now.copy(elapsed = now.elapsed + 35000, wall = now.wall + 35000)
        val entry = requireNotNull(request.confirmed(Target.LOCK, 33, 35, later))
        val lib = World(lib = original).commitAssignment(entry).lib
        assertEquals(listOf(home, entry), lib.applied)
        assertEquals(plan, lib.draft)
        assertEquals(30000L, entry.deck.savedRemaining)
        assertEquals(30_000L, entry.deck.remaining(later, 30_000))
        assertEquals(500L, entry.plan.edit("movie").startMs)
        assertNull(lib.pendingLock)
        assertEquals(entry, lib.liveCandidate(Target.LOCK))
        assertTrue(entry.matchesLiveScreen(Target.LOCK, 33, 35))
        assertEquals(listOf(lock.plan), lib.undo)
    }

    @Test fun cancelWrongScreenAndChangedHomeCannotCommitTheVideo() {
        for (target in listOf(null, Target.BOTH, Target.HOME))
            assertNull(request.confirmed(target, 33, 35, now))
        for ((home, lock) in listOf(33 to 34, 38 to 39, 33 to 33, 33 to -1, 33 to 0, -1 to 35))
            assertNull(request.confirmed(Target.LOCK, home, lock, now))
        assertNull(request.copy(draft = staged.copy(plan = plan.copy(target = Target.HOME)))
            .confirmed(Target.LOCK, 33, 35, now))
    }

    @Test fun processRecreationKeepsOnlyTheUnconfirmedDraft() {
        val lib = Library(pendingLock = request)
        val after = wire.decodeFromString<Library>(wire.encodeToString(lib))
        assertEquals(request, after.pendingLock)
        assertTrue(after.applied.isEmpty())
        assertNull(after.liveCandidate(Target.LOCK))
        assertNull(wire.decodeFromString<Library>("{}").pendingLock)
        assertNotNull(after.pendingLock!!.confirmed(Target.LOCK, 33, 41, now))
    }

    @Test fun oldAndRebootedRequestsCannotTakeOverALaterLockScreen() {
        assertNull(request.confirmed(Target.LOCK, 33, 35, now.copy(boot = 8)))
        assertNull(request.confirmed(Target.LOCK, 33, 35, now.copy(elapsed = now.elapsed - 1)))
        assertNull(request.confirmed(Target.LOCK, 33, 35, now.copy(elapsed = now.elapsed + 1_800_001)))
    }

    @Test fun previouslySharedStillRemainsTheHomeImage() {
        val shared = Applied(plan = Plan(target = Target.BOTH), renderer = Renderer.NATIVE,
            deck = Deck(), homeId = 33, lockId = -1)
        val lock = request.copy(draft = staged.copy(lockId = -1))
        val entry = requireNotNull(lock.confirmed(Target.LOCK, 33, 42, now))
        val result = World(lib = Library(applied = listOf(shared))).commitAssignment(entry)
        val remaining = result.lib.applied.single { it.plan.target == Target.HOME }
        assertEquals(33, remaining.homeId)
        assertTrue(remaining.sameWallpaperIds(33, 42))
        assertEquals(shared.id, remaining.id)
    }
}

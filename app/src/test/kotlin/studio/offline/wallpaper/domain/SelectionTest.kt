package studio.offline.wallpaper.domain

import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import org.junit.Assert.*
import org.junit.Test
import java.time.ZonedDateTime
import kotlin.random.Random

class SelectionTest {
    private val t = Now(10000, 1200, 1)
    private val p = Plan(mode = Mode.SHUFFLE, intervalSec = 30)
    private val keys = (0..210).map(Int::toString)
    private val live = Renderer.LIVE
    private val r = Random(41)
    private fun start() = Deck.start("0", keys, p, t, live, r)
    private fun Deck.go(a: Action, items: List<String> = keys) = move(a, items, p, t, live, random = r)
    @Test fun rotationFollowsTheActivePreviewAndKeepsUnappliedDrafts() {
        val first = p.copy(selected = "0")
        val original = Applied(plan = first, renderer = live, deck = start())
        val lib = Library(draft = first, applied = listOf(original))
        val step = original.copy(deck = original.deck.go(Action.NEXT))
        assertEquals(step.deck.current, lib.replace(step).draft.selected)
        val another = step.copy(deck = step.deck.go(Action.NEXT))
        assertEquals(another.deck.current, lib.replace(step).replace(another).draft.selected)
        val edited = first.copy(intervalSec = 1800)
        assertEquals(edited, lib.copy(draft = edited).replace(step).draft)
        val selected = first.copy(selected = "another item")
        assertEquals(selected, lib.copy(draft = selected).replace(step).draft)
    }
    @Test fun shuffleLargerThanHistoryAndReintroduction() {
        var d = start()
        val used = mutableSetOf("0")
        repeat(210) { i ->
            d = d.go(Action.NEXT, if (i in 10..125) keys.drop(1) else keys)
            assertTrue(used.add(d.current!!))
            if (i == 93) d = wire.decodeFromString(wire.encodeToString(d))
        }
        assertEquals(211, used.size)
        assertEquals(100, d.history.size)
        assertNotEquals(d.current, d.go(Action.NEXT).current)
        assertEquals(1L, d.go(Action.NEXT).cycle)
    }
    @Test fun previousAndForwardKeepBagAndPause() {
        val d = start().go(Action.NEXT).go(Action.PAUSE).go(Action.PIN)
        val before = d.go(Action.PREVIOUS)
        assertNull(before.pinUntil)
        assertTrue(before.browsing && before.paused)
        assertEquals(d.bag, before.bag)
        assertEquals(d.current, before.go(Action.NEXT).current)
        assertEquals(d.history, before.go(Action.NEXT).history)
        assertFalse(before.go(Action.RESUME).browsing)
        assertTrue(before.go(Action.NEXT).paused)
    }
    @Test fun noCatchUpAndIndependentVisibleTime() {
        val late = Now(6000000, 6000000, 1)
        val d = start()
        val next = d.move(Action.AUTO, keys, p, late, live)
        assertEquals(2, next.history.size)
        assertEquals(next, next.move(Action.AUTO, keys, p, late, live))
        assertEquals(30000L, d.hide(t, 30000).show(late, 30000).remaining(late, 30000))
        assertEquals(0L, d.remaining(late.copy(boot=3, elapsed=1), 30000))
        assertEquals(30000L, d.remaining(t.copy(wall=-50000, boot=2), 30000))
    }
    @Test fun fixedAndSingle() {
        val fixed = p.copy(mode = Mode.FIXED)
        val d = start()
        assertEquals(d, d.move(Action.AUTO, keys, fixed, Now(90000,90000,1), live))
        assertEquals(d.current, d.go(Action.NEXT, listOf("0")).current)
        assertEquals("1", d.move(Action.NEXT, keys, fixed, t, live).current)
        assertFalse(d.go(Action.PAUSE).videoPaused)
        assertFalse(d.go(Action.TOGGLE_VIDEO).paused)
    }
    @Test fun midnightAndPriority() {
        val mon = ZonedDateTime.parse("2026-12-14T22:00:00Z")
        val night = Period(1320,120,setOf(1))
        assertTrue(night.contains(mon.plusHours(3)))
        assertFalse(night.contains(mon.plusHours(4)))
        assertFalse(night.contains(mon.plusDays(1)))
        val older = Profile("a","A",p,night,2,100)
        val newer = older.copy(id="b",created=110)
        assertEquals(older,winner(listOf(newer,older),mon))
        assertEquals("b",winner(listOf(older,newer.copy(priority=3)),mon)?.id)
        assertEquals(14400000L,nextBoundary(listOf(night),mon))
    }
    @Test fun membership() {
        val one = starterItems[0]
        val other = starterItems[1].copy(name=one.name)
        val s = Source("a",Origin.TREE,"","Folder")
        val a = Album("set","Test",listOf("a","b"))
        val w = World(Library(listOf(a), listOf(s,s.copy(id="b"))),mapOf("a" to listOf(one,other),"b" to listOf(one)))
        assertEquals(2, w.resolve("set").size)
        assertEquals(listOf(other),w.copy(lib=w.lib.replace(a.copy(excluded=setOf(one.key)))).resolve("set"))
        assertEquals(listOf(one),w.copy(lib=w.lib.replace(a.copy(only=setOf(one.key)))).resolve("set"))
        assertEquals(listOf(one),w.copy(lib=w.lib.replace(a.copy(sourceIds=listOf("b")))).resolve("set"))
    }
    @Test fun routing() {
        val art=starterItems.first()
        val video=art.copy(kind=Kind.VIDEO)
        assertEquals(Renderer.LIVE,p.copy(intervalSec=3600).route(art))
        assertEquals(Renderer.NATIVE,p.copy(intervalSec=900,policy=Policy.IMAGES).route(art))
        assertEquals(Renderer.LIVE,p.copy(intervalSec=899,policy=Policy.IMAGES).route(art))
        assertEquals(Renderer.LIVE,Plan().route(video))
        assertEquals(Renderer.NATIVE,Plan(asPoster=true).route(video))
        assertTrue(validate(Edit(startMs=200,endMs=450),500))
        assertFalse(validate(Edit(startMs=200,endMs=120),500))
    }
    @Test fun safetyGates() {
        val e = Gate(true,true,true,true)
        assertFalse(e.copy(displayOn=false).draw)
        assertFalse(e.copy(visible=false).motion(Prefs()))
        assertFalse(e.copy(interactive=false).motion(Prefs()))
        assertFalse(e.copy(severe=true).motion(Prefs()))
        assertTrue(lowBattery(false,20,20))
        assertTrue(lowBattery(true,25,20))
        assertFalse(lowBattery(true,26,20))
        assertFalse(videoBudget(3840,2160,30f,Energy.BALANCED))
        assertTrue(videoBudget(1080,1920,30f,Energy.BALANCED))
        val prefs=Prefs(soundWanted=true)
        assertEquals(.25f, audibleGain(prefs,p,Edit(),true,true,SoundSurface.HOME,true,false))
        assertEquals(0f, audibleGain(prefs,p,Edit(),true,true,SoundSurface.NONE,true,false))
        assertEquals(0f, audibleGain(prefs,p,Edit(gain=95),true,true,SoundSurface.HOME,true,true))
        assertEquals(0f, audibleGain(prefs.copy(headphonesOnly=true),p,Edit(),true,true,SoundSurface.HOME,false,false))
    }
    @Test fun sharedLiveLockScreenUsesHomeWhenThereIsNoSeparateId() {
        assertEquals(Target.BOTH,liveDestination(true,false,7,-1))
        assertEquals(Target.BOTH,liveDestination(true,false,7,7))
        assertEquals(Target.BOTH,liveDestination(true,true,7,8))
        assertEquals(Target.HOME,liveDestination(true,false,7,8))
        assertEquals(Target.LOCK,liveDestination(false,true,7,8))
        assertNull(liveDestination(false,false,7,-1))
    }
    @Test fun restoreUsesTheLastCommittedLockImageAndPreservesItsCrop() {
        val media=starterItems[1]
        val crop=Edit(portrait=Placement(zoom=1.4f))
        val plan=Plan(target=Target.LOCK,mode=Mode.ORDERED,policy=Policy.IMAGES,edits=mapOf(media.key to crop))
        val lock=Applied(plan=plan,renderer=Renderer.NATIVE,deck=Deck.start(media.key,listOf(media.key),plan,t,Renderer.NATIVE))
        val world=World(lib=Library(applied=listOf(lock)))
        val recovery=world.previousLockStill()!!
        assertEquals(media.key,recovery.selected)
        assertEquals(crop,recovery.edit(media.key))
        assertEquals(Mode.FIXED,recovery.mode)
        assertEquals(Target.LOCK,recovery.target)
        assertNull(world.copy(lib=world.lib.replace(lock.copy(status=Status.REPLACED))).previousLockStill())
    }
    @Test fun linkedNoticeSurvivesRecreationAndClearsOnRestore() {
        val lock=Applied(plan=Plan(target=Target.LOCK),renderer=Renderer.NATIVE,
            deck=Deck.start("art:RIDGES",emptyList(),Plan(),t,Renderer.NATIVE))
        val home=Applied(plan=p.copy(target=Target.BOTH),renderer=live,deck=start())
        val before=World(lib=Library(applied=listOf(lock)))
        val saved=wire.encodeToString(before.commitAssignment(home,true).lib)
        val resumed=before.copy(lib=wire.decodeFromString<Library>(saved))
        assertEquals(LinkNotice(home.id,lock.plan),resumed.lib.linkNotice)
        val restored=resumed.commitAssignment(lock)
        assertNull(restored.lib.linkNotice)
        assertEquals(Target.HOME,restored.lib.draft.target)
        assertEquals(home.deck.current,restored.lib.draft.selected)
        assertEquals(Target.HOME,restored.lib.applied.first { it.id==home.id }.plan.target)
        assertEquals(Target.LOCK,restored.lib.applied.first { it.id==lock.id }.plan.target)
    }
    @Test fun splittingBothPreservesOtherDestination() {
        val a = Applied(plan=p.copy(target=Target.BOTH),renderer=live,deck=start())
        val b = Applied(plan=p,renderer=Renderer.NATIVE,deck=start())
        val lib=Library().committed(a).committed(b)
        assertEquals(Target.LOCK,lib.applied.first().plan.target)
        assertEquals(b,lib.applied.last())
    }
}

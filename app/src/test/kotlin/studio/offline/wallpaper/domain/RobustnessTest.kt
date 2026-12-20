package studio.offline.wallpaper.domain

import kotlin.random.Random
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import org.junit.Assert.*
import org.junit.Test
import studio.offline.wallpaper.data.Backup
import studio.offline.wallpaper.data.Transfer
import studio.offline.wallpaper.data.relink
import java.time.ZonedDateTime

class RobustnessTest {
    private val now=Now(1700000000000L,123400L,16)
    private val p=Plan(mode=Mode.SHUFFLE)
    private val keys=listOf("one","two","three")
    private fun deck()=Deck.start(keys.first(),keys,p,now,Renderer.LIVE)
    private fun backup()=Transfer(1,Library().albums,Library().sources,emptyMap(),emptySet(),emptyMap(),emptyList(),p,Prefs())
    @Test fun onlyOwnedNativeAssignmentsKeepPeriodicWork() {
        val images = p.copy(policy = Policy.IMAGES, intervalSec = 7200)
        val a = Applied(plan = images, renderer = Renderer.NATIVE, deck = deck())
        fun period(entry: Applied) = Library(applied = listOf(entry)).nativePeriod(a.id)
        assertEquals(7200L, period(a))
        assertNull(Library(applied = listOf(a)).nativePeriod("abandoned"))
        assertNull(period(a.copy(renderer = Renderer.LIVE)))
        assertNull(period(a.copy(status = Status.REPLACED)))
        assertNull(period(a.copy(status = Status.UNVERIFIED)))
        assertNull(period(a.copy(needsReview = true)))
        assertNull(period(a.copy(plan = images.copy(mode = Mode.FIXED))))
        assertNull(period(a.copy(deck = a.deck.copy(paused = true))))
        assertNull(period(a.copy(deck = a.deck.copy(pinUntil = 0))))
        assertNull(period(a.copy(deck = a.deck.copy(history = keys, cursor = 0))))
        assertEquals(900L, period(a.copy(deck = a.deck.copy(pinUntil = now.wall + 5000))))
        assertEquals(900L, period(a.copy(plan = images.copy(intervalSec = 60))))
    }

    @Test fun scheduledProfilesOnlyWakeTheirOwnActiveDestination() {
        val still = Plan()
        val entry = Applied(plan = still, renderer = Renderer.NATIVE, deck = deck())
        val profile = Profile(name = "Night", plan = still, window = Period())
        val lib = Library(applied = listOf(entry), profiles = listOf(profile))
        assertEquals(900L, lib.nativePeriod(entry.id))
        assertNull(lib.copy(profiles = listOf(profile.copy(scheduleEnabled = false))).nativePeriod(entry.id))
        assertNull(lib.replace(entry.copy(plan = still.copy(target = Target.LOCK))).nativePeriod(entry.id))
        assertNull(lib.replace(entry.copy(deck = entry.deck.copy(paused = true))).nativePeriod(entry.id))
        assertNull(lib.replace(entry.copy(deck = entry.deck.copy(pinUntil = 0L))).nativePeriod(entry.id))
    }

    @Test fun verifiedLiveUpdatePreservesAndroidIdentityAndOtherScreen() {
        val current = Applied(plan = p, renderer = Renderer.LIVE, deck = deck(),
            homeId = 28, lockId = -1, instanceId = "android", revision = 8)
        val lock = Applied(plan = Plan(target = Target.LOCK), renderer = Renderer.NATIVE,
            deck = deck(), homeId = 28, lockId = 29)
        val world = World(lib = Library(applied = listOf(current, lock)))
        assertEquals(current, world.lib.liveCandidate(Target.HOME))
        assertNull(world.lib.liveCandidate(Target.BOTH))
        assertTrue(current.matchesLiveScreen(Target.HOME, 28, 29))
        val plan = p.copy(selected = "two", visibleOnly = true, intervalSec = 90)
        val next = current.withLiveContent(plan, keys, now)
        val updated = world.commitAssignment(next)
        assertEquals("android", next.instanceId)
        assertEquals(28, next.homeId)
        assertEquals(9L, next.revision)
        assertEquals(90000L, next.deck.savedRemaining)
        assertEquals("two", next.deck.current)
        assertEquals(lock, updated.lib.applied.first { it.plan.target == Target.LOCK })
        assertEquals(plan, updated.lib.draft)
        assertEquals(listOf(p), updated.lib.undo)
    }

    @Test fun staleOrAmbiguousAssignmentsCannotUseLiveUpdates() {
        val active = Applied(plan = p, renderer = Renderer.LIVE, deck = deck(), homeId = 28, lockId = 29)
        fun candidate(a: Applied) = Library(applied = listOf(a)).liveCandidate(Target.HOME)
        assertNull(candidate(active.copy(status = Status.REPLACED)))
        assertNull(candidate(active.copy(status = Status.UNVERIFIED)))
        assertNull(candidate(active.copy(renderer = Renderer.NATIVE)))
        assertFalse(active.matchesLiveScreen(null, 28, 29))
        assertFalse(active.matchesLiveScreen(Target.BOTH, 28, -1))
        assertFalse(active.matchesLiveScreen(Target.HOME, 32, 29))
        assertFalse(active.matchesLiveScreen(Target.HOME, 28, -1))
        val shared = active.copy(plan = p.copy(target = Target.BOTH), lockId = -1)
        assertTrue(shared.matchesLiveScreen(Target.BOTH, 28, -1))
        assertFalse(shared.matchesLiveScreen(Target.HOME, 28, 29))
        assertFalse(shared.copy(lockId = 29).matchesLiveScreen(Target.BOTH, 28, 29))
        val lock = active.copy(id = newId(), plan = p.copy(target = Target.LOCK))
        assertTrue(lock.matchesLiveScreen(Target.LOCK, 28, 29))
        assertTrue(lock.matchesLiveScreen(Target.LOCK, 0, 29))
        assertFalse(lock.matchesLiveScreen(Target.LOCK, -1, 29))
        assertFalse(lock.matchesLiveScreen(Target.LOCK, 28, 31))
        assertNull(Library(applied = listOf(active, lock)).liveCandidate(Target.HOME))
    }

    @Test fun unchangedWallpaperIdsSurviveAnAndroidRebind() {
        val home = Applied(plan = p, renderer = Renderer.LIVE, deck = deck(), homeId = 28)
        assertTrue(home.sameWallpaperIds(28, 29))
        assertFalse(home.sameWallpaperIds(30, 29))
        assertFalse(home.sameWallpaperIds(-1, -1))
        val both = home.copy(plan = p.copy(target = Target.BOTH))
        assertTrue(both.sameWallpaperIds(28, -1))
        assertFalse(both.sameWallpaperIds(28, 29))
        val lock = home.copy(plan = p.copy(target = Target.LOCK), lockId = 29)
        assertTrue(lock.sameWallpaperIds(35, 29))
        assertFalse(lock.sameWallpaperIds(28, -1))
    }

    @Test fun restoreStaleLiveStatusOnlyForTheSameServiceScreenAndId() {
        val lost = Applied(plan = p, renderer = Renderer.LIVE, deck = deck().copy(videoPaused = true),
            status = Status.REPLACED, homeId = 28, lockId = -1)
        val separate = Applied(plan = Plan(target = Target.LOCK), renderer = Renderer.NATIVE,
            deck = deck(), homeId = 28, lockId = 29)
        val lib = Library(applied = listOf(lost, separate))
        assertSame(lib, lib.recoverLiveStatus(null, 28, 29))
        assertSame(lib, lib.recoverLiveStatus(Target.HOME, 31, 29))
        assertSame(lib, lib.recoverLiveStatus(Target.BOTH, 28, -1))
        assertSame(lib, lib.recoverLiveStatus(Target.HOME, 28, -1))
        val restored = lib.recoverLiveStatus(Target.HOME, 28, 29)
        assertEquals(lost.copy(status = Status.APPLIED), restored.liveCandidate(Target.HOME))
        assertEquals(separate, restored.applied.last())
        assertSame(restored, restored.recoverLiveStatus(Target.HOME, 28, 29))
        val conflict = lib.copy(applied = lib.applied + separate.copy(plan = Plan()))
        assertSame(conflict, conflict.recoverLiveStatus(Target.HOME, 28, 29))
    }

    @Test fun disabledScheduleRetainsWindowButCannotReplaceWallpaper() {
        val day = ZonedDateTime.parse("2026-12-21T23:00:00Z")
        val profile = Profile(name = "Moon", plan = p, window = Period(), scheduleEnabled = false)
        val saved = Backup.parse(wire.encodeToString(backup().copy(profiles = listOf(profile))))
        assertEquals(Period(), saved.profiles.single().window)
        assertNull(winner(saved.profiles, day))
        val on = profile.copy(scheduleEnabled = true)
        assertEquals(on, winner(listOf(on), day))
    }
    @Test fun schemaAcceptsLegitimateBackup() {
        val saved=backup()
        assertEquals(saved,Backup.parse(wire.encodeToString(saved)))
    }
    @Test fun importRejectsUnsafeAndOutOfBoundsValues() {
        val saved=backup()
        val src=Source("m",Origin.FILE,"https://invalid.example/file","Bad")
        val invalid=listOf(saved.copy(version=22), saved.copy(sources=saved.sources+src),
            saved.copy(sources=saved.sources+src.copy(kind=Origin.COPY,uri="import:../outside")),
            saved.copy(preferences=Prefs(volume=138)),
            saved.copy(albums=listOf(Album("starter","Repeated",listOf("local-art","local-art")))),
            saved.copy(sources=listOf(Source("local-art",Origin.FILE,"content://example.documents/name","Bad"))),
            saved.copy(draft=p.copy(edits=mapOf("bad" to Edit(portrait=Placement(zoom=28f))))),
            saved.copy(draft=p.copy(intervalSec=-1)),
            saved.copy(profiles=listOf(Profile(name="bad",plan=p,window=Period(1470,1800)))),
            saved.copy(draft=p.copy(album="absent")))
        invalid.forEach { assertTrue(runCatching { Backup.parse(wire.encodeToString(it)) }.isFailure) }
        assertTrue(runCatching { Backup.parse("X".repeat(4*1024*1024+1)) }.isFailure)
    }
    @Test fun reconnectOnlyTouchesLinkedAlbumsAndPreservesOtherUses() {
        val old="saf:a:old"
        val new="saf:a:new"
        val first=Plan(album="affected",selected=old,edits=mapOf(old to Edit(gain=47)))
        val other=first.copy(album="private")
        val engine=Applied(plan=other,renderer=Renderer.LIVE,deck=Deck.start(old,listOf(old),other,now,Renderer.LIVE))
        val lib=Library(draft=first,profiles=listOf(Profile(name="Default",plan=first)),applied=listOf(engine),
            favorites=setOf(old),tags=mapOf(old to "sky"))
        val changed=lib.relink(old,new,setOf("affected"),true)
        assertEquals(new,changed.draft.selected)
        assertEquals(47,changed.draft.edit(new).gain)
        assertEquals(new,changed.profiles.first().plan.selected)
        assertEquals(engine,changed.applied.first())
        assertEquals(setOf(old,new),changed.favorites)
        assertEquals("sky",changed.tags[new])
    }
    @Test fun badOrMigratedSettingsKeepKnownFields() {
        val restored=wire.decodeFromString<Library>("""{"newData":true,"draft":{"volume":30,"unknown":1}}""")
        assertEquals(30,restored.draft.volume)
        assertEquals(900,restored.draft.intervalSec)
        assertEquals(false,Prefs().soundWanted)
    }
    @Test fun pinSurvivesRestartAndExpiresOnce() {
        val d=deck().move(Action.PIN,keys,p,now,Renderer.LIVE,now.wall+4000000)
        val persisted=wire.decodeFromString<Deck>(wire.encodeToString(d))
        val after=Now(now.wall+3600000,58400,17)
        assertEquals(d,persisted.move(Action.AUTO,keys,p,after,Renderer.LIVE))
        val due=after.copy(wall=now.wall+5000000)
        val afterDue=d.move(Action.AUTO,keys,p,due,Renderer.LIVE)
        assertNull(afterDue.pinUntil)
        assertEquals(2,afterDue.history.size)
        assertEquals(afterDue,afterDue.move(Action.AUTO,keys,p,due,Renderer.LIVE))
        assertTrue(deck().move(Action.PIN,keys,p,now,Renderer.LIVE).pinned(due))
    }
    @Test fun newShuffleIdentitiesJoinBeforeRepeats() {
        for(n in 2..31) {
            val rng=Random(n)
            val ids=(1..n).map {it.toString()}
            var d=Deck.start("1",ids,p,now,Renderer.LIVE,rng)
            repeat(n-1) { d=d.move(Action.NEXT,ids,p,now,Renderer.LIVE,random=rng) }
            assertEquals(ids.toSet(),d.seen)
            val expanded=ids+"new"
            d=d.move(Action.NEXT,expanded,p,now,Renderer.LIVE,random=rng)
            assertEquals("new",d.current)
            assertNotEquals("new",d.move(Action.NEXT,expanded,p,now,Renderer.LIVE,random=rng).current)
        }
    }
    @Test fun aLongHiddenPeriodDoesNotReplayAndVisibleTimingDoesNotDrift() {
        val d=deck()
        val visible=d.hide(now.copy(elapsed=now.elapsed+12345),900000)
        val late=Now(now.wall+9000000,now.elapsed+9000000,16)
        assertEquals(887655L,visible.show(late,900000).remaining(late,900000))
        assertEquals(0L,d.remaining(late,900000))
        val never=d.copy(paused=true)
        assertEquals(never,never.move(Action.AUTO,keys,p,late,Renderer.LIVE))
    }
    @Test fun dstClocksAndTies() {
        val spring=ZonedDateTime.parse("2026-03-08T01:30:00-05:00[America/New_York]")
        assertEquals(1800000L,nextBoundary(listOf(Period(165,300)),spring))
        val fall=ZonedDateTime.parse("2026-11-01T01:15:00-04:00[America/New_York]")
        assertEquals(900000L,nextBoundary(listOf(Period(90,210)),fall))
        val a=Profile("a","first",p,Period(0,0),2,12)
        assertEquals(a,winner(listOf(a.copy(id="z"),a),fall))
    }
    @Test fun mutePrecedence() {
        val prefs=Prefs(soundWanted=true,volume=15)
        val plan=p.copy(volume=33)
        fun gain(edit:Edit=Edit(),focus:Boolean=true,session:Boolean=true)=audibleGain(prefs,plan,edit,session,focus,SoundSurface.HOME,false,false)
        assertEquals(.33f,gain());assertEquals(.8f,gain(Edit(gain=80)))
        assertEquals(0f,gain(Edit(gain=100,mute=true)))
        assertEquals(0f,gain(focus=false));assertEquals(0f,gain(session=false))
    }
    @Test fun admissionAndDurationBounds() {
        assertTrue(videoBudget(720,1280,30f,Energy.ECO))
        assertFalse(videoBudget(1280,721,30f,Energy.ECO))
        assertFalse(videoBudget(1080,1920,60f,Energy.CUSTOM))
        assertEquals(900000L,p.copy(intervalSec=30).interval("one",Renderer.NATIVE))
        assertEquals(30000L,p.copy(intervalSec=1).interval("one",Renderer.LIVE))
        assertFalse(validate(Edit(posterMs=100),100))
    }
}

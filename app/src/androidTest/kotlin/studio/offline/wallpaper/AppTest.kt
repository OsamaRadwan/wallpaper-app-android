package studio.offline.wallpaper

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.AudioManager
import android.os.Build
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import studio.offline.wallpaper.domain.*
import studio.offline.wallpaper.domain.Target
import studio.offline.wallpaper.data.*
import java.io.File

@RunWith(AndroidJUnit4::class)
class AppTest {
    @get:Rule val rule=createAndroidComposeRule<MainActivity>()
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private val app get()=context.app
    @Before fun ready() {
        rule.waitUntil(15000) { app.repo.state.loaded }
        runBlocking { app.repo.configure {Prefs(language="en")}; app.repo.mutate {it.copy(draft=Plan())} }
        rule.waitForIdle()
    }
    @Test fun editCancelKeepsDraft() {
        rule.onNodeWithText("Edit").performClick()
        rule.onNodeWithContentDescription("Adjust placement").performClick()
        rule.onNodeWithText("Fit").performScrollTo().performClick()
        rule.onNodeWithContentDescription("Discard edits").performClick()
        rule.onNodeWithText("Wallpapers").assertIsDisplayed()
        assertEquals(Plan(),app.repo.state.lib.draft)
    }
    @Test fun setConfirmationIsNotApplication() {
        val before=app.repo.state.lib.applied
        rule.onNodeWithText("Set wallpaper").performClick()
        rule.onNodeWithText("Still wallpaper").assertExists()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(before,app.repo.state.lib.applied)
        assertNull(app.control.pending.value)
    }
    @Test fun cancelLockRecoveryKeepsTheChoiceWithoutWritingWallpaper() {
        val before = app.repo.state.lib
        val shared = Plan(target = Target.BOTH, mode = Mode.ORDERED, intervalSec = 60)
        val entry = Applied(plan = shared, renderer = Renderer.LIVE,
            deck = Deck.start(shared.selected, listOf(shared.selected), shared, app.now(), Renderer.LIVE))
        val notice = LinkNotice(entry.id, Plan(selected = "art:NIGHT", target = Target.LOCK))
        try {
            runBlocking { app.repo.mutate { it.copy(applied = listOf(entry), linkNotice = notice) } }
            rule.waitUntil(5000) {
                rule.onAllNodesWithText("Restore previous Lock image").fetchSemanticsNodes().isNotEmpty()
            }
            rule.onNodeWithText("Restore previous Lock image").performClick()
            rule.onNodeWithText("Still wallpaper").assertExists()
            rule.onNodeWithText("Cancel").performClick()
            rule.onNodeWithText("Restore previous Lock image").assertExists()
            assertEquals(notice, app.repo.state.lib.linkNotice)
            assertEquals(listOf(entry), app.repo.state.lib.applied)
            rule.onNodeWithText("Keep both").performClick()
            rule.waitUntil(5000) { app.repo.state.lib.linkNotice == null }
            assertNull(app.control.pending.value)
        } finally {
            runBlocking { app.repo.mutate { before } }
        }
    }
    @Test fun noSoundWithoutAnAppliedVideo() {
        val before = app.repo.state.lib
        try {
            runBlocking { app.repo.mutate { it.copy(applied = emptyList(), linkNotice = null) } }
            rule.onNodeWithText("Settings").performClick()
            rule.onNodeWithText("Wallpaper sound").performClick()
            rule.onNodeWithText("Enable wallpaper sound").assertHasNoClickAction()
            rule.onNodeWithText("Apply a video with audio to Home or Lock", substring = true).assertIsDisplayed()
            rule.onNodeWithText("Lock screen sound").assertDoesNotExist()
            rule.onNodeWithText("Play on every wake").assertDoesNotExist()
            rule.onNodeWithText("Resume sound").assertDoesNotExist()
            assertFalse(app.repo.config.soundWanted)
            assertFalse(app.playback.sessionActive)
        } finally {
            runBlocking { app.repo.mutate { before } }
        }
    }
    @Test fun navigationAndOfflineChoices() {
        rule.onNodeWithText("Add").performClick()
        rule.onNode(hasText("Select media") and hasText("Choose one or more photos and videos")).assertIsDisplayed()
        rule.onNode(hasText("Add folder") and hasText("Follow new files in a local folder")).assertIsDisplayed()
        rule.onNodeWithText("Keep an offline copy").assertExists()
        rule.onNodeWithText("Create color").performClick()
        rule.onNodeWithText("Two-color gradient").assertExists()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Library").performClick()
        rule.onNodeWithText("Favorites").assertExists()
        rule.onNodeWithText("Rotation").performClick()
        rule.onNodeWithText("Automatic rotation").performClick()
        rule.waitUntil(5000) {app.repo.state.lib.draft.mode.timed}
        rule.onNodeWithText("Shuffle").assertExists()
        rule.onNodeWithText("Settings").performClick()
        rule.onNodeWithText("العربية").performScrollTo().performClick()
        rule.waitUntil(5000) {app.repo.config.language=="ar"}
        rule.onAllNodesWithText("الإعدادات").assertCountEquals(2)
        rule.onNodeWithText("English").performScrollTo().performClick()
        rule.waitUntil(5000) {app.repo.config.language=="en"}
    }
}

// Storage and controller tests supply synthetic assignments. Launching the UI here
// would let onResume validate those entries against unrelated real system IDs
// during a wallpaper-color or configuration change.
@RunWith(AndroidJUnit4::class)
class CatalogTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val app get() = context.app

    @Before fun loadCatalog() {
        runBlocking { withTimeout(15000) { app.repo.read() } }
    }

    @Test fun picturesAndCacheBounds() {
        val kit=app.media
        val dimensions=kit.size(30000,20000)
        assertTrue(dimensions.first.toLong()*dimensions.second*4*3<=48L*1024*1024)
        runBlocking {
            for(m in starterItems) {
                val b=kit.prepared(m,320,580,Edit())
                assertNotNull(m.name,b)
                assertNotEquals(b!!.getPixel(150,16),b.getPixel(150,540))
                b.recycle()
            }
            val image=Bitmap.createBitmap(4,2,Bitmap.Config.ARGB_8888)
            image.eraseColor(Color.RED)
            val fit=place(image,60,60,Placement(fit=Fit.FIT,background=Color.BLUE))
            assertEquals(Color.BLUE,fit.getPixel(30,0))
            assertEquals(Color.RED,fit.getPixel(30,30))
            image.recycle();fit.recycle()
        }
    }
    @Test fun localVideoAndDecoderLease() {
        val clip=Media("test", "import:11111111-1111-1111-1111-111111111111","Test",Kind.VIDEO)
        val file=app.media.file(clip)
        val stream=context.getSystemService(AudioManager::class.java)
        val before=stream.getStreamVolume(AudioManager.STREAM_MUSIC)
        try {
            InstrumentationRegistry.getInstrumentation().context.assets.open("fixture.mp4").use { input->
                file.outputStream().use { input.copyTo(it) }
            }
            runBlocking {
                val meta=app.media.inspect(clip)
                assertEquals(320,meta.width); assertEquals(480,meta.height)
                assertTrue(meta.duration in 2900L..3100L)
                assertEquals(1,meta.tracks)
                assertTrue(app.media.decoder.tryLock())
                try { assertNull(app.media.bitmap(clip,213,333,625)) } finally {app.media.decoder.unlock()}
                val poster=app.media.bitmap(clip,213,333,700)
                assertNotNull(poster)
                poster?.recycle()
                // Both requests start on separate jobs. Each must obtain its own frame.
                val thumbnails=(1..2).map { index -> async {
                    app.media.bitmap(clip.copy(key="thumb:$index"),140,190,600,true)
                } }.awaitAll()
                assertTrue(thumbnails.all { it!=null })
                app.media.clear()
                assertTrue(file.exists())
                assertEquals(0L,app.media.bytes())
            }
        } finally {file.delete()}
        assertEquals(before,stream.getStreamVolume(AudioManager.STREAM_MUSIC))
    }
    @Test fun studioWaitsForLiveVideoToReleaseTheDecoder() {
        val clip = Media("return-to-studio", "import:22222222-2222-2222-2222-222222222222",
            "Studio test", Kind.VIDEO, modified = System.nanoTime())
        val file = app.media.file(clip)
        try {
            InstrumentationRegistry.getInstrumentation().context.assets.open("fixture.mp4").use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
            runBlocking {
                val lease = app.media.decoder
                lease.lock()
                val waiting = async { app.media.picture(clip, true, Edit(posterMs = 250)) }
                try {
                    delay(180)
                    assertFalse("A busy decoder should not leave an empty Studio picture", waiting.isCompleted)
                } finally { lease.unlock() }
                val frame = withTimeout(6000) { waiting.await() }
                assertNotNull(frame)
                frame?.recycle()
                assertFalse(lease.isLocked)
            }
        } finally { file.delete() }
    }
    @Test fun backupRestoresDraftAndHoldsSourceAccess() {
        val before=app.repo.state
        val prefs=app.repo.config
        val file=Source(kind=Origin.FILE,uri="content://example.documents/document/f1",title="Photo",
            referenceKey="saf:example.documents:f1")
        val album=Album(name="Backup",sourceIds=listOf(file.id))
        val plan=Plan(album=album.id,selected=file.referenceKey!!)
        val profile=Profile(name="Weekend",plan=plan,window=Period(days=setOf(6,7)))
        val transfer=Transfer(1,listOf(album),listOf(file),emptyMap(),setOf(plan.selected),
            emptyMap(),listOf(profile),plan,Prefs(volume=12,language="ar",soundWanted=true,refreshDaily=true,
                soundScreens=Target.BOTH,lockTile=true,wakeSoundFor="fake",wakePaused=true))
        try {
            runBlocking {
                Backup.restore(app,transfer,true)
                val restored=app.repo.state
                val pending=restored.lib.sources.last()
                assertTrue(pending.needsPicker)
                assertEquals(State.MISSING,pending.status)
                app.sources.refresh(pending.id).join()
                assertEquals(pending,app.repo.state.source(pending.id))
                assertTrue(restored.eligible(restored.lib.draft).isEmpty())
                assertEquals(before.lib.applied,restored.lib.applied)
                assertFalse(restored.lib.profiles.last().scheduleEnabled)
                assertEquals(profile.window,restored.lib.profiles.last().window)
                assertEquals(12,app.repo.config.volume)
                assertFalse(app.repo.config.soundWanted)
                assertFalse(app.repo.config.lockTile)
                assertNull(app.repo.config.wakeSoundFor)
                assertFalse(app.repo.config.wakePaused)
                assertEquals(Target.HOME, app.repo.config.soundScreens)
                assertFalse(app.repo.config.refreshDaily)
                assertFalse(app.playback.sessionActive)
            }
        } finally {
            runBlocking {
                app.repo.transact { before }
                app.repo.configure { prefs }
            }
        }
    }
    @Test fun fiveBrokenFilesRequireExplicitContinuation() {
        val before=app.repo.state
        val source=Source(kind=Origin.FILE,uri="",title="Recovery test")
        val album=Album(name="Recovery test",sourceIds=listOf(source.id))
        val missing=(1..5).map { Media("missing:$it","import:"+newId(),"Gone $it",Kind.IMAGE,added=it.toLong()) }
        val last=starterItems.first().copy(added=6)
        val plan=Plan(album=album.id,selected="previous",mode=Mode.ORDERED)
        val engine=Applied(plan=plan,renderer=Renderer.LIVE,
            deck=Deck.start("previous",emptyList(),plan,app.now(),Renderer.LIVE))
        try {
            runBlocking {
                app.repo.transact { w -> w.copy(lib=w.lib.copy(albums=w.lib.albums+album,
                    sources=w.lib.sources+source,applied=listOf(engine)),files=w.files+(source.id to (missing+last))) }
                assertEquals(ResultCode.NO_SOURCE,app.control.advance(engine.id,Action.REPAIR))
                val stopped=app.repo.state.lib.applied.single()
                assertTrue(stopped.needsReview)
                assertEquals(listOf("previous"),stopped.deck.history)
                assertEquals(listOf(last),app.repo.state.eligible(plan))
                assertEquals(ResultCode.NO_SOURCE,app.control.advance(engine.id,Action.AUTO))
                assertEquals(stopped,app.repo.state.lib.applied.single())
                assertEquals(ResultCode.SUCCESS,app.control.advance(engine.id,Action.REPAIR))
                val recovered=app.repo.state.lib.applied.single()
                assertFalse(recovered.needsReview)
                assertEquals(listOf("previous",last.key),recovered.deck.history)
            }
        } finally { runBlocking { app.repo.transact { before } } }
    }
    @Test fun incompleteScanDoesNotPruneKnownMedia() {
        val before=app.repo.state
        val source=Source(kind=Origin.TREE,uri="",title="Scan",status=State.SCANNING,generation=7)
        val known=starterItems[1]
        val discovered=starterItems[2]
        try {
            runBlocking {
                app.repo.transact { w -> w.copy(lib=w.lib.copy(sources=w.lib.sources+source),
                    files=w.files+(source.id to listOf(known))) }
                app.repo.mutate { it.replace(source.copy(generation=8)) }
                app.repo.publishScan(source.id,8,listOf(discovered),false,emptyMap(),1)
                app.repo.mutate { it.replace(source.copy(status=State.PARTIAL,generation=8)) }
                assertEquals(listOf(known,discovered),app.repo.state.files[source.id])
                app.repo.publishScan(source.id,7,emptyList(),true,emptyMap(),0)
                assertEquals(listOf(known,discovered),app.repo.state.files[source.id])
                app.repo.publishScan(source.id,8,emptyList(),true,emptyMap(),1)
                assertEquals(listOf(discovered),app.repo.state.files[source.id])
                assertEquals(State.READY,app.repo.state.source(source.id)?.status)
            }
        } finally { runBlocking { app.repo.transact { before } } }
    }
    @Test fun startupCancelsOrphanButKeepsCurrentWork() {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("wallpaperLab") == "yes")
        Assume.assumeTrue(Build.HARDWARE in listOf("ranchu", "goldfish", "cutf_cvm"))
        val before = app.repo.state
        val manager = WorkManager.getInstance(context)
        val oldId = newId()
        val current = Applied(plan = Plan(mode = Mode.ORDERED, policy = Policy.IMAGES),
            renderer = Renderer.NATIVE, deck = Deck())
        fun observe(id: String) = manager.getWorkInfosForUniqueWorkFlow("wallpaper:$id")
        try {
            runBlocking {
                withTimeout(15000) {
                    app.repo.mutate { it.copy(applied = it.applied + current) }
                    app.enqueue(oldId, 900)
                    app.enqueue(current.id, 900)
                    val old = observe(oldId).first { it.isNotEmpty() }.single()
                    val keep = observe(current.id).first { it.isNotEmpty() }.single()
                    assertEquals(WorkInfo.State.ENQUEUED, old.state)
                    app.control.reconcileWork()
                    val end = observe(oldId).first { it.isEmpty() || it.all { request -> request.state.isFinished } }
                    assertTrue(end.all { it.state == WorkInfo.State.CANCELLED })
                    val remaining = observe(current.id).first().single()
                    assertEquals(keep.id, remaining.id)
                    assertEquals(WorkInfo.State.ENQUEUED, remaining.state)
                }
            }
        } finally {
            manager.cancelUniqueWork("wallpaper:$oldId")
            manager.cancelUniqueWork("wallpaper:${current.id}")
            runBlocking { app.repo.transact { before } }
            app.control.schedule()
        }
    }

    @Test fun openingAndCancelingLockSetupPreservesSystemWallpapers() {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("wallpaperLab") == "yes")
        Assume.assumeTrue(Build.HARDWARE in listOf("ranchu", "goldfish", "cutf_cvm"))
        val manager = WallpaperManager.getInstance(context)
        val before = app.repo.state.lib
        val homeId = manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM)
        val lockId = manager.getWallpaperId(WallpaperManager.FLAG_LOCK)
        val picker = app.control.lockPicker()
        val p = Plan(target = Target.LOCK, mode = Mode.ORDERED, intervalSec = 30)
        assertEquals(Renderer.LIVE, p.route(starterItems.first()))
        try {
            runBlocking {
                if (picker != null) {
                    assertTrue(Build.VERSION.SDK_INT >= 34)
                    assertEquals("com.google.android.apps.wallpaper", picker.`package`)
                    assertEquals("live_wallpapers", picker.data?.getQueryParameter("collection_id"))
                    assertEquals(ResultCode.PICK_LOCK, app.control.begin(p, pickLock = true))
                    assertEquals(before.applied, app.repo.state.lib.applied)
                    assertEquals(p, app.repo.state.lib.pendingLock?.draft?.plan)
                    app.control.verify()
                    assertEquals(ResultCode.CANCELED, app.control.lockOutcome.value)
                    assertNull(app.repo.state.lib.pendingLock)
                } else {
                    assertEquals(ResultCode.UNSUPPORTED, app.control.begin(p, pickLock = true))
                    assertNull(app.repo.state.lib.pendingLock)
                }
                assertEquals(homeId, manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM))
                assertEquals(lockId, manager.getWallpaperId(WallpaperManager.FLAG_LOCK))
            }
        } finally {
            app.control.lockOutcome.value = null
            runBlocking { app.repo.mutate { before } }
        }
    }

    @Test fun nativeDestinationsAndExternalChange() {
        // Run explicitly on a disposable emulator. Never write a developer's actual phone.
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("wallpaperLab")=="yes")
        Assume.assumeTrue(Build.HARDWARE in listOf("ranchu","goldfish","cutf_cvm"))
        val manager=WallpaperManager.getInstance(context)
        Assume.assumeTrue(manager.isWallpaperSupported && manager.isSetWallpaperAllowed)
        runBlocking {
            val result=app.control.begin(Plan(target=Target.HOME,mode=Mode.ORDERED,policy=Policy.IMAGES))
            assertEquals(ResultCode.SUCCESS,result)
            val a=app.repo.state.lib.applied.first {it.plan.target==Target.HOME}
            assertEquals(manager.getWallpaperId(1),a.homeId)
            assertEquals(ResultCode.SUCCESS,app.control.begin(Plan(target=Target.LOCK,selected="art:NIGHT")))
            assertTrue(manager.getWallpaperId(2)>0)
            assertEquals(a.homeId,manager.getWallpaperId(1))
            val outside=Artwork.draw(Art(Motif.FOREST),200,400)
            val id=manager.setBitmap(outside,null,false,1)
            outside.recycle()
            assertEquals(ResultCode.REPLACED,app.control.advance(a.id,Action.NEXT))
            assertEquals(id,manager.getWallpaperId(1))
        }
    }
}

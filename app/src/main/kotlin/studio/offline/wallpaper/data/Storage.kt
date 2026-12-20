package studio.offline.wallpaper.data

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import studio.offline.wallpaper.domain.*
import java.io.ByteArrayOutputStream
import java.io.File

private val Context.preferences by preferencesDataStore("preferences")
private val prefsKey = stringPreferencesKey("settings_v1")

@Entity(primaryKeys = ["source","identity"])
data class ItemRow(val source: String, val identity: String, val payload: String, val generation: Long)
@Entity
data class Part(@PrimaryKey val part: Int, val bytes: ByteArray)

@Dao
interface CatalogDao {
    @Query("SELECT * FROM Part ORDER BY part") suspend fun parts(): List<Part>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun write(parts: List<Part>)
    @Query("DELETE FROM Part WHERE part >= :size") suspend fun trim(size: Int)
    @Query("SELECT * FROM ItemRow ORDER BY source, rowid") suspend fun items(): List<ItemRow>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(items: List<ItemRow>)
    @Query("DELETE FROM ItemRow WHERE source = :id AND generation <> :generation") suspend fun prune(id: String, generation: Long)
    @Query("DELETE FROM ItemRow WHERE source = :id") suspend fun remove(id: String)
}

@Database(entities=[Part::class,ItemRow::class], version=1, exportSchema=true)
abstract class CatalogDb : RoomDatabase() { abstract fun dao(): CatalogDao }

fun Context.now() = Now(System.currentTimeMillis(), SystemClock.elapsedRealtime(),
    Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, -1))

class Repository(private val ctx: Context, val scope: CoroutineScope) {
    private val db = Room.databaseBuilder(ctx, CatalogDb::class.java, "catalog.db").build()
    private val dao = db.dao()
    private val mutex = Mutex()
    private val prefsMutex = Mutex()
    @Volatile private var ready = CompletableDeferred<Unit>()
    private val _openFailed = MutableStateFlow(false)
    val openFailed = _openFailed.asStateFlow()
    private val _world = MutableStateFlow(World())
    val world = _world.asStateFlow()
    private val _prefs = MutableStateFlow(Prefs())
    val prefs = _prefs.asStateFlow()
    val state get() = world.value
    val config get() = prefs.value
    val scanJobs = MutableStateFlow<Set<String>>(emptySet())
    val errors = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val diagnostics = Diagnostics(ctx)
    init { loadCatalog() }
    @Synchronized fun retryOpen(): Boolean {
        if (!_openFailed.value) return false
        ready = CompletableDeferred()
        _openFailed.value = false
        loadCatalog()
        return true
    }
    private fun loadCatalog() {
        scope.launch(Dispatchers.IO) {
            try {
                val pref = runCatching {
                    ctx.preferences.data.first()[prefsKey]?.let { wire.decodeFromString<Prefs>(it) }
                }.getOrNull() ?: Prefs()
                _prefs.value = pref
                val bytes = ByteArrayOutputStream()
                dao.parts().forEach { bytes.write(it.bytes) }
                val saved = if (bytes.size() == 0) Library() else wire.decodeFromString<Library>(bytes.toString("UTF-8"))
                val lib = saved.copy(sources = saved.sources.map {
                    if (it.status == State.SCANNING) it.copy(status=State.PARTIAL) else it
                })
                val media = dao.items().groupBy({ it.source }) { wire.decodeFromString<Media>(it.payload) }
                _world.value = World(lib, media + ("local-art" to starterItems), loaded = true)
                ready.complete(Unit)
            } catch (e: Exception) {
                diagnostics.log("catalog_open", e)
                ready.completeExceptionally(e)
                _openFailed.value = true
            }
        }
    }
    suspend fun read(): World { ready.await(); return state }
    private suspend fun persist(lib: Library) {
        // Each row stays well below Android's CursorWindow boundary even for large shuffle bags.
        val bytes = wire.encodeToString(lib).encodeToByteArray()
        val parts = bytes.indices.step(128 * 1024).mapIndexed { i, start ->
            Part(i, bytes.copyOfRange(start, minOf(bytes.size, start + 128 * 1024)))
        }
        dao.write(parts)
        dao.trim(parts.size)
    }
    suspend fun mutate(change: (Library) -> Library) = transact { w -> w.copy(lib=change(w.lib)) }
    suspend fun transact(change: (World) -> World) = withContext(Dispatchers.IO) {
        ready.await()
        mutex.withLock {
            val old = state
            val new = change(old)
            if (new != old) {
                db.withTransaction {
                    if (old.lib != new.lib) persist(new.lib)
                    for (id in old.files.keys - new.files.keys) dao.remove(id)
                    for ((id, list) in new.files) {
                        if (id == "local-art" || list === old.files[id] || list == old.files[id]) continue
                        val gen = new.source(id)?.generation ?: 0
                        dao.remove(id)
                        list.chunked(160).forEach { batch ->
                            dao.upsert(batch.map { ItemRow(id, it.key, wire.encodeToString(it),gen) })
                        }
                    }
                }
                _world.value = new
            }
        }
    }
    suspend fun publishScan(id: String, gen: Long, batch: List<Media>, done: Boolean,
                            folders: Map<String,String>, total: Int) = withContext(Dispatchers.IO) {
        ready.await()
        mutex.withLock {
            val old = state
            val s = old.source(id)?.takeIf { it.generation == gen } ?: return@withLock
            val updated = s.copy(status=if (done) State.READY else State.SCANNING, progress=total,
                folders=folders.toMap(), refreshed=if (done) System.currentTimeMillis() else s.refreshed)
            val next = old.lib.replace(updated)
            val existing = old.files[id].orEmpty().associateByTo(linkedMapOf()) { it.key }
            val fresh = batch.map { item ->
                val previous = existing[item.key]
                item.copy(added=previous?.added ?: item.added)
            }
            var complete: List<Media>? = null
            db.withTransaction {
                dao.upsert(fresh.map { ItemRow(id,it.key, wire.encodeToString(it),gen) })
                if (done) {
                    dao.prune(id, gen)
                    complete = db.openHelper.readableDatabase.query(
                        "SELECT payload FROM ItemRow WHERE source=? ORDER BY rowid",arrayOf(id)
                    ).use { cursor -> buildList { while (cursor.moveToNext()) add(wire.decodeFromString<Media>(cursor.getString(0))) } }
                }
                persist(next)
            }
            fresh.forEach { existing[it.key] = it }
            _world.value = old.copy(lib=next, files=old.files+(id to (complete ?: existing.values.toList())))
        }
    }
    suspend fun configure(change: (Prefs) -> Prefs) = withContext(Dispatchers.IO) {
        ready.await()
        prefsMutex.withLock {
            val p = change(config)
            ctx.preferences.edit { it[prefsKey] = wire.encodeToString(p) }
            _prefs.value = p
        }
    }
    fun task(block: suspend () -> Unit): Job = scope.launch(Dispatchers.IO) {
        try { block() } catch (e: CancellationException) { throw e }
        catch (e: Exception) { diagnostics.log("operation_failed", e); errors.tryEmit("operation_failed") }
    }
    suspend fun mark(key: String, issue: Issue) {
        if (key.startsWith("art:")) return
        transact { w -> w.copy(files=w.files.mapValues { (_,list) ->
            if (list.any { it.key==key }) list.map { if (it.key==key) it.copy(issue=issue) else it } else list
        }) }
    }
}

class Diagnostics(ctx: Context) {
    private val file = File(ctx.noBackupFilesDir,"events.txt")
    private val old = File(ctx.noBackupFilesDir,"events.old")
    @Synchronized fun log(event: String, error: Throwable? = null) {
        runCatching {
            if (file.length() >= 510 * 1024) { old.delete(); if (!file.renameTo(old)) file.delete() }
            file.appendText("${System.currentTimeMillis()}  ${event.take(60)} ${error?.javaClass?.simpleName.orEmpty()}\n")
        }
    }
    @Synchronized fun read() = runCatching { file.readLines().takeLast(40).reversed() }.getOrDefault(emptyList())
    @Synchronized fun export(output: java.io.OutputStream) {
        for (source in listOf(old,file)) if(source.isFile) source.inputStream().use { it.copyTo(output) }
    }
}

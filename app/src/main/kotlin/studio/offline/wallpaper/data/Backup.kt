package studio.offline.wallpaper.data

import android.net.Uri
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import studio.offline.wallpaper.WallpaperApp
import studio.offline.wallpaper.domain.*
import java.io.ByteArrayOutputStream

@Serializable
data class Transfer(
    val version:Int,
    val albums:List<Album>,
    val sources:List<Source>,
    val colors:Map<String,Media>,
    val favorites:Set<String>,
    val tags:Map<String,String>,
    val profiles:List<Profile>,
    val draft:Plan,
    val preferences:Prefs
)

object Backup {
    private const val LIMIT=4*1024*1024
    suspend fun write(app:WallpaperApp,uri:Uri) {
        require(uri.scheme=="content")
        val w=app.repo.read()
        val colors=w.lib.sources.filter { it.kind==Origin.BUILT_IN && it.id!="local-art" }
            .associate { it.id to w.files.getValue(it.id).first() }
        val transfer=Transfer(1,w.lib.albums,w.lib.sources.map { s ->
            val key=if(s.kind==Origin.FILE || s.kind==Origin.COPY)
                w.files[s.id]?.firstOrNull()?.key ?: s.referenceKey else null
            s.copy(generation=0,progress=0,refreshed=0,folders=emptyMap(),status=State.READY,referenceKey=key)
        },colors,w.lib.favorites,w.lib.tags,w.lib.profiles,w.lib.draft,app.repo.config.withoutSound())
        val bytes=wire.encodeToString(transfer).encodeToByteArray()
        require(bytes.size<=LIMIT)
        app.contentResolver.openOutputStream(uri,"wt")?.use { it.write(bytes) } ?: error("destination")
    }
    fun read(app:WallpaperApp,uri:Uri):Transfer {
        require(uri.scheme=="content")
        val stream=ByteArrayOutputStream()
        app.contentResolver.openInputStream(uri)?.use { input ->
            val chunk=ByteArray(16384)
            while(true) {
                val n=input.read(chunk)
                if(n<0) break
                check(stream.size()+n<=LIMIT)
                stream.write(chunk,0,n)
            }
        } ?: error("source")
        return parse(stream.toString("UTF-8"))
    }
    fun parse(text:String):Transfer {
        require(text.length in 2..LIMIT)
        val v=wire.decodeFromString<Transfer>(text)
        require(v.version==1 && v.albums.size in 1..500 && v.sources.size<=5000 && v.profiles.size<=300)
        require(v.albums.map { it.id }.distinct().size==v.albums.size && v.sources.map { it.id }.distinct().size==v.sources.size)
        val ids=v.sources.map { it.id }.toSet()
        val albums=v.albums.map { it.id }.toSet()
        fun name(s:String)=s.isNotBlank() && s.length<=256 && !s.contains('\u0000')
        fun period(t:Period) { require(t.start in 0..1439 && t.end in 0..1439 && t.days.all { it in 1..7 }) }
        fun placement(p:Placement) {
            require(p.x in 0f..1f && p.y in 0f..1f && p.zoom in 1f..5f && p.dim in 0f..1f &&
                p.warmth in -1f..1f && p.quarterTurns in 0..3)
        }
        fun edit(e:Edit) {
            placement(e.portrait);e.landscape?.let(::placement)
            require(e.startMs in 0L..604800000 && e.posterMs in 0L..604800000 &&
                (e.endMs==null || e.endMs in (e.startMs+1)..604800000L) &&
                (e.gain ?: 0) in 0..100 && (e.durationSec ?: 30) in 30..604800 && e.audioTrack in 0..255)
        }
        fun plan(p:Plan) {
            require(p.album in albums && p.intervalSec in 30..604800 && (p.volume ?: 0) in 0..100)
            edit(p.defaults);p.edits.values.forEach(::edit)
        }
        v.albums.forEach {
            require(name(it.id) && name(it.name) && it.sourceIds.all(ids::contains))
            require(it.sourceIds.distinct().size==it.sourceIds.size)
        }
        require(v.profiles.map { it.id }.distinct().size==v.profiles.size)
        require(v.colors.keys==v.sources.filter { it.kind==Origin.BUILT_IN && it.id!="local-art" }.map { it.id }.toSet())
        v.sources.forEach { s ->
            require(name(s.id) && s.title.length<=1024 && s.uri.length<16384)
            require(s.id!="local-art" || s.kind==Origin.BUILT_IN)
            s.referenceKey?.let { key ->
                require(key.length<=32768 && ((s.kind==Origin.FILE && key.startsWith("saf:")) ||
                    (s.kind==Origin.COPY && key=="copy:"+s.uri.removePrefix("import:"))))
            }
            when(s.kind) {
                Origin.BUILT_IN -> require(s.uri.isEmpty() && (s.id=="local-art" || v.colors.containsKey(s.id)))
                Origin.COPY -> require(s.uri.matches(Regex("import:[0-9a-f-]{36}")))
                else -> {
                    val u=java.net.URI(s.uri)
                    require(u.scheme=="content" && !u.authority.isNullOrBlank() && u.userInfo==null &&
                        u.fragment==null && !s.uri.contains('\\'))
                }
            }
        }
        v.colors.forEach { (id,m)-> require(id in ids && m.kind==Kind.ART && m.uri.isEmpty() && m.art?.motif==Motif.COLOR && m.key.startsWith("color:")) }
        plan(v.draft)
        v.profiles.forEach { require(name(it.name) && it.priority in 0..5);plan(it.plan);it.window?.let(::period) }
        v.preferences.let { p ->
            require(p.cacheMiB in 32..512 && p.threshold in 5..50 && p.volume in 0..100 && p.language in listOf("","ar","en"))
            p.quiet?.let(::period)
        }
        return v
    }

    suspend fun restore(app:WallpaperApp,v:Transfer,restorePreferences:Boolean=false) {
        // Imported URIs are inert definitions. Only a new picker grant can activate them.
        val sourceKeys=v.sources.associate { it.id to if(it.id=="local-art") "local-art" else newId() }
        val map=v.albums.associate { it.id to newId() }
        val sources=v.sources.filterNot {it.id=="local-art"}.map {
            it.copy(id=sourceKeys.getValue(it.id),status=if(it.kind==Origin.BUILT_IN)State.READY else State.MISSING,
                refreshed=0,generation=0,progress=0,folders=emptyMap(),needsPicker=it.kind!=Origin.BUILT_IN)
        }
        val albums=v.albums.map { it.copy(id=map.getValue(it.id),sourceIds=it.sourceIds.map(sourceKeys::getValue)) }
        val profiles=v.profiles.map { it.copy(id=newId(),plan=it.plan.copy(album=map.getValue(it.plan.album)),scheduleEnabled=false) }
        val draft=v.draft.copy(album=map.getValue(v.draft.album))
        app.repo.transact { w->
            w.copy(lib=w.lib.copy(albums=w.lib.albums+albums,sources=w.lib.sources+sources,
                profiles=w.lib.profiles+profiles,draft=draft,favorites=w.lib.favorites+v.favorites,tags=v.tags+w.lib.tags),
                files=w.files+v.colors.map { (id,m) -> sourceKeys.getValue(id) to listOf(m) })
        }
        if(restorePreferences) {
            app.repo.configure { v.preferences.withoutSound().copy(refreshDaily=it.refreshDaily) }
            app.media.enforceLimit()
        }
    }
}

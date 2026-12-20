package studio.offline.wallpaper.data

import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.CancellationSignal
import android.os.StatFs
import androidx.core.net.toUri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document as Doc
import android.webkit.MimeTypeMap
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.update
import studio.offline.wallpaper.domain.*
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

fun documentKey(context: Context, uri: Uri): String {
    require(uri.scheme == "content" && !uri.authority.isNullOrEmpty())
    val id = runCatching {
        if (DocumentsContract.isDocumentUri(context, uri)) DocumentsContract.getDocumentId(uri) else null
    }.getOrNull()
    return if (id != null) "saf:${uri.authority}:$id" else "saf:$uri"
}

fun typeOf(mime: String?, name: String): Kind? {
    val type = if (mime.isNullOrBlank() || mime == "application/octet-stream")
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
    else mime
    return when {
        type in setOf("image/jpeg","image/jpg","image/pjpeg","image/png","image/webp","image/bmp","image/x-ms-bmp",
            "image/gif","image/heic","image/heif","image/avif","image/apng") -> Kind.IMAGE
        type?.startsWith("video/") == true && type !in setOf("video/mp2t","video/vnd.mpegurl") -> Kind.VIDEO
        else -> null
    }
}

class Sources(private val ctx: Context, private val repo: Repository, private val media: MediaKit) {
    private val cr = ctx.contentResolver
    private val jobs = ConcurrentHashMap<String, Job>()
    private val observers = ConcurrentHashMap<String, ContentObserver>()
    private val delayed = ConcurrentHashMap<String, Job>()
    private val columns = arrayOf(Doc.COLUMN_DOCUMENT_ID,Doc.COLUMN_DISPLAY_NAME,Doc.COLUMN_MIME_TYPE,
        Doc.COLUMN_SIZE, Doc.COLUMN_LAST_MODIFIED)
    private val scanner = Dispatchers.IO.limitedParallelism(1)
    private fun take(uri: Uri, resultFlags: Int): Boolean {
        if (uri.scheme != "content") return false
        val flags = resultFlags and Intent.FLAG_GRANT_READ_URI_PERMISSION
        if (flags != 0) runCatching { cr.takePersistableUriPermission(uri, flags) }
        return cr.persistedUriPermissions.any { it.isReadPermission && it.uri == uri }
    }
    private fun resolveGrant(uri: Uri): Uri? {
        val key = documentKey(ctx,uri)
        return repo.state.lib.sources.firstNotNullOfOrNull { s ->
            if (s.kind == Origin.TREE && s.status == State.READY)
                repo.state.files[s.id]?.firstOrNull { it.key == key }?.uri?.let(Uri::parse)
            else null
        }
    }
    private fun readFile(uri: Uri): Media {
        require(uri.scheme == "content")
        return cr.query(uri, null,null,null,null)?.use { c ->
            check(c.moveToFirst())
            fun value(col: String) = c.getColumnIndex(col).takeIf { it >= 0 && !c.isNull(it) }?.let { c.getString(it) }
            val title = value(Doc.COLUMN_DISPLAY_NAME) ?: "Media"
            val type = value(Doc.COLUMN_MIME_TYPE) ?: cr.getType(uri)
            val kind = typeOf(type,title) ?: throw IllegalArgumentException("unsupported")
            Media(documentKey(ctx,uri),uri.toString(),title,kind,type.orEmpty(),
                value(Doc.COLUMN_SIZE)?.toLongOrNull() ?: 0, value(Doc.COLUMN_LAST_MODIFIED)?.toLongOrNull() ?: 0,
                System.currentTimeMillis())
        } ?: error("unreachable")
    }

    suspend fun addFiles(albumId: String, uris: List<Uri>, flags: Int, copy: Boolean = false, repair: String? = null) {
        repo.read()
        val added = mutableListOf<Pair<Source,Media>>()
        val created = mutableListOf<File>()
        try {
            for (uri in uris.distinct()) {
                currentCoroutineContext().ensureActive()
                if (uri.scheme != "content") continue
                try {
                    val file = readFile(uri)
                    if (copy) {
                        val local = import(file)
                        created.add(media.file(local))
                        added.add(Source(kind=Origin.COPY,uri=local.uri,title=file.name,refreshed=System.currentTimeMillis()) to local)
                    } else {
                        val granted = if (take(uri,flags)) uri else resolveGrant(uri)
                        val actual = file.copy(uri=(granted ?: uri).toString())
                        val src = Source(kind=Origin.FILE, uri=actual.uri, title=actual.name,
                            status=if (granted == null) State.TRANSIENT else State.READY, refreshed=System.currentTimeMillis())
                        added.add(src to actual)
                    }
                } catch(e: CancellationException) { throw e }
                catch(e: Exception) {
                    repo.diagnostics.log("source_unavailable",e)
                    repo.errors.tryEmit(if (copy) "copy_failed" else "unsupported")
                }
            }
            if (added.isEmpty()) return
            attach(albumId,added, repair)
            created.clear()
        } finally {
            created.forEach { it.delete() }
        }
    }

    suspend fun addColor(album: String, top: Int, bottom: Int) {
        val id = newId()
        val m = Media("color:$id","","#%06X".format(top and 0xffffff),Kind.ART,art=Art(Motif.COLOR,top,bottom),
            added=System.currentTimeMillis())
        attach(album, listOf(Source(id,Origin.BUILT_IN,"",m.name) to m),null)
    }

    private suspend fun attach(albumId: String, added: List<Pair<Source,Media>>, repair: String?) {
        repo.transact { w ->
            val dest = w.album(albumId) ?: error("album")
            val sources = w.lib.sources.toMutableList()
            val ids = dest.sourceIds.toMutableList()
            val files = w.files.toMutableMap()
            var lib = w.lib
            val first = added.first().second
            for ((src,item) in added) {
                val existing = if (repair == null) sources.find { it.kind == Origin.FILE && it.uri == src.uri && it.uri.isNotEmpty() } else null
                val actual = src.copy(id=repair ?: existing?.id ?: src.id)
                if (repair != null) {
                    val old = files[repair]?.firstOrNull()?.key ?: w.source(repair)?.referenceKey
                    if (old != null && old != item.key) {
                        val linked = w.lib.albums.filter { repair in it.sourceIds }.map { it.id }.toSet()
                        val retained = files.any { (id,list) -> id!=repair && list.any { it.key==old } }
                        lib = lib.relink(old,item.key,linked,retained)
                    }
                }
                sources.removeAll { it.id == actual.id }
                sources.add(actual)
                if (actual.id !in ids) ids.add(actual.id)
                files[actual.id] = listOf(item)
            }
            val album = lib.albums.first { it.id==dest.id }
            val selection = if (repair != null) lib.draft else lib.draft.copy(album=dest.id,selected=first.key,
                asPoster=false, favoritesOnly=false, mode=Mode.FIXED)
            w.copy(lib=lib.replace(album.copy(sourceIds=ids,only=album.only?.plus(added.map { it.second.key })))
                .copy(sources=sources,draft=selection), files=files)
        }
        if (repair!=null) releaseUnused()
    }

    suspend fun addTree(albumId: String, uri: Uri, flags: Int, repair: String? = null) {
        require(uri.scheme=="content" && DocumentsContract.isTreeUri(uri))
        if (!take(uri,flags)) { repo.errors.tryEmit("tree_permission"); return }
        val root = DocumentsContract.buildDocumentUriUsingTree(uri,DocumentsContract.getTreeDocumentId(uri))
        val name = runCatching {
            cr.query(root,arrayOf(Doc.COLUMN_DISPLAY_NAME),null,null,null)?.use { if(it.moveToFirst()) it.getString(0) else null }
        }.getOrNull() ?: DocumentsContract.getTreeDocumentId(uri).substringAfterLast('/')
        val w = repo.read()
        val existing = repair?.let(w::source) ?: w.lib.sources.find { it.kind==Origin.TREE && it.uri==uri.toString() }
        val src = (existing ?: Source(kind=Origin.TREE,uri=uri.toString(),title=name))
            .copy(uri=uri.toString(),title=name,enabled=true,status=State.PARTIAL,needsPicker=false)
        jobs[src.id]?.cancelAndJoin()
        repo.mutate { lib ->
            val album = lib.albums.first { it.id==albumId }
            lib.replace(album.copy(sourceIds=(album.sourceIds+src.id).distinct())).copy(
                sources=lib.sources.filterNot { it.id==src.id }+src,
                draft=if (repair!=null) lib.draft else lib.draft.copy(album=albumId,selected="",mode=Mode.FIXED,asPoster=false,favoritesOnly=false))
        }
        observe(src)
        refresh(src.id)
        if (repair != null) releaseUnused()
    }

    private suspend fun import(file: Media): Media {
        val name = newId()
        val out = File(media.imports,name)
        val tmp = File(media.imports,"$name.part")
        try {
            // Keep a reserve without forcing Android to evict unrelated cache files.
            val path = media.imports.absolutePath
            val reserve = 32L*1024*1024
            val space = StatFs(path)
            check(space.availableBytes - reserve > file.size.coerceAtLeast(0))
            cr.openInputStream(file.uri.toUri())?.use { input ->
                FileOutputStream(tmp).use { dest ->
                    val buffer = ByteArray(128*1024)
                    var bytesSinceCheck=0
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        if (n > 0) {
                            bytesSinceCheck+=n
                            if (bytesSinceCheck>=4*1024*1024) {
                                space.restat(path)
                                check(space.availableBytes > reserve)
                                bytesSinceCheck=0
                            }
                            dest.write(buffer,0,n)
                        }
                    }
                    dest.fd.sync()
                }
            } ?: error("missing")
            check(tmp.length()>0 && (file.size<=0 || file.size==tmp.length()))
            val local=file.copy(key="copy:$name",uri="import:$name.part",size=tmp.length(),issue=Issue.NONE)
            val info=media.inspect(local,Energy.BALANCED)
            check(info.width>0 && info.height>0 && info.issue !in setOf(Issue.MISSING,Issue.CORRUPT,Issue.PROTECTED))
            checkNotNull(media.bitmap(local, 256, 256, 0)).recycle()
            check(tmp.renameTo(out))
            return local.copy(uri="import:$name")
        } finally { tmp.delete() }
    }

    fun observe(src: Source) {
        observers.remove(src.id)?.let { runCatching { cr.unregisterContentObserver(it) } }
        if (src.kind != Origin.TREE || !src.enabled || src.needsPicker || src.status == State.MISSING) return
        val observer = object: ContentObserver(null) {
            override fun onChange(selfChange: Boolean) {
                delayed.remove(src.id)?.cancel()
                delayed[src.id] = repo.task { delay(1400); refresh(src.id) }
            }
        }
        runCatching {
            cr.registerContentObserver(src.uri.toUri(),true,observer)
            observers[src.id]=observer
        }
    }

    fun refresh(id: String, more: Boolean = false): Job {
        synchronized(jobs) {
            jobs[id]?.takeIf { it.isActive }?.let { return it }
            val job = repo.scope.launch(scanner, start=CoroutineStart.LAZY) {
                repo.scanJobs.update { it+id }
                try {
                    val s = repo.read().source(id) ?: return@launch
                    if (!s.enabled || s.needsPicker) return@launch
                    when (s.kind) {
                        Origin.TREE -> scan(s, if (more) s.progress + 2000 else 2000)
                        Origin.FILE, Origin.COPY -> {
                            val prev=repo.state.files[id]?.firstOrNull() ?: return@launch
                            val item=if (s.kind==Origin.COPY) {
                                check(media.file(prev).exists()); prev.copy(issue=Issue.NONE)
                            } else readFile(s.uri.toUri()).copy(added=prev.added)
                            repo.transact { w -> if (w.source(id)==null) w else w.copy(
                                lib=w.lib.replace(s.copy(status=if(s.status==State.TRANSIENT) State.TRANSIENT else State.READY,
                                    refreshed=System.currentTimeMillis())), files=w.files+(id to listOf(item))) }
                        }
                        Origin.BUILT_IN -> Unit
                    }
                } catch (e: CancellationException) {
                    withContext(NonCancellable) { repo.mutate { l ->
                        val s = l.sources.find { it.id==id && it.status==State.SCANNING }
                        if (s!=null) l.replace(s.copy(status=State.PARTIAL)) else l
                    } }
                    throw e
                } catch (e: Exception) {
                    repo.diagnostics.log("scan_failed",e)
                    repo.mutate { l -> l.copy(sources=l.sources.map {
                        if (it.id==id) it.copy(status=if (it.progress>0 && e !is SecurityException) State.PARTIAL else State.MISSING) else it
                    }) }
                } finally { repo.scanJobs.update { it-id } }
            }
            jobs[id]=job
            job.invokeOnCompletion { jobs.remove(id,job) }
            job.start()
            return job
        }
    }
    fun cancel(id: String) { jobs[id]?.cancel() }
    fun refreshStale(album: String? = null) {
        val world=repo.state
        val ids=album?.let { world.album(it)?.sourceIds }
        world.lib.sources.filter { it.enabled && (ids==null || it.id in ids) && it.kind==Origin.TREE &&
            it.status==State.READY && System.currentTimeMillis()-it.refreshed>6*3600_000L }.forEach { refresh(it.id) }
    }
    private suspend fun scan(src: Source,budget: Int) {
        val gen = src.generation+1
        val uri=src.uri.toUri()
        val queue=ArrayDeque<String>()
        val visited=hashSetOf<String>()
        val folders=linkedMapOf<String,String>()
        val buffer=mutableListOf<Media>()
        queue.add(DocumentsContract.getTreeDocumentId(uri))
        var count=0
        var partial=false
        repo.mutate { lib -> lib.replace(src.copy(status=State.SCANNING,generation=gen,progress=0)) }
        val signal=CancellationSignal()
        // A child receives cancellation while the parent is still waiting on a provider query.
        val token=Job(currentCoroutineContext().job)
        token.invokeOnCompletion { if (it!=null) signal.cancel() }
        try {
            while (queue.isNotEmpty() && !partial) {
                currentCoroutineContext().ensureActive()
                val parent=queue.removeFirst()
                if (!visited.add(parent)) continue
                val path=DocumentsContract.buildChildDocumentsUriUsingTree(uri,parent)
                val cursor = cr.query(path,columns,null,null,null,signal) ?: error("inaccessible")
                cursor.use { c ->
                    if (c.extras.getBoolean(DocumentsContract.EXTRA_LOADING,false)) partial=true
                    while(c.moveToNext()) {
                        currentCoroutineContext().ensureActive()
                        val doc=c.getString(0) ?: continue
                        val name=c.getString(1) ?: doc.substringAfterLast('/')
                        if (!src.hidden && name.startsWith('.')) continue
                        val mime=c.getString(2)
                        if (mime==Doc.MIME_TYPE_DIR) {
                            if (folders.size<500) folders[doc]=name
                            if (src.recursive && doc !in src.blockedFolders) queue.addLast(doc)
                            continue
                        }
                        val kind=typeOf(mime,name) ?: continue
                        if (count>=budget) { partial=true; break }
                        val file=DocumentsContract.buildDocumentUriUsingTree(uri,doc)
                        buffer.add(Media("saf:${uri.authority}:$doc",file.toString(),name,kind,mime.orEmpty(),
                            if(c.isNull(3)) 0 else c.getLong(3),if(c.isNull(4)) 0 else c.getLong(4),
                            System.currentTimeMillis()+count))
                        count++
                        if (buffer.size>=200) {
                            repo.publishScan(src.id,gen,buffer.toList(),false,folders,count)
                            buffer.clear()
                            yield()
                        }
                    }
                }
            }
            repo.publishScan(src.id,gen,buffer,!partial,folders,count)
            repo.mutate { lib ->
                val now=lib.sources.find { it.id==src.id && it.generation==gen } ?: return@mutate lib
                val result=if (partial) lib.replace(now.copy(status=State.PARTIAL)) else lib
                val p=lib.draft
                if (p.selected.isBlank() && repo.state.album(p.album)?.sourceIds?.contains(src.id)==true) {
                    val key=repo.state.eligible(p).firstOrNull()?.key
                    if (key!=null) return@mutate result.copy(draft=p.copy(selected=key))
                }
                result
            }
        } catch(e:android.os.OperationCanceledException) {
            throw CancellationException("Folder scan canceled",e)
        } finally { token.complete() }
    }

    suspend fun detach(albumId: String, id: String, deleteCopy: Boolean = false) {
        jobs[id]?.cancelAndJoin()
        val src=repo.state.source(id) ?: return
        val file=repo.state.files[id]?.firstOrNull()
        repo.transact { w ->
            val album=w.album(albumId) ?: return@transact w
            val lib=w.lib.replace(album.copy(sourceIds=album.sourceIds-id))
            if (lib.albums.any { id in it.sourceIds } || (src.kind==Origin.COPY && !deleteCopy))
                w.copy(lib=lib)
            else w.copy(lib=lib.copy(sources=lib.sources.filterNot { it.id==id }),files=w.files-id)
        }
        if(repo.state.source(id)==null) {
            observers.remove(id)?.let { runCatching { cr.unregisterContentObserver(it) } }
            if(src.kind==Origin.COPY && deleteCopy && file!=null) media.file(file).delete()
            releaseUnused()
        }
    }
    suspend fun releaseUnused() {
        val w=repo.read()
        for (grant in cr.persistedUriPermissions) {
            val root=grant.uri.toString()
            val needed=w.lib.sources.any { it.uri==root || it.uri.startsWith("$root/") }
            if (!needed) runCatching { cr.releasePersistableUriPermission(grant.uri,Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }
}

internal fun Library.relink(old: String,new: String,linked: Set<String>,retained:Boolean): Library {
    fun swap(s: String) = if (s==old) new else s
    fun Plan.fix() = if (album !in linked) this else copy(selected=swap(selected),edits=edits.mapKeys { swap(it.key) })
    val nextFavorites = if(old in favorites) favorites + new else favorites
    val nextTags = tags[old]?.let { tags + (new to it) } ?: tags
    return copy(
        draft=draft.fix(),
        favorites=if (retained) nextFavorites else nextFavorites-old,
        tags=if (retained) nextTags else nextTags-old,
        albums=albums.map { a -> if(a.id !in linked) a else a.copy(only=a.only?.map(::swap)?.toSet(),
            excluded=a.excluded.map(::swap).toSet(), manualOrder=a.manualOrder.map(::swap).distinct()) },
        undo=undo.map { it.fix() },
        profiles=profiles.map { it.copy(plan=it.plan.fix()) },
        applied=applied.map { a ->
            val deck=if(effective(a).album !in linked) a.deck else a.deck.copy(
                history=a.deck.history.map(::swap),seen=a.deck.seen.map(::swap).toSet(),
                bag=a.deck.bag.map(::swap).distinct())
            a.copy(plan=a.plan.fix(),deck=deck)
        }
    )
}

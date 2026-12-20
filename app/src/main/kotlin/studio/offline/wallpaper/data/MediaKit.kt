package studio.offline.wallpaper.data

import android.content.Context
import android.graphics.*
import android.media.*
import android.net.Uri
import androidx.core.net.toUri
import android.util.LruCache
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import studio.offline.wallpaper.domain.*
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlin.math.*

data class Info(
    val width: Int = 0, val height: Int = 0, val duration: Long = 0,
    val tracks: Int = 0, val fps: Float = 0f, val codec: String = "", val bitrate: Int = 0,
    val issue: Issue = Issue.NONE, val device: String = ""
) {
    val motion get() = issue == Issue.NONE || issue == Issue.AUDIO
    val sound get() = tracks > 0 && issue != Issue.AUDIO
    val shape get() = when {
        width==0 || height==0 -> Shape.ALL
        width==height -> Shape.SQUARE
        width>height -> Shape.LANDSCAPE
        else -> Shape.PORTRAIT
    }
}
private const val MIB=1024*1024
class MediaKit(private val ctx: Context, private val prefs: () -> Prefs) {
    val decoder = Mutex()
    val imports=File(ctx.filesDir,"imports").apply { mkdirs() }
    private val disk=File(ctx.cacheDir,"posters").apply { mkdirs() }
    private val recovery=File(ctx.noBackupFilesDir,"recovery").apply { mkdirs() }
    private val heap=Runtime.getRuntime().maxMemory()
    private val thumb=object : LruCache<String,Bitmap>(min(16L*MIB,heap/16).toInt()) {
        override fun sizeOf(key:String, value:Bitmap)=value.allocationByteCount
    }
    private val details=LruCache<String,Info>(700)
    private val work=Dispatchers.IO.limitedParallelism(2)
    private val display=Dispatchers.IO.limitedParallelism(1)
    private val diskLock=Any()
    private var writeCount=0
    private val maxPixels=(min(48L*MIB,heap/4) / 4).toInt()
    fun size(w:Int,h:Int,frames:Int=3): Pair<Int,Int> {
        val scale=sqrt(maxPixels.toFloat()/frames/(w.toLong()*h).coerceAtLeast(1)).coerceAtMost(1f)
        return max(1,(w*scale).toInt()) to max(1,(h*scale).toInt())
    }
    fun file(m:Media): File {
        require(m.uri.startsWith("import:"))
        val name=m.uri.removePrefix("import:")
        require(Regex("[0-9a-f-]{36}(\\.part)?").matches(name))
        return File(imports,name)
    }
    fun uri(m:Media):Uri = if (m.uri.startsWith("import:")) Uri.fromFile(file(m))
        else m.uri.toUri().also { require(it.scheme=="content" && !it.authority.isNullOrBlank()) }

    /** Cached posters and metadata alone cannot prove a selected video is still available. */
    suspend fun readable(m:Media):Boolean = withContext(work) {
        if (m.art!=null) return@withContext true
        runCatching {
            if(m.uri.startsWith("import:")) file(m).let { it.isFile && it.canRead() && it.length()>0 }
            else ctx.contentResolver.openAssetFileDescriptor(uri(m),"r")?.use { it.length!=0L } == true
        }.getOrDefault(false)
    }
    private fun source(m:Media) = if (m.uri.startsWith("import:")) ImageDecoder.createSource(file(m))
        else ImageDecoder.createSource(ctx.contentResolver,uri(m))

    private fun detectVideo(m:Media,energy:Energy):Info {
        val extractor=MediaExtractor()
        try {
            extractor.setDataSource(ctx,uri(m),null)
            val tracks=List(extractor.trackCount) { extractor.getTrackFormat(it) }
            val f=tracks.firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/")==true }
                ?: return Info(issue=Issue.CORRUPT)
            fun int(key:String)=runCatching { f.getInteger(key) }.getOrDefault(0)
            val rotation=int(MediaFormat.KEY_ROTATION)
            val width=int(MediaFormat.KEY_WIDTH)
            val height=int(MediaFormat.KEY_HEIGHT)
            val duration=runCatching { f.getLong(MediaFormat.KEY_DURATION)/1000 }.getOrElse {
                val r=MediaMetadataRetriever()
                try { r.setDataSource(ctx,uri(m)); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0 }
                finally { r.release() }
            }
            val mime=f.getString(MediaFormat.KEY_MIME).orEmpty()
            val fps=runCatching { f.getFloat(MediaFormat.KEY_FRAME_RATE) }.getOrDefault(int(MediaFormat.KEY_FRAME_RATE).toFloat())
            val codecs=MediaCodecList(MediaCodecList.REGULAR_CODECS)
            val videoCodec=codecs.codecInfos.firstOrNull { info ->
                !info.isEncoder && info.isHardwareAccelerated && !info.isSoftwareOnly &&
                    info.supportedTypes.any { it.equals(mime,true) } &&
                    runCatching { info.getCapabilitiesForType(mime).isFormatSupported(f) }.getOrDefault(false)
            }
            val audio=tracks.filter { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/")==true }
            val err=when {
                extractor.drmInitData!=null || extractor.psshInfo?.isNotEmpty()==true -> Issue.PROTECTED
                width<=0 || height<=0 || duration<=0 -> Issue.CORRUPT
                int(MediaFormat.KEY_COLOR_TRANSFER) in setOf(MediaFormat.COLOR_TRANSFER_ST2084,MediaFormat.COLOR_TRANSFER_HLG) -> Issue.HDR
                !videoBudget(width,height,fps,energy) -> Issue.TOO_LARGE
                videoCodec==null -> Issue.NO_HARDWARE
                audio.isNotEmpty() && audio.none { runCatching { codecs.findDecoderForFormat(it)!=null }.getOrDefault(false) } -> Issue.AUDIO
                else -> Issue.NONE
            }
            val turn=rotation%180!=0
            return Info(if(turn) height else width,if(turn) width else height,duration,audio.size,fps,
                mime,int(MediaFormat.KEY_BIT_RATE),err,videoCodec?.name.orEmpty())
        } finally { extractor.release() }
    }
    suspend fun inspect(m:Media, energy:Energy=prefs().energy):Info = withContext(work) {
        val tag="${m.revision}|$energy"
        details.get(tag)?.let { return@withContext it }
        val result=try {
            when (m.kind) {
                Kind.ART -> Info(1080,2160)
                Kind.VIDEO -> detectVideo(m,energy)
                Kind.IMAGE -> {
                    var info=Info(issue=Issue.CORRUPT)
                    ImageDecoder.decodeBitmap(source(m)) { d,i,_ ->
                        info=Info(i.size.width,i.size.height,codec=i.mimeType,issue=if(i.isAnimated) Issue.ANIMATED else Issue.NONE)
                        d.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
                        d.setTargetSize(1,1)
                    }.recycle()
                    info
                }
            }
        } catch (e:SecurityException) { Info(issue=Issue.MISSING) }
        catch (e:java.io.FileNotFoundException) { Info(issue=Issue.MISSING) }
        catch (e:OutOfMemoryError) { Info(issue=Issue.TOO_LARGE) }
        catch (e:Exception) { Info(issue=Issue.CORRUPT) }
        if (result.issue !in setOf(Issue.MISSING,Issue.CORRUPT)) details.put(tag,result)
        result
    }
    private fun scale(sw:Int,sh:Int,w:Int,h:Int,cap:Int):Pair<Int,Int> {
        val cover=max(w.toFloat()/sw,h.toFloat()/sh)
        val clamp=sqrt(cap.toDouble()/(sw.toDouble()*sh)).toFloat()
        val factor=minOf(1f,cover,clamp,4096f/max(sw,sh))
        return max(1,(sw*factor).roundToInt()) to max(1,(sh*factor).roundToInt())
    }
    private fun decode(m: Media,w:Int,h:Int,at:Long,cap:Int):Bitmap? {
        if (m.art!=null) return Artwork.draw(m.art,w,h)
        if (!m.video) return ImageDecoder.decodeBitmap(source(m)) { d,i,_ ->
            val (x,y)=scale(i.size.width,i.size.height,w,h,cap)
            d.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
            d.setTargetSize(x,y)
            d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            d.setOnPartialImageListener { false }
        }
        if (!decoder.tryLock()) return null
        try {
            val r=MediaMetadataRetriever()
            try {
                r.setDataSource(ctx,uri(m))
                val iw=r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: return null
                val ih=r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: return null
                val (dw,dh)=scale(iw,ih,w,h,cap)
                return r.getScaledFrameAtTime(at.coerceAtLeast(0)*1000,
                    if (at==0L) MediaMetadataRetriever.OPTION_CLOSEST_SYNC else MediaMetadataRetriever.OPTION_CLOSEST,dw,dh)
            } finally { r.release() }
        } finally { decoder.unlock() }
    }
    private fun digest(k:String)=MessageDigest.getInstance("SHA-256").digest(k.encodeToByteArray())
        .take(18).joinToString("") { "%02x".format(it) }

    suspend fun bitmap(m:Media,width:Int,height:Int,posterMs:Long=0,small:Boolean=false):Bitmap? =
        // Serialize poster extraction across visible thumbnails and full-screen previews. A second
        // thumbnail should queue behind the first instead of losing the single decoder lease.
        withContext(if(small && !m.video) work else display) {
            val (w,h)=size(width,height,if (small) 16 else 3)
            val at=if (m.video) posterMs else 0L
            val id="${m.revision}|$w|$h|$at"
            if(small) thumb.get(id)?.let { return@withContext it }
            val cache=if((small || m.video) && m.art==null) File(disk,digest(id)+".jpg") else null
            val cap=if(small) min(245760,maxPixels/16) else maxPixels/3
            val b=try {
                val cached = if(cache?.isFile==true) synchronized(diskLock) {
                    cache.setLastModified(System.currentTimeMillis())
                    BitmapFactory.decodeFile(cache.absolutePath)
                } else null
                cached ?: decode(m,w,h,at,cap)?.also {
                    if(cache!=null && !it.hasAlpha()) storeJpeg(cache,it)
                }
            } catch(e:OutOfMemoryError) {
                trim()
                try { decode(m,max(1,w/2),max(1,h/2),at,cap/4) } catch (_:OutOfMemoryError) { null } catch(_:Exception) { null }
            } catch(e:Exception) { null }
            if(small && b!=null) thumb.put(id,b)
            b
        }
    /** Studio can resume before Android finishes hiding the live wallpaper.
     * Use a cached frame immediately. On contention wait for the shared decoder
     * once, without polling, opening a second player or delaying native writes.
     */
    suspend fun picture(m: Media, large: Boolean, edit: Edit): Bitmap? {
        suspend fun load() = if (large) prepared(m, 720, 1160, edit)
            else bitmap(m, 264, 362, edit.posterMs, true)
        val first = load()
        if (first != null || !m.video) return first
        currentCoroutineContext().ensureActive()
        val ready = withTimeoutOrNull(2500L) { decoder.withLock { true } } ?: false
        return if (ready) load() else null
    }

    suspend fun prepared(m:Media,w:Int,h:Int,edit:Edit):Bitmap? {
        val (outW,outH)=size(w,h)
        val placement=edit.place(outW,outH)
        val swap=placement.quarterTurns%2!=0
        val b=bitmap(m,if(swap)outH else outW,if(swap)outW else outH,edit.posterMs) ?: return null
        return withContext(display) {
            try { place(b,outW,outH,placement) }
            catch (_:OutOfMemoryError) {
                trim()
                try { place(b,max(1,outW/2),max(1,outH/2),placement) } catch (_:OutOfMemoryError) { null }
            } finally { b.recycle() }
        }
    }
    private fun storeJpeg(file:File,b:Bitmap) = synchronized(diskLock) {
        runCatching {
            val tmp=File(file.parentFile,file.name+".part")
            try {
                FileOutputStream(tmp).use { check(b.compress(Bitmap.CompressFormat.JPEG,88,it)) }
                check(tmp.renameTo(file))
            } finally { tmp.delete() }
            if (++writeCount%5==1 || file.parentFile==recovery) enforceLimit()
        }
        Unit
    }
    fun saveFallback(id:String,bitmap:Bitmap) {
        val w=min(900,bitmap.width)
        val b=Bitmap.createScaledBitmap(bitmap,w,max(1,bitmap.height*w/bitmap.width),true)
        try { storeJpeg(File(recovery,digest(id)+".jpg"),b) } finally { if (b !== bitmap) b.recycle() }
    }
    fun fallback(id:String):Bitmap? = synchronized(diskLock) {
        File(recovery,digest(id)+".jpg").takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) }
    }
    fun enforceLimit()=synchronized(diskLock) {
        listOf(disk to prefs().cacheMiB.coerceIn(32,512), recovery to 8).forEach { (dir,limit) ->
            var used=0L
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.forEach {
                if (it.length()+used>limit.toLong()*MIB) it.delete() else used+=it.length()
            }
        }
    }
    fun bytes()=synchronized(diskLock) { disk.listFiles()?.sumOf { it.length() } ?: 0L }
    fun trim() { thumb.evictAll();details.evictAll() }
    fun clear()=synchronized(diskLock) {
        trim();disk.listFiles()?.forEach { it.delete() };Unit
    }
}

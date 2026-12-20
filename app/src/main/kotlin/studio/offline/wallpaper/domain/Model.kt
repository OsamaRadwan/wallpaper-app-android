package studio.offline.wallpaper.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

val wire = Json { ignoreUnknownKeys = true; encodeDefaults = true }
fun newId(): String = UUID.randomUUID().toString()

enum class Target(val mask: Int) { HOME(1), LOCK(2), BOTH(3);
    fun includes(other: Target) = (mask and other.mask) == other.mask
    companion object { fun of(mask: Int) = entries.firstOrNull { it.mask == mask } }
}
enum class Kind { IMAGE, VIDEO, ART }
enum class Origin { TREE, FILE, COPY, BUILT_IN }
enum class State { READY, SCANNING, PARTIAL, MISSING, BAD, TRANSIENT }
enum class Mode { FIXED, ORDERED, SHUFFLE, MANUAL;
    val timed get() = this == ORDERED || this == SHUFFLE
}
enum class Policy { IMAGES, MIXED, POSTERS, VIDEOS }
enum class Sort { NAME, MODIFIED, ADDED, CUSTOM }
enum class Renderer { NATIVE, LIVE }
enum class Fit { FILL, FIT }
enum class Energy { ECO, BALANCED, CUSTOM }
enum class Shape { ALL, PORTRAIT, LANDSCAPE, SQUARE }
enum class Motif { RIDGES, COVE, DUNES, NIGHT, FOREST, ORBIT, COLOR }
enum class Status { APPLIED, UNVERIFIED, REPLACED, REPAIR, WAITING, FAILED }
enum class Issue { NONE, CORRUPT, MISSING, POWER, TOO_LARGE, HDR, NO_HARDWARE, FORMAT, PROTECTED, ANIMATED, AUDIO }
enum class Tab { STUDIO, LIBRARY, AUTOMATION, SETTINGS }

@Serializable
data class Art(val motif: Motif, val top: Int = 0xff183c37.toInt(), val bottom: Int = top)

@Serializable
data class Media(
    val key: String,
    val uri: String,
    val name: String,
    val kind: Kind,
    val mime: String = "",
    val size: Long = 0,
    val modified: Long = 0,
    val added: Long = 0,
    val art: Art? = null,
    val issue: Issue = Issue.NONE
) {
    val video get() = kind == Kind.VIDEO
    val ok get() = issue != Issue.MISSING && issue != Issue.CORRUPT && issue != Issue.PROTECTED
    val revision get() = "$key|$modified|$size|$art"
}

@Serializable
data class Source(
    val id: String = newId(),
    val kind: Origin,
    val uri: String,
    val title: String,
    val enabled: Boolean = true,
    val recursive: Boolean = false,
    val hidden: Boolean = false,
    val policy: Policy = Policy.MIXED,
    val blockedFolders: Set<String> = emptySet(),
    val status: State = State.READY,
    val refreshed: Long = 0,
    val generation: Long = 0,
    val progress: Int = 0,
    val folders: Map<String, String> = emptyMap(),
    // Backups contain references only. Never open them until the user selects the source again.
    val needsPicker: Boolean = false,
    val referenceKey: String? = null
)

@Serializable
data class Album(
    val id: String = newId(),
    val name: String,
    val sourceIds: List<String> = emptyList(),
    val enabled: Boolean = true,
    val excluded: Set<String> = emptySet(),
    val only: Set<String>? = null,
    val manualOrder: List<String> = emptyList()
)

@Serializable
data class Placement(
    val fit: Fit = Fit.FILL,
    val x: Float = .5f,
    val y: Float = .5f,
    val zoom: Float = 1f,
    val quarterTurns: Int = 0,
    val mirror: Boolean = false,
    val flip: Boolean = false,
    val background: Int = 0xff162522.toInt(),
    val dim: Float = 0f,
    val gray: Boolean = false,
    val warmth: Float = 0f
)

@Serializable
data class Edit(
    val portrait: Placement = Placement(),
    val landscape: Placement? = null,
    val startMs: Long = 0,
    val endMs: Long? = null,
    val posterMs: Long = 0,
    val hold: Boolean = false,
    val mute: Boolean = false,
    val gain: Int? = null,
    val durationSec: Int? = null,
    val audioTrack: Int = 0
) {
    fun place(w: Int, h: Int) = if (w > h) landscape ?: portrait else portrait
}

@Serializable
data class Plan(
    val album: String = "starter",
    val selected: String = "art:RIDGES",
    val target: Target = Target.HOME,
    val mode: Mode = Mode.FIXED,
    val policy: Policy = Policy.MIXED,
    val sort: Sort = Sort.ADDED,
    val favoritesOnly: Boolean = false,
    val intervalSec: Int = 900,
    val visibleOnly: Boolean = false,
    val finishSegment: Boolean = false,
    val resumePosition: Boolean = false,
    val asPoster: Boolean = false,
    val defaults: Edit = Edit(),
    val edits: Map<String, Edit> = emptyMap(),
    val volume: Int? = null,
    val fallback: Int = 0xff183c37.toInt()
) {
    fun edit(key: String) = edits[key] ?: defaults
    fun route(current: Media?): Renderer = when {
        asPoster -> Renderer.NATIVE
        mode == Mode.FIXED -> if (current?.video == true) Renderer.LIVE else Renderer.NATIVE
        policy == Policy.MIXED || policy == Policy.VIDEOS -> Renderer.LIVE
        mode.timed && intervalSec < 900 -> Renderer.LIVE
        else -> Renderer.NATIVE
    }
    fun interval(key: String, renderer: Renderer): Long =
        (edit(key).durationSec ?: intervalSec).coerceIn(if (renderer == Renderer.NATIVE) 900 else 30, 604800) * 1000L
}

@Serializable
data class Period(
    val start: Int = 1320,
    val end: Int = 420,
    val days: Set<Int> = (1..7).toSet()
)
@Serializable
data class Profile(
    val id: String = newId(),
    val name: String,
    val plan: Plan,
    val window: Period? = null,
    val priority: Int = 0,
    val created: Long = System.currentTimeMillis(),
    val scheduleEnabled: Boolean = true
)

@Serializable
data class Prefs(
    val energy: Energy = Energy.BALANCED,
    val protectBattery: Boolean = true,
    val threshold: Int = 20,
    val chargingOnly: Boolean = false,
    val quiet: Period? = null,
    val headphonesOnly: Boolean = false,
    val volume: Int = 25,
    val soundWanted: Boolean = false,
    val cacheMiB: Int = 128,
    val language: String = "",
    val grid: Boolean = true,
    val refreshDaily: Boolean = false,
    val reduceMotion: Boolean = false,
    // Older installations have only ever opted in to Home.
    val soundScreens: Target = Target.HOME,
    val lockTile: Boolean = false,
    // Only the specific live wallpaper the user chose may play automatically.
    val wakeSoundFor: String? = null,
    val wakePaused: Boolean = false
)

@Serializable
data class Applied(
    val id: String = newId(),
    val plan: Plan,
    val renderer: Renderer,
    val deck: Deck,
    val homeId: Int = -1,
    val lockId: Int = -1,
    val status: Status = Status.APPLIED,
    val profileId: String? = null,
    val overrideUntil: Long? = null,
    val instanceId: String = id,
    val revision: Long = 0,
    val needsReview: Boolean = false
) {
    val running get() = status == Status.APPLIED || status == Status.UNVERIFIED
}

@Serializable
data class LinkNotice(val assignmentId: String, val previousLock: Plan? = null)

@Serializable
data class Library(
    val albums: List<Album> = listOf(Album("starter", "Landscapes", listOf("local-art")), Album("personal", "My collection")),
    val sources: List<Source> = listOf(Source("local-art", Origin.BUILT_IN, "", "Studio")),
    val favorites: Set<String> = emptySet(),
    val tags: Map<String, String> = emptyMap(),
    val draft: Plan = Plan(),
    val profiles: List<Profile> = emptyList(),
    val applied: List<Applied> = emptyList(),
    val undo: List<Plan> = emptyList(),
    val linkNotice: LinkNotice? = null,
    val pendingLock: LockSetup? = null
) {
    fun replace(source: Source) = copy(sources = sources.map { if (it.id == source.id) source else it })
    fun replace(album: Album) = copy(albums = albums.map { if (it.id == album.id) album else it })
    fun replace(active: Applied): Library {
        val old = applied.firstOrNull { it.id == active.id } ?: return this
        val nextKey = active.deck.current
        val following = old.profileId == null && active.profileId == null && old.plan == active.plan &&
            draft.selected == old.deck.current && draft == old.plan.copy(selected = draft.selected)
        return copy(
            applied = applied.map { if (it.id == active.id) active else it },
            draft = if (following && nextKey != null) draft.copy(selected = nextKey) else draft
        )
    }
    fun effective(a: Applied) = profiles.firstOrNull { it.id == a.profileId }?.plan?.copy(target = a.plan.target) ?: a.plan
}

val starterItems = Motif.entries.filterNot { it == Motif.COLOR }.mapIndexed { i, motif ->
    Media("art:$motif", "", listOf("Sunlit peaks", "Tidal blue", "Amber dunes", "Nightfall", "Pine mist", "Eclipse")[i],
        Kind.ART, added = i.toLong(), art = Art(motif))
}

data class World(
    val lib: Library = Library(),
    val files: Map<String, List<Media>> = mapOf("local-art" to starterItems),
    val loaded: Boolean = false
) {
    fun album(id: String) = lib.albums.firstOrNull { it.id == id }
    fun source(id: String) = lib.sources.firstOrNull { it.id == id }
    fun resolve(id: String, all: Boolean = false): List<Media> {
        val album = album(id) ?: return emptyList()
        if (!album.enabled && !all) return emptyList()
        val sources = lib.sources.associateBy { it.id }
        val unique = linkedMapOf<String, Media>()
        for (src in album.sourceIds) {
            val source = sources[src] ?: continue
            if (!all && (source.needsPicker || !source.enabled || source.status in setOf(State.MISSING, State.BAD, State.TRANSIENT))) continue
            for (m in files[src].orEmpty()) {
                if (!all && (!m.ok || !source.policy.accepts(m) || m.key in album.excluded)) continue
                if (album.only?.contains(m.key) == false) continue
                val old = unique[m.key]
                if (old == null || !old.ok && m.ok) unique[m.key] = m
            }
        }
        return unique.values.toList()
    }
    fun eligible(p: Plan): List<Media> {
        val order = if (p.sort == Sort.CUSTOM) album(p.album)?.manualOrder?.withIndex()
            ?.associate { it.value to it.index }.orEmpty() else emptyMap()
        val cmp = when (p.sort) {
            Sort.NAME -> compareBy<Media> { it.name.lowercase() }
            Sort.MODIFIED -> compareByDescending { it.modified }
            Sort.ADDED -> compareBy { it.added }
            Sort.CUSTOM -> compareBy { order[it.key] ?: Int.MAX_VALUE }
        }
        return resolve(p.album).filter { (p.mode == Mode.FIXED || p.policy.accepts(it)) &&
            (!p.favoritesOnly || it.key in lib.favorites) }.sortedWith(cmp.thenBy { it.key })
    }
    fun selected(p: Plan = lib.draft) = eligible(p).firstOrNull { it.key == p.selected }
}
fun Policy.accepts(m: Media) = when (this) {
    Policy.IMAGES -> !m.video
    Policy.VIDEOS -> m.video
    else -> true
}

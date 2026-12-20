package studio.offline.wallpaper.domain

import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.ZonedDateTime
import kotlin.random.Random

data class Now(val wall: Long, val elapsed: Long, val boot: Int)
enum class Action { NEXT, PREVIOUS, PAUSE, RESUME, PIN, UNPIN, TOGGLE_VIDEO, AUTO, REPAIR }

@Serializable
data class Deck(
    val history: List<String> = emptyList(),
    val cursor: Int = -1,
    val cycle: Long = 0,
    val seen: Set<String> = emptySet(),
    val bag: List<String> = emptyList(),
    val paused: Boolean = false,
    val videoPaused: Boolean = false,
    // null = unpinned. Zero denotes a pin without an expiry.
    val pinUntil: Long? = null,
    val dueWall: Long = 0,
    val dueElapsed: Long = 0,
    val boot: Int = -1,
    val savedRemaining: Long? = null
) {
    val current get() = history.getOrNull(cursor)
    val browsing get() = cursor >= 0 && cursor < history.lastIndex
    fun pinned(now: Now) = pinUntil == 0L || (pinUntil ?: 0L) > now.wall
    fun canAdvance(p: Plan, now: Now) = p.mode.timed && !paused && !browsing && !pinned(now)
    fun remaining(now: Now, interval: Long): Long {
        val value = savedRemaining ?: if (boot == now.boot && boot >= 0) dueElapsed - now.elapsed else dueWall - now.wall
        return value.coerceIn(0, interval)
    }
    fun reset(now: Now, interval: Long) = copy(dueElapsed = now.elapsed + interval,
        dueWall = now.wall + interval, boot = now.boot, savedRemaining = null)
    fun hide(now: Now, interval: Long) = copy(savedRemaining = remaining(now, interval))
    fun show(now: Now, interval: Long): Deck {
        if (savedRemaining == null && boot == now.boot && boot >= 0) return this
        return reset(now, remaining(now, interval))
    }

    private fun append(key: String): Deck {
        if (key == current) return this
        val h = (history + key).takeLast(100)
        return copy(history = h, cursor = h.lastIndex, seen = seen + key, bag = bag - key)
    }

    /** Produces a candidate only. Persist it after the corresponding frame or native write succeeds. */
    fun move(action: Action, keys: List<String>, p: Plan, now: Now, renderer: Renderer,
             until: Long = 0, random: Random = Random.Default): Deck {
        fun Deck.renew() = reset(now, p.interval(current.orEmpty(), renderer))
        val available = keys.toCollection(linkedSetOf())
        val d = if (pinned(now)) this else copy(pinUntil = null)
        when (action) {
            Action.PAUSE -> return d.copy(paused = true)
            Action.RESUME -> return d.copy(paused = false, cursor = history.lastIndex).renew()
            Action.TOGGLE_VIDEO -> return d.copy(videoPaused = !videoPaused)
            Action.PIN -> return d.copy(pinUntil = until)
            Action.UNPIN -> return d.copy(pinUntil = null).renew()
            Action.AUTO -> if (!d.canAdvance(p, now) ||
                d.remaining(now, p.interval(current.orEmpty(), renderer)) > 0) return d
            else -> Unit
        }
        val nav = action == Action.PREVIOUS || action == Action.NEXT
        val base = if (nav || action == Action.REPAIR) d.copy(pinUntil = null) else d
        if (available.isEmpty()) return base
        if (action == Action.PREVIOUS || (action == Action.NEXT && browsing)) {
            val range = if (action == Action.PREVIOUS) (cursor - 1 downTo 0) else (cursor + 1..history.lastIndex)
            val i = range.firstOrNull { history[it] in available }
            if (i != null) return base.copy(cursor = i).renew()
            if (action == Action.PREVIOUS) return base
        }
        if (available.size == 1 && available.first() == current) return base.renew()
        if (p.mode != Mode.SHUFFLE) {
            val order = available.toList()
            val next = if (current == null && p.selected in available) p.selected
                else order[(order.indexOf(current) + 1) % order.size]
            return base.append(next).renew()
        }
        var rest = bag.filter { it in available && it !in seen }.distinct()
        val existing = rest.toHashSet()
        rest = rest + available.filter { it !in seen && it !in existing }.shuffled(random)
        var result = base
        if (rest.isEmpty()) {
            rest = available.shuffled(random)
            result = result.copy(cycle = cycle + 1, seen = emptySet())
        }
        if (rest.size > 1 && rest.first() == current) rest = rest.drop(1) + rest.first()
        return result.copy(bag = rest.drop(1)).append(rest.first()).renew()
    }

    companion object {
        fun start(key: String, keys: List<String>, p: Plan, now: Now, renderer: Renderer,
                  random: Random = Random.Default): Deck {
            val bag = if (p.mode == Mode.SHUFFLE) keys.distinct().filterNot { it == key }.shuffled(random) else emptyList()
            return Deck(history = listOf(key), cursor = 0, seen = setOf(key), bag = bag)
                .reset(now, p.interval(key, renderer))
        }
    }
}

fun Period.contains(at: ZonedDateTime): Boolean {
    val minutes = at.hour * 60 + at.minute
    val startDay = if (start >= end && minutes < end) at.minusDays(1) else at
    val active = if (start < end) minutes in start until end else minutes >= start || minutes < end
    return active && startDay.dayOfWeek.value in days
}

fun winner(profiles: List<Profile>, at: ZonedDateTime): Profile? = profiles.asSequence()
    .filter { it.scheduleEnabled && it.window?.contains(at) == true }
    .minWithOrNull(compareByDescending<Profile> { it.priority }.thenBy { it.created }.thenBy { it.id })

/** Only arm this callback while visible. Zone changes and DST overlaps are evaluated afresh. */
fun nextBoundary(windows: List<Period>, now: ZonedDateTime): Long? {
    if (windows.isEmpty()) return null
    var closest = Long.MAX_VALUE
    for (window in windows) for (n in -1..7) {
        val date = now.toLocalDate().plusDays(n.toLong())
        if (date.dayOfWeek.value !in window.days) continue
        val start = date.atStartOfDay().plusMinutes(window.start.toLong())
        val end = date.plusDays(if (window.start >= window.end) 1 else 0).atStartOfDay().plusMinutes(window.end.toLong())
        for (time in listOf(start, end)) {
            val point = time.atZone(now.zone)
            for (z in listOf(point.withEarlierOffsetAtOverlap(), point.withLaterOffsetAtOverlap())) {
                val delay = Duration.between(now, z).toMillis()
                if (delay > 0) closest = minOf(closest, delay)
            }
        }
    }
    now.zone.rules.nextTransition(now.toInstant())?.let {
        val delay = Duration.between(now.toInstant(), it.instant).toMillis()
        if (delay > 0) closest = minOf(closest, delay)
    }
    return closest.takeIf { it != Long.MAX_VALUE }
}

/**
 * Android can return null for Lock's component when it inherits the Home wallpaper.
 * Treat linkage as a shared assignment and warn if the request named only one screen.
 */
fun liveDestination(home: Boolean, lock: Boolean, homeId: Int, lockId: Int): Target? = when {
    home && (lock || lockId < 0 || homeId > 0 && homeId == lockId) -> Target.BOTH
    home -> Target.HOME
    lock -> Target.LOCK
    else -> null
}

/**
 * The system picker is for new assignments. A confirmed, unambiguous live engine
 * can receive new content without asking Android to set a wallpaper again.
 */
fun Library.liveCandidate(target: Target): Applied? =
    applied.singleOrNull { it.renderer == Renderer.LIVE && it.running }?.takeIf {
        it.status == Status.APPLIED && it.plan.target == target
    }

fun Applied.matchesLiveScreen(actual: Target?, home: Int, lock: Int): Boolean {
    if (renderer != Renderer.LIVE || status != Status.APPLIED || actual != plan.target) return false
    return when (plan.target) {
        Target.HOME -> home > 0 && home == homeId && lock > 0 && home != lock
        // A brand new Android launcher can report ID zero for its default Home image.
        Target.LOCK -> lock > 0 && lock == lockId && home >= 0 && home != lock
        Target.BOTH -> home > 0 && home == homeId && lockId == lock && (lock < 0 || lock == home)
    }
}

/** A component can temporarily disappear while Android rebinds a package after an update. */
fun Applied.sameWallpaperIds(home: Int, lock: Int): Boolean {
    val homeOk = !plan.target.includes(Target.HOME) || homeId > 0 && homeId == home
    val lockOk = !plan.target.includes(Target.LOCK) || lockId > 0 && lockId == lock ||
        (plan.target == Target.BOTH && lockId < 0 && lock < 0 && homeOk)
    return homeOk && lockOk
}

/** Restore only a stale status for the exact Android assignment. Never write wallpaper or start audio. */
fun Library.recoverLiveStatus(actual: Target?, home: Int, lock: Int): Library {
    val lost = applied.singleOrNull { it.renderer == Renderer.LIVE && it.plan.target == actual &&
        it.status == Status.REPLACED } ?: return this
    if (applied.any { it.running && (it.plan.target.mask and lost.plan.target.mask) != 0 }) return this
    val active = lost.copy(status = Status.APPLIED)
    return if (active.matchesLiveScreen(actual, home, lock)) replace(active) else this
}

/** Keep Android's per-instance identifier across a change of content or timing. */
fun Applied.withLiveContent(plan: Plan, keys: List<String>, now: Now): Applied {
    require(renderer == Renderer.LIVE && this.plan.target == plan.target && plan.selected in keys)
    val start = Deck.start(plan.selected, keys, plan, now, Renderer.LIVE)
    val timer = if (plan.visibleOnly) start.copy(savedRemaining = plan.interval(plan.selected, Renderer.LIVE)) else start
    return Applied(plan = plan, renderer = Renderer.LIVE, deck = timer, homeId = homeId, lockId = lockId,
        instanceId = instanceId, revision = revision + 1)
}

/**
 * Wallpaper & style redirects through other activities, so its result code cannot
 * tell us which destination was chosen. Keep the draft separate from active decks
 * across process death. Discard an abandoned request on return, reboot or expiry.
 */
@Serializable
data class LockSetup(val draft: Applied, val elapsed: Long, val boot: Int) {
    fun fresh(now: Now) = now.boot == boot && now.elapsed - elapsed in 0L..1_800_000L

    fun confirmed(actual: Target?, home: Int, lock: Int, now: Now): Applied? {
        if (!fresh(now) || draft.renderer != Renderer.LIVE || draft.plan.target != Target.LOCK ||
            draft.status != Status.WAITING || actual != Target.LOCK || home < 0 || home != draft.homeId ||
            lock <= 0 || lock == home || lock == draft.lockId) return null
        val plan = draft.plan
        val interval = plan.interval(plan.selected, Renderer.LIVE)
        val deck = draft.deck.reset(now, interval).copy(savedRemaining = if (plan.visibleOnly) interval else null)
        return draft.copy(deck = deck, lockId = lock, status = Status.APPLIED)
    }
}

fun World.previousLockStill(): Plan? {
    val previous = lib.applied.firstOrNull { it.renderer == Renderer.NATIVE &&
        it.running && it.plan.target.includes(Target.LOCK) } ?: return null
    val plan = lib.effective(previous)
    val item = eligible(plan).find { it.key == previous.deck.current } ?: return null
    return plan.copy(mode = Mode.FIXED, selected = item.key, target = Target.LOCK, asPoster = item.video)
}

fun World.commitAssignment(a: Applied, linked: Boolean = false): World {
    val notice = if (linked) LinkNotice(a.id, previousLockStill()) else null
    val next = lib.committed(a)
    // Recovering the Lock still is the last step of setting a Home video.
    // Keep that video in Studio instead of losing the user's original selection.
    val restoredHome = lib.linkNotice?.takeIf { it.previousLock == a.plan && a.renderer == Renderer.NATIVE }
        ?.let { link -> next.applied.firstOrNull { it.id == link.assignmentId &&
            it.plan.target == Target.HOME && it.renderer == Renderer.LIVE && it.running } }
    val draft = restoredHome?.let { it.plan.copy(selected = it.deck.current ?: it.plan.selected) } ?: a.plan
    return copy(lib = next.copy(draft = draft, linkNotice = notice, pendingLock = null))
}

fun Library.committed(a: Applied): Library {
    val target = a.plan.target
    val prior = applied.filter { (it.plan.target.mask and target.mask) != 0 }
    val kept = applied.mapNotNull {
        val rest = Target.of(it.plan.target.mask and target.mask.inv()) ?: return@mapNotNull null
        if (rest == it.plan.target) it else it.copy(plan = it.plan.copy(target = rest), revision = it.revision + 1)
    }
    return copy(applied = kept + a, undo = (undo + prior.map { it.plan }).takeLast(8))
}

/** A missing, inactive or unverified assignment must never keep a periodic job alive. */
fun Library.nativePeriod(id: String): Long? {
    val a = applied.firstOrNull { it.id == id } ?: return null
    if (a.renderer != Renderer.NATIVE || a.status != Status.APPLIED || a.needsReview) return null
    if (a.deck.paused || a.deck.browsing || a.deck.pinUntil == 0L) return null

    val p = effective(a)
    val scheduled = a.profileId != null || profiles.any {
        it.scheduleEnabled && it.window != null && it.plan.target == a.plan.target
    }
    if (!scheduled && !p.mode.timed) return null
    return if (scheduled || p.edits.isNotEmpty() || a.deck.pinUntil != null) 900L
        else p.intervalSec.toLong().coerceAtLeast(900L)
}

fun validate(edit: Edit, durationMs: Long): Boolean {
    if (durationMs <= 0 || edit.startMs < 0 || edit.posterMs !in 0 until durationMs) return false
    val end = edit.endMs ?: durationMs
    return edit.startMs < end && end <= durationMs
}

fun lowBattery(wasLow: Boolean, level: Int, limit: Int): Boolean =
    level in 0..(limit + if (wasLow) 5 else 0)

data class Gate(
    val interactive: Boolean, val displayOn: Boolean, val visible: Boolean, val surface: Boolean,
    val severe: Boolean = false, val saver: Boolean = false, val low: Boolean = false,
    val charging: Boolean = true, val memory: Boolean = false
) {
    val draw get() = interactive && displayOn && visible && surface
    fun motion(p: Prefs) = draw && !severe && !memory && !p.reduceMotion &&
        (!p.protectBattery || (!saver && !low)) && (!p.chargingOnly || charging)
}

fun videoBudget(width: Int, height: Int, fps: Float, preset: Energy): Boolean {
    val cap = if (preset == Energy.ECO) 1280 to 720 else 1920 to 1080
    return minOf(width, height) in 1..cap.second && maxOf(width, height) <= cap.first && fps <= 30.1f
}

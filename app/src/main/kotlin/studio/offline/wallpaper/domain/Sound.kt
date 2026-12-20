package studio.offline.wallpaper.domain

/** User consent is separate from the assignment. A shared video can have only one audible screen. */
fun Prefs.soundEnabled(screen: Target) = soundWanted && soundScreens.includes(screen)

fun Prefs.withSound(screen: Target, enabled: Boolean): Prefs {
    require(screen != Target.BOTH)
    val before = if (soundWanted) soundScreens.mask else 0
    val after = if (enabled) before or screen.mask else before and screen.mask.inv()
    val keepLock = (after and Target.LOCK.mask) != 0
    return copy(soundWanted = after != 0, soundScreens = Target.of(after) ?: Target.HOME,
        lockTile = lockTile && keepLock, wakeSoundFor = wakeSoundFor.takeIf { keepLock },
        wakePaused = keepLock && wakePaused)
}

fun Prefs.withoutSound() = copy(soundWanted = false, soundScreens = Target.HOME,
    lockTile = false, wakeSoundFor = null, wakePaused = false)

fun Prefs.withWakeSound(live: Applied, enabled: Boolean): Prefs {
    if (!enabled) return copy(wakeSoundFor = null, wakePaused = false)
    if (!live.supportsWakeSound()) return this
    return withSound(Target.LOCK, true).copy(wakeSoundFor = live.instanceId, wakePaused = false)
}

private fun Applied.supportsWakeSound() = instanceId.isNotBlank() && !needsReview &&
    soundDestinations(true)?.includes(Target.LOCK) == true

fun Prefs.wakeEnabled(live: Applied?) = live != null && soundEnabled(Target.LOCK) &&
    live.instanceId == wakeSoundFor && live.supportsWakeSound()

fun Prefs.canWake(live: Applied?, surface: SoundSurface, activeEngine: Boolean): Boolean =
    activeEngine && surface == SoundSurface.LOCK && !wakePaused && wakeEnabled(live) &&
        !reduceMotion && live?.deck?.videoPaused == false

/** Destination policy for one verified live assignment. Older phones support Home alone. */
fun Applied.soundDestinations(hasFlags: Boolean): Target? {
    if (renderer != Renderer.LIVE || !running) return null
    if (!hasFlags || status != Status.APPLIED) return Target.HOME.takeIf { plan.target == Target.HOME }
    return plan.target
}

enum class SoundSurface { NONE, HOME, LOCK, PREVIEW }

/**
 * Only used by a visible engine on the interactive display. Keyguard alone cannot
 * establish visibility and a shared wallpaper alone cannot identify the screen.
 */
fun wallpaperSurface(
    destinations: Target?, flags: Int, hasFlags: Boolean, keyguardShowing: Boolean, deviceLocked: Boolean
): SoundSurface {
    if (destinations == null) return SoundSurface.NONE
    val bound = if (hasFlags) Target.of(flags) ?: return SoundSurface.NONE else Target.HOME
    if (keyguardShowing) {
        return if (hasFlags && destinations.includes(Target.LOCK) && bound.includes(Target.LOCK))
            SoundSurface.LOCK else SoundSurface.NONE
    }
    if (deviceLocked || !destinations.includes(Target.HOME) || !bound.includes(Target.HOME))
        return SoundSurface.NONE
    return SoundSurface.HOME
}

fun audibleGain(p: Prefs, plan: Plan, edit: Edit, session: Boolean, focused: Boolean,
                surface: SoundSurface, privateRoute: Boolean, quiet: Boolean): Float {
    if (!session || !focused || edit.mute || quiet || p.headphonesOnly && !privateRoute) return 0f
    val allowed = when (surface) {
        SoundSurface.HOME -> plan.target.includes(Target.HOME) && p.soundEnabled(Target.HOME)
        SoundSurface.LOCK -> plan.target.includes(Target.LOCK) && p.soundEnabled(Target.LOCK)
        SoundSurface.PREVIEW -> true // Only the explicit in-app preview gesture can select PREVIEW.
        SoundSurface.NONE -> false
    }
    if (!allowed) return 0f
    return (edit.gain ?: plan.volume ?: p.volume).coerceIn(0, 100) / 100f
}

/** A tile never starts a draft, a stale assignment, a poster or a muted clip. */
fun World.lockSoundItem(prefs: Prefs): Pair<Applied, Media>? {
    if (!loaded || !prefs.lockTile || !prefs.soundEnabled(Target.LOCK) || prefs.reduceMotion) return null
    val live = lib.applied.singleOrNull { it.renderer == Renderer.LIVE && it.running } ?: return null
    if (live.soundDestinations(true)?.includes(Target.LOCK) != true ||
        live.deck.videoPaused || live.needsReview) return null
    val plan = lib.effective(live)
    if (plan.asPoster || plan.mode != Mode.FIXED && plan.policy == Policy.POSTERS) return null
    val item = eligible(plan).firstOrNull { it.key == live.deck.current && it.video } ?: return null
    val edit = plan.edit(item.key)
    if (edit.mute || (edit.gain ?: plan.volume ?: prefs.volume) <= 0) return null
    return live to item
}

/** Use time including sleep so a sleeping phone cannot extend an idle sound session. */
internal class SoundTimeout {
    private var since: Long? = null
    fun waitForPlayback(elapsed: Long) { if (since == null) since = elapsed }
    fun clear() { since = null }
    fun expired(elapsed: Long): Boolean = since?.let { elapsed - it !in 0L until LIMIT_MS } == true
    companion object { const val LIMIT_MS = 30_000L }
}

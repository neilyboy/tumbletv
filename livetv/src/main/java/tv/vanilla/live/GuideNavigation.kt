package tv.vanilla.live

/** Some remotes mark the repeated down event as long but report a short key-up duration. */
internal class PreviewBack {
    private var started: Long? = null
    private var marked = false
    private var handled = false
    val active get() = started != null
    fun down(time: Long, repeat: Int, longPress: Boolean) {
        if (repeat == 0) { reset(); started = time }
        if (started == time && longPress) marked = true
    }
    // Keep ownership until key-up so fullscreen never receives the tail of this press.
    fun takeHold(time: Long, now: Long, timeout: Int): Boolean {
        if (started != time || handled || (!marked && now - time < timeout)) return false
        handled = true
        return true
    }
    fun release(time: Long, end: Long, timeout: Int, cancelled: Boolean): Boolean? {
        val valid = !handled && !cancelled && started == time && end >= time
        val held = marked || end - time >= timeout
        reset()
        return if (valid) held else null
    }
    fun reset() { started = null; marked = false; handled = false }
}

internal fun guideJump(row: Int, direction: Int, count: Int, visible: Int): Int {
    if (count <= 0) return 0
    val step = when (direction) {
        -2 -> -maxOf(1, visible - 1)
        2 -> maxOf(1, visible - 1)
        else -> direction
    }
    return (row + step).coerceIn(0, count - 1)
}

internal fun guideFraction(p: Programme?, now: Long): Float? {
    if (p == null || now < p.start || now >= p.stop) return null
    return (now - p.start).toFloat() / (p.stop - p.start)
}

internal fun guideMinutesLeft(p: Programme?, now: Long): Long? {
    if (p == null || now < p.start || now >= p.stop) return null
    return (p.stop - now - 1L) / 60_000L + 1L
}

internal fun nextCountdown(p: Programme?, next: Programme, now: Long): String? {
    if (p == null || guideFraction(p, now) == null || next.start < p.stop || next.stop <= next.start) return null
    val minutes = (next.start - now - 1L) / 60_000L + 1
    return if (minutes in 1..99) "in $minutes min" else null
}

internal fun followingProgramme(list: List<Programme>, p: Programme?): Programme? {
    if (p == null) return null
    return list.asSequence().filter { it.start >= p.stop && it.stop > it.start && it.title.isNotBlank() }
        .minByOrNull { it.start }
}

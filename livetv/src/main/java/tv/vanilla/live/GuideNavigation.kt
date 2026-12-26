package tv.vanilla.live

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

internal fun followingProgramme(list: List<Programme>, p: Programme?): Programme? {
    if (p == null) return null
    return list.asSequence().filter { it.start >= p.stop && it.stop > it.start && it.title.isNotBlank() }
        .minByOrNull { it.start }
}

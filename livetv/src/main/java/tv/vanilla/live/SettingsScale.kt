package tv.vanilla.live

import kotlin.math.roundToInt

/** Moves an on-screen scale one grid line in [dir]. Values saved off the grid snap to it on the way. */
internal fun stepInt(value: Int, dir: Int, min: Int, max: Int, step: Int): Int {
    val v = value.coerceIn(min, max)
    val off = (v - min) % step
    return when {
        dir > 0 -> v - off + step
        dir < 0 -> if (off == 0) v - step else v - off
        else -> v
    }.coerceIn(min, max)
}

/** The next option in [dir], wrapping at both ends. */
internal fun stepChoice(index: Int, dir: Int, size: Int): Int =
    if (size <= 0) 0 else ((index.coerceIn(0, size - 1) + dir) % size + size) % size

/** How far along its track a scale sits, 0 to 1. */
internal fun scaleFraction(value: Int, min: Int, max: Int): Float =
    if (max <= min) 0f else ((value - min).toFloat() / (max - min)).coerceIn(0f, 1f)

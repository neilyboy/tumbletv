package tv.vanilla.live

import java.time.Instant
import java.time.ZoneId

internal const val GUIDE_STEP = 1_800_000L
internal fun guideSlot(ms: Long) = ms - ms % GUIDE_STEP

/** Use calendar days, not 24-hour jumps: a DST weekend can include a 23- or 25-hour day. */
internal fun guideDate(ms: Long, days: Int, hour: Int? = null, zone: ZoneId = ZoneId.systemDefault()): Long {
    val local = Instant.ofEpochMilli(guideSlot(ms)).atZone(zone).plusDays(days.toLong())
    return (if (hour == null) local else local.toLocalDate().atTime(hour, 0).atZone(zone)).toInstant().toEpochMilli()
}

internal fun guideBound(target: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
    guideSlot(target).coerceIn(guideDate(now, -7, 0, zone), guideDate(now, 2, 0, zone) - GUIDE_STEP)

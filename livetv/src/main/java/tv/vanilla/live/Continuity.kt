package tv.vanilla.live

/** A delayed watchdog retry is not a hard player error. Let a healthy
 * decoder keep its existing connection when both clocks have advanced. */
internal data class ProgressMark(val position: Long, val frames: Int?) {
    fun resumed(now: ProgressMark): Boolean =
        now.position > position && (frames == null || (now.frames != null && now.frames > frames))
}

internal class LiveCushion {
    private data class Pause(val at: Long, val extra: Int)
    @Volatile private var pause: Pause? = null
    fun interrupted(now: Long) {
        val p = pause
        val extra = if (p != null && now - p.at in 0L..90_000L)
            minOf(4_000, p.extra + 2_000) else 0
        pause = Pause(now, extra)
    }

    fun extra(live: Boolean, now: Long): Int {
        val p = pause ?: return 0
        // Don't wait forever for a short live window to fill.
        if (now - p.at !in 0L..10_000L) return 0
        return minOf(p.extra, if (live) 2_000 else 4_000)
    }
    fun reset() { pause = null }
}

internal class LiveAudioRecovery {
    private var retryAfter = 0L
    fun shouldReconnect(now: Long, error: Throwable? = null): Boolean {
        // Media3 corrects these audio jumps internally. The existing freeze
        // watchdog still recovers if playback actually stops progressing.
        var cause = error
        for (depth in 0..4) {
            val current = cause ?: break
            if (current.javaClass.simpleName == "UnexpectedDiscontinuityException") return false
            cause = current.cause
        }
        if (now < retryAfter) return false
        retryAfter = now + 15_000L
        return true
    }
    fun reset() { retryAfter = 0L }
}

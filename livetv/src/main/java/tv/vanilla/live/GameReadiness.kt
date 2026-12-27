package tv.vanilla.live

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** What the relay already knows about one source of a channel. ChanMesh collects this during normal viewing only. */
internal data class SourceReadiness(
    val playing: Boolean = false, val measured: Boolean = false, val watchedSeconds: Long = 0,
    val failures: Double = 0.0, val stalls: Int = 0, val verified: Boolean = true,
)

/**
 * Higher starts sooner. A broadcast another room is already watching needs no new provider
 * connection; after that a proven source wins, then the number of guide-checked backups.
 */
internal fun readinessScore(sources: List<SourceReadiness>): Int {
    if (sources.isEmpty()) return 0
    val usable = sources.filter { it.verified }
    if (usable.isEmpty()) return -200
    if (usable.any { it.playing }) return 1_000
    val best = usable.maxOf {
        (if (it.measured) 60 else 0) + minOf(it.watchedSeconds / 60, 40L).toInt() -
            (40 * minOf(it.failures, 3.0)).toInt() - 15 * minOf(it.stalls, 3)
    }
    return best + 8 * minOf(usable.size - 1, 5)
}

/**
 * Reorders only the broadcasts the player would have tried anyway (the first [limit] in guide
 * order), so a readier feed never displaces a better guide match. Ties keep guide order.
 */
internal fun orderByReadiness(candidates: List<GameStreamCandidate>, readiness: Map<String, Int>, limit: Int = 3): List<GameStreamCandidate> {
    val head = candidates.take(limit)
    if (head.none { it.channel.url in readiness }) return candidates
    return head.sortedByDescending { readiness[it.channel.url] ?: 0 } + candidates.drop(limit)
}

internal fun parseReadiness(json: String): List<SourceReadiness> {
    val rows = JSONArray(json)
    return (0 until rows.length()).map { i ->
        val r = rows.getJSONObject(i)
        SourceReadiness(
            r.optBoolean("Primary"), r.optBoolean("Measured"), r.optLong("WatchedSeconds"),
            if (r.has("Recent")) r.optDouble("Recent", 0.0) else r.optInt("Failures").toDouble(),
            r.optInt("Stalls"), r.optBoolean("Verified", true),
        )
    }
}

/** Short local questions to the household relay only: no provider is contacted and no stream is opened. */
internal suspend fun gameReadiness(
    candidates: List<GameStreamCandidate>, limit: Int = 3,
    fetch: (String) -> List<SourceReadiness> = { parseReadiness(httpGet(it, 900)) },
): Map<String, Int> = withContext(Dispatchers.IO) {
    coroutineScope {
        candidates.take(limit).mapNotNull { c -> c.channel.sourceRequest()?.let { c.channel.url to it.infoUrl } }
            .distinctBy { it.first }
            .map { (url, info) -> async { runCatching { url to readinessScore(fetch(info)) }.getOrNull() } }
            .awaitAll().filterNotNull().toMap()
    }
}

package tv.vanilla.live

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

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
    return head.sortedWith(compareBy<GameStreamCandidate> { otherLanguageFeed(it.channel) && it.score < 140 }
        .thenByDescending { readiness[it.channel.url] ?: 0 }) + candidates.drop(limit)
}

internal fun parseReadiness(json: String): List<SourceReadiness> {
    val rows = JSONArray(json)
    require(rows.length() <= 512)
    return (0 until rows.length()).map { i ->
        val r = rows.getJSONObject(i)
        fun flag(key: String) = r.get(key) as Boolean
        fun number(key: String) = (r.get(key) as Number).toDouble().also { require(it.isFinite() && it >= 0) }
        fun count(key: String) = number(key).also { require(it % 1.0 == 0.0 && it <= Int.MAX_VALUE) }.toInt()
        SourceReadiness(
            flag("Primary"), flag("Measured"), count("WatchedSeconds").toLong(),
            if (r.has("Recent")) number("Recent") else count("Failures").toDouble(),
            count("Stalls"), if (r.has("Verified")) flag("Verified") else true,
        )
    }
}

private val readinessClient by lazy {
    OkHttpClient.Builder().callTimeout(900, TimeUnit.MILLISECONDS)
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()
}

internal fun fetchReadiness(url: String): List<SourceReadiness> {
    readinessClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
        require(response.isSuccessful)
        val source = requireNotNull(response.body).source()
        require(!source.request(262145L))
        return parseReadiness(source.readUtf8())
    }
}

/** Short local questions to the household relay only: no provider is contacted and no stream is opened. */
internal suspend fun gameReadiness(
    candidates: List<GameStreamCandidate>, limit: Int = 3,
    fetch: (String) -> List<SourceReadiness> = ::fetchReadiness,
): Map<String, Int> = withContext(Dispatchers.IO) {
    coroutineScope {
        candidates.take(limit).mapNotNull { c -> c.channel.sourceRequest()?.let { c.channel.url to it.infoUrl } }
            .distinctBy { it.first }
            .map { (url, info) -> async { runCatching { url to readinessScore(fetch(info)) }.getOrNull() } }
            .awaitAll().filterNotNull().toMap()
    }
}

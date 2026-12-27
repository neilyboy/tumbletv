package tv.vanilla.live

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.URI
import java.net.URLEncoder

internal data class ChannelSourceRequest(val infoUrl: String, val streamUrl: String) {
    // Retry only this ChanMesh transport. A selected source stays pinned;
    // third-party links, HLS and persisted channel URLs are never rewritten.
    fun decoderRetry(selected: String): String {
        if (!streamUrl.substringBefore('?').endsWith(".ts") || '#' in selected) return selected
        val sep = if ('?' in streamUrl) "&" else "?"
        if (selected != streamUrl) {
            val prefix = streamUrl + sep + "source="
            if (!selected.startsWith(prefix) || selected.length == prefix.length ||
                '&' in selected.substring(prefix.length)) return selected
        }
        if (selected.substringAfter('?', "").split('&').any {
                it.substringBefore('=') in listOf("cm_join", "adaptive")
            }) return selected
        return selected + (if ('?' in selected) "&" else "?") + "cm_join=fresh"
    }

    fun pinned(id: String): String = streamUrl + (if ('?' in streamUrl) "&" else "?") +
        "source=" + URLEncoder.encode(id, "UTF-8")

    fun qualityUrl(from: String): String {
        val u = URI(infoUrl)
        return "${u.scheme}://${u.rawAuthority}${u.rawPath.substringBeforeLast("/channel-sources/")}" +
            "/adaptive-quality/${u.rawPath.substringAfterLast('/')}?${u.rawQuery}&from=$from"
    }

    fun adaptiveUrl(selected: String, quality: String, from: String) =
        selected + (if ('?' in selected) "&" else "?") + "adaptive=$quality&from=$from"
}

internal class LiveStruggle {
    private val signals = ArrayDeque<Pair<Long, Long>>()

    fun buffered(now: Long, duration: Long) { signals.addLast(now to duration) }
    fun reconnected(now: Long) { signals.addLast(now to -1) }
    fun clear() = signals.clear()

    fun needsHelp(now: Long): Boolean {
        while (signals.firstOrNull()?.let { now - it.first >= 120_000 } == true) signals.removeFirst()
        return signals.count { it.second == -1L } >= 2 || signals.sumOf { it.second.coerceAtLeast(0L) } >= 15_000
    }
}

private val chanMeshPath = Regex("""(.*)/live/([^/]+)/([^/]+)/(\d+)(?:\.ts|\.m3u8)?""")

internal fun Channel.sourceRequest(): ChannelSourceRequest? {
    val u = runCatching { URI(url) }.getOrNull() ?: return null
    if (u.scheme !in listOf("http", "https") || u.host == null || u.rawUserInfo != null || u.rawFragment != null) return null
    val (prefix, user, pass, id) = chanMeshPath.matchEntire(u.rawPath.orEmpty())?.destructured ?: return null
    if (tvgId != "chanmesh.$id") return null
    return ChannelSourceRequest("${u.scheme}://${u.rawAuthority}$prefix/channel-sources/$id?username=$user&password=$pass", url)
}

private data class ChannelSourceRow(val id: String, val provider: String, val summary: String)

private fun parseChannelSources(json: String): List<ChannelSourceRow> {
    val rows = JSONArray(json)
    return (0 until rows.length()).map { i ->
        val row = rows.getJSONObject(i)
        val picture = if (row.optInt("Height") > 0) "${row.optInt("Height")}p" else "Resolution not measured yet"
        val detail = buildList {
            add(picture)
            if (row.optDouble("FPS", 0.0) > 0) add("%.1f fps".format(row.optDouble("FPS")))
            row.optString("Codec").takeIf { it.isNotBlank() }?.let { add(it) }
            if (row.optLong("Bitrate") > 0) add("%.1f Mbps".format(row.optLong("Bitrate") / 1_000_000.0))
            add("${row.optLong("WatchedSeconds") / 60} min watched")
            add("${row.optInt("Stalls")} stalls / ${row.optInt("Failures")} failures")
        }
        ChannelSourceRow(row.getString("ID"), row.optString("Provider").ifBlank { "Provider ${i + 1}" } +
            (if (row.optBoolean("Primary")) " · Playing now" else ""), detail.joinToString(" · "))
    }
}

@Composable
internal fun ChannelSourcesDialog(a: MainActivity, channel: Channel, request: ChannelSourceRequest, dismiss: () -> Unit) {
    var rows by remember(request) { mutableStateOf<List<ChannelSourceRow>?>(null) }
    var failed by remember(request) { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(request) {
        withContext(Dispatchers.IO) { runCatching { parseChannelSources(httpGet(request.infoUrl)) } }
            .onSuccess { rows = it }
            .onFailure { failed = true }
    }
    Dialog(onDismissRequest = dismiss) {
        LaunchedEffect(Unit) { focus.requestFocus() }
        Column(Modifier.width(625.dp).background(Palette.card).padding(22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(channel.name, color = Palette.text, fontSize = 24.sp)
            Text("Source measurements are collected only during playback.", color = Palette.sub)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(colors = mintButtonColors(), onClick = { dismiss(); a.play(channel) }, modifier = Modifier.focusRequester(focus)) {
                    Text("Play automatic")
                }
                Button(colors = mintButtonColors(), onClick = { a.toggleFavorite(channel); dismiss() }) {
                    Text(if (channel.name in a.favorites.value) "Remove favorite" else "Add favorite")
                }
                Button(colors = mintButtonColors(), onClick = dismiss) { Text("Close") }
            }
            when {
                failed -> Text("Source details unavailable", color = Palette.text)
                rows == null -> Text("Loading…", color = Palette.sub)
                rows!!.isEmpty() -> Text("No sources available", color = Palette.sub)
                else -> LazyColumn(Modifier.heightIn(max = 330.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(rows!!, key = { it.id }) { row ->
                        Button(colors = mintButtonColors(), onClick = { dismiss(); a.play(channel, sourceUrl = request.pinned(row.id)) }, modifier = Modifier.fillMaxWidth()) {
                            Column {
                                Text(row.provider)
                                Text(row.summary, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun playbackPolicyMessage(error: androidx.media3.common.PlaybackException): String? {
    val status = generateSequence<Throwable>(error) { it.cause }
        .filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
    return when (status) {
        401, 403 -> "Access denied. Check this channel’s permissions."
        503 -> "Service busy. Try again later."
        429 -> "Device stream limit reached. Stop another stream and try again."
        409 -> "Channel is already shared. Use automatic playback or wait until it stops."
        else -> null
    }
}

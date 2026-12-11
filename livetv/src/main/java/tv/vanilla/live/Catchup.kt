package tv.vanilla.live

import android.util.JsonReader
import android.util.JsonToken
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Xtream catch-up metadata: which channels keep an archive, and the timeshift URL for a past show. */
object Catchup {
    data class Entry(val id: Int, val days: Int)
    private data class ArchiveIndex(val byNum: Map<String, Entry>, val byName: Map<String, Entry>)
    private val archive = mutableStateOf(ArchiveIndex(emptyMap(), emptyMap()), referentialEqualityPolicy())
    @Volatile private var xc: Xc? = null
    @Volatile private var idNum: Map<String, Int> = emptyMap()
    @Volatile private var idName: Map<String, Int> = emptyMap()
    private var loadedAt = 0L
    private val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd:HH-mm").withZone(ZoneOffset.UTC)

    /** Blocking; refreshes at most every 6 hours. */
    fun load(x: Xc) {
        if (x == xc && System.currentTimeMillis() - loadedAt < 6 * 3_600_000L) return
        val conn = URL(x.api("get_live_streams")).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000; conn.readTimeout = 90_000
        val num = HashMap<String, Entry>(); val name = HashMap<String, Entry>()
        val allNum = HashMap<String, Int>(); val allName = HashMap<String, Int>()
        conn.inputStream.use { ins ->
            JsonReader(ins.bufferedReader()).use { r ->
                r.beginArray()
                while (r.hasNext()) {
                    var n = ""; var nm = ""; var id = 0; var arch = 0; var days = 0
                    r.beginObject()
                    while (r.hasNext()) when (r.nextName()) {
                        "num" -> n = str(r)
                        "name" -> nm = str(r)
                        "stream_id" -> id = str(r).toIntOrNull() ?: 0
                        "tv_archive" -> arch = str(r).toIntOrNull() ?: 0
                        "tv_archive_duration" -> days = str(r).toIntOrNull() ?: 0
                        else -> r.skipValue()
                    }
                    r.endObject()
                    if (id > 0) { allNum[n.substringBefore('.')] = id; allName[nm.lowercase()] = id }
                    if (arch == 1 && id > 0) { val e = Entry(id, days.coerceAtLeast(1)); num[n.substringBefore('.')] = e; name[nm.lowercase()] = e }
                }
                r.endArray()
            }
        }
        idNum = allNum; idName = allName; xc = x; loadedAt = System.currentTimeMillis()
        archive.value = ArchiveIndex(num, name)
    }

    private fun str(r: JsonReader): String = when (r.peek()) {
        JsonToken.NULL -> { r.nextNull(); "" }
        JsonToken.BOOLEAN -> if (r.nextBoolean()) "1" else "0"
        JsonToken.BEGIN_ARRAY, JsonToken.BEGIN_OBJECT -> { r.skipValue(); "" }
        else -> r.nextString()
    }

    /** The source's Xtream stream id, used by compatible server-DVR integrations. */
    fun channelId(ch: Channel): Int? = idNum[ch.number.substringBefore('.')] ?: idName[ch.name.lowercase()]

    private fun find(ch: Channel) = archive.value.let { it.byNum[ch.number.substringBefore('.')] ?: it.byName[ch.name.lowercase()] }

    private fun archiveDays(ch: Channel) = ch.archiveDays.takeIf { it > 0 && ch.archiveTemplate.isNotBlank() } ?: find(ch)?.days

    fun supports(ch: Channel): Boolean = archiveDays(ch) != null

    private fun withinArchive(p: Programme, now: Long, days: Int) =
        p.start < now && p.start > now - days * 86_400_000L

    /** The show has started and is still inside the channel's archive window. */
    fun has(ch: Channel, p: Programme, now: Long = System.currentTimeMillis()): Boolean {
        val days = archiveDays(ch) ?: return false
        return withinArchive(p, now, days)
    }

    fun hasPast(ch: Channel, p: Programme, now: Long): Boolean = p.stop <= now && has(ch, p, now)

    fun latestPast(ch: Channel, programmes: List<Programme>?, now: Long): Programme? {
        val days = archiveDays(ch) ?: return null
        return programmes?.asSequence()?.filter { it.stop <= now && withinArchive(it, now, days) }?.maxByOrNull { it.start }
    }

    fun url(ch: Channel, p: Programme): String? {
        val minutes = ((p.stop - p.start) / 60_000).coerceAtLeast(1)
        val start = Instant.ofEpochMilli(p.start)
        if (ch.archiveDays > 0 && ch.archiveTemplate.isNotBlank()) {
            val url = ch.archiveTemplate.replace("{duration:60}", minutes.toString())
                .replace("{utc:yyyy-MM-dd:HH-mm}", fmt.format(start))
                .replace("{duration}", ((p.stop - p.start) / 1000).toString())
                .replace("{utc}", start.epochSecond.toString())
            return runCatching { java.net.URI(url) }.getOrNull()?.takeIf { it.scheme in listOf("http", "https") && it.host != null }?.toString()
        }
        val x = xc ?: return null
        val e = find(ch) ?: return null
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        return "${x.base}/timeshift/${enc(x.user)}/${enc(x.pass)}/$minutes/${fmt.format(Instant.ofEpochMilli(p.start))}/${e.id}.ts"
    }
}

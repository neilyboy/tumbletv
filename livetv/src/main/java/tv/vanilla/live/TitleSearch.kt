package tv.vanilla.live

import java.io.File
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

internal data class TitleHit(val source: Int, val item: VodItem)
internal data class TitleResults(
    val hits: List<TitleHit> = emptyList(),
    val count: Int = 0,
    val unavailable: Int = 0,
    val loading: Boolean = false,
)

internal fun titleLine(name: String, id: String, year: String, ext: String, poster: String, restricted: Boolean) =
    listOf(if (restricted) "1" else "0", name, id, year, ext, poster)
        .joinToString("\t") { it.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ') }

/** Keep only the best cards. A late exact match must beat even thousands of earlier substrings. */
internal suspend fun findTitles(
    sources: Int, series: Boolean, query: String, adult: Boolean,
    index: (Int) -> File,
): TitleResults {
    val buckets = List(3) { mutableListOf<TitleHit>() }
    var count = 0
    var unavailable = 0
    for (source in 0 until sources) {
        coroutineContext.ensureActive()
        try {
            index(source).bufferedReader().use { reader ->
                var lineNumber = 0
                while (true) {
                    if (lineNumber++ % 256 == 0) coroutineContext.ensureActive()
                    val line = reader.readLine() ?: break
                    if (!adult && !line.startsWith("0\t")) continue
                    val end = line.indexOf('\t', 2)
                    if (end <= 2) continue
                    val name = line.substring(2, end)
                    val pos = name.indexOf(query, ignoreCase = true)
                    if (pos < 0) continue
                    val bucket = buckets[if (name.length == query.length) 0 else if (pos == 0) 1 else 2]
                    count++
                    if (bucket.size >= 60) continue
                    val fields = line.split('\t', limit = 6)
                    if (fields.size != 6) continue
                    bucket += TitleHit(source, VodItem(fields[2], name, fields[5], fields[4], "",
                        fields[3], "", series, fields[0] == "1"))
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            unavailable++
        }
    }
    return TitleResults(buckets.flatten().take(60), count, unavailable)
}

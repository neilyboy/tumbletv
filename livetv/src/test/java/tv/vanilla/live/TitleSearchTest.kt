package tv.vanilla.live

import java.io.File
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TitleSearchTest {
    @Test fun stationsProgramsAndFutureEpisodeTitlesAreDistinct() = runBlocking {
        val now = System.currentTimeMillis()
        val c = Channel(0, "North TV", "7", "city", "", "News", "")
        val xml = """<tv><programme channel="city" start="20261229120000 +0000" stop="20261229130000 +0000">
            <title>City</title><sub-title>Skyline &amp; River</sub-title><desc>not a title</desc></programme></tv>"""
        val guide = parseEpg(org.kxml2.io.KXmlParser(), xml.byteInputStream(), setOf("city"),
            Instant.parse("2026-12-29T11:00:00Z").toEpochMilli(), GUIDE_AHEAD_HOURS)
        val p = guide.getValue("city").single().copy(start = now + 86400000, stop = now + 90000000)
        val epg = mapOf("city" to listOf(p.copy(start = now - 2000, stop = now - 1), p))
        suspend fun matches(q: String) = search(listOf(c), epg, q, false)
        assertEquals(c, matches("7").channels.single())
        assertEquals(c, matches("north").channels.single())
        assertEquals(p, matches("city").shows.single().second)
        assertEquals("Skyline & River", matches("RIVER").shows.single().second.episode)
        assertTrue(matches("not a title").shows.isEmpty())
        assertTrue(search(listOf(c.copy(group = "Adult")), epg, "river", false).shows.isEmpty())
    }

    @Test fun laterSourcesWinExactMatchesWithoutLeakingRestrictedTitles() = runBlocking {
        val one = File.createTempFile("movies", ".tsv")
        val two = File.createTempFile("series", ".tsv")
        try {
            one.bufferedWriter().use { out ->
                repeat(1000) { out.appendLine(titleLine("The River $it", "$it", "", "", "", false)) }
                out.appendLine(titleLine("River", "private", "", "", "", true))
            }
            two.writeText(titleLine("River", "42", "2025", "mkv", "", false))
            val hits = findTitles(3, false, "river", false) {
                when (it) { 0 -> one; 1 -> two; else -> error("offline") }
            }
            assertEquals(1001, hits.count)
            assertEquals(60, hits.hits.size)
            assertEquals(1, hits.unavailable)
            assertEquals(1, hits.hits.first().source)
            assertEquals("mkv", hits.hits.first().item.ext)
            assertTrue(hits.hits.none { it.item.adult || it.item.series })
            val series = findTitles(1, true, "river", true) { one }
            assertEquals("private", series.hits.first().item.id)
            assertTrue(series.hits.first().item.series)
        } finally {
            one.delete()
            two.delete()
        }
    }
}

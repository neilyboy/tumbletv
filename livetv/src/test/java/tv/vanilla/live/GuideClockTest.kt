package tv.vanilla.live

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class GuideClockTest {
    private val zone = ZoneId.of("America/Chicago")
    private fun ms(utc: String) = Instant.parse(utc).toEpochMilli()

    @Test fun tomorrowPreservesLocalTimeAcrossClockChanges() {
        val spring = ms("2026-03-07T16:43:00Z")
        val fall = ms("2026-10-31T15:43:00Z")
        assertEquals(ms("2026-03-08T15:30:00Z"), guideDate(spring, 1, zone = zone))
        assertEquals(ms("2026-11-01T16:30:00Z"), guideDate(fall, 1, zone = zone))
    }

    @Test fun earlyMorningCanStillJumpToPrimetime() {
        val now = ms("2026-12-27T07:15:00Z")
        assertEquals(ms("2026-12-28T01:00:00Z"), guideDate(now, 0, 19, zone))
        assertEquals(ms("2026-12-28T04:00:00Z"), guideDate(now, 0, 22, zone))
    }

    @Test fun boundsIncludeAllOfTomorrowAndClampKeyRepeats() {
        val now = ms("2026-12-27T14:15:00Z")
        assertEquals(ms("2026-12-20T06:00:00Z"), guideBound(0, now, zone))
        assertEquals(ms("2026-12-29T05:30:00Z"), guideBound(now + 20 * 86400000L, now, zone))
    }

    @Test fun tomorrowEveningSurvivesXmltvImport() {
        val xml = """<tv>
          <programme channel="test" start="20261228233000 +0000" stop="20261229003000 +0000"><title>Late show</title></programme>
          <programme channel="test" start="20261230120000 +0000" stop="20261230130000 +0000"><title>Outside window</title></programme>
        </tv>"""
        val data = parseEpg(org.kxml2.io.KXmlParser(), xml.byteInputStream(), setOf("test"),
            ms("2026-12-27T00:05:00Z"), GUIDE_AHEAD_HOURS)
        assertEquals(listOf("Late show"), data.getValue("test").map { it.title })
    }
}

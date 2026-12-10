package tv.vanilla.live

import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class ProgrammeActionsTest {
    private val start = Instant.parse("2026-12-01T11:30:00Z").toEpochMilli()
    private val programme = Programme(start, start + 30 * 60_000, "Morning show", "")
    private val channel = Channel(0, "Local", "42", "chanmesh.42", "", "Locals", "https://fixture.test/live/42.ts")

    @Test fun archiveMetadataSurvivesPlaylistParseAndBuildsXtreamWindow() {
        val ch = parseM3u("""
            #EXTM3U
            #EXTINF:-1 catchup-days="3" catchup-source="https://fixture.test/timeshift/tv/token/{duration:60}/{utc:yyyy-MM-dd:HH-mm}/42.ts",Local
            https://fixture.test/live/42.ts
        """.trimIndent()).single()
        assertTrue(Catchup.has(ch, programme, start + 1))
        assertFalse(Catchup.has(ch, programme, start - 1))
        assertFalse(Catchup.has(ch, programme, start + 4 * 86_400_000L))
        assertEquals("https://fixture.test/timeshift/tv/token/30/2026-12-01:11-30/42.ts", Catchup.url(ch, programme))
    }

    @Test fun programmeReminderIsOnlyDueNearStartAndDoesNotRepeat() {
        val key = remindKey(channel, programme)
        assertNull(dueShowReminder(setOf(key), start - 120_001))
        assertEquals(Triple(key, channel.url, programme.title), dueShowReminder(setOf(key), start))
        Repo.notified.add(key)
        try { assertNull(dueShowReminder(setOf(key), start)) }
        finally { Repo.notified.remove(key) }
    }

    @Test fun guideLabelsOnlyEndedProgrammesInsideAnAdvertisedArchive() {
        val archived = channel.copy(archiveDays = 2, archiveTemplate = "https://fixture.test/archive/{utc}")
        val now = programme.stop
        val expired = programme.copy(start = now - 2 * 86_400_000L, stop = programme.start)
        val earlier = programme.copy(start = programme.start - 3_600_000L, stop = programme.start)
        val airing = programme.copy(stop = now + 1)
        val future = programme.copy(start = now + 1, stop = now + 3_600_000L)
        val schedule = listOf(expired, future, programme, earlier, airing)

        assertFalse(Catchup.supports(channel))
        assertFalse(Catchup.supports(archived.copy(archiveTemplate = "")))
        assertTrue(Catchup.supports(archived))
        assertTrue(Catchup.has(archived, airing, now))
        assertFalse(Catchup.hasPast(archived, airing, now))
        assertFalse(Catchup.hasPast(archived, expired, now))
        assertFalse(Catchup.hasPast(archived, future, now))
        assertTrue(Catchup.hasPast(archived, programme, now))
        assertEquals(programme, Catchup.latestPast(archived, schedule, now))
        assertNull(Catchup.latestPast(channel, schedule, now))
    }
}

package tv.vanilla.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WrongGameTest {
    @Test fun guideBadgeExcludesExpiredDuplicateAndReportedRows() {
        val live = pick(1, "Local")
        val wrong = pick(2, "Other")
        val rows = listOf(live, live, wrong, pick(3, "Expired").copy(confirmedUntil = 500))
        assertEquals(listOf(live), checkedFeeds(rows, setOf(wrong.channel.tileKey()), 500))
        assertEquals(3, checkedFeeds(rows, emptySet(), 499).size)
    }
    private fun ch(index: Int, name: String) =
        Channel(index, name, index.toString(), "chanmesh.$index", "", "Sports", "http://relay.test/live/u/p/$index.ts")
    private fun pick(index: Int, name: String) = GameStreamCandidate(ch(index, name), 130, "guide matchup", Long.MAX_VALUE)

    @Test fun reportHidesOneFeedForOneMatchupAndExpires() {
        val now = 1_000_000L
        var reports = markWrongFeed(emptyList(), "nfl:1", "feed-a", now)
        reports = markWrongFeed(reports, "nfl:1", "feed-a", now + 10)
        assertEquals(1, reports.size)
        assertEquals(setOf("feed-a"), wrongFeedsFor(reports, "nfl:1", now + 20))
        assertTrue(wrongFeedsFor(reports, "nfl:2", now + 20).isEmpty())
        assertTrue(wrongFeedsFor(reports, "nfl:1", now + 10 + WRONG_GAME_HOLD_MS).isEmpty())
        assertTrue(clearWrongFeed(reports, "nfl:1", "feed-a", now + 20).isEmpty())
    }

    @Test fun storedReportsSurviveARestartAndDamagedOrStaleRowsAreDropped() {
        val now = 5_000_000L
        val reports = markWrongFeed(markWrongFeed(emptyList(), "nfl:1", "a", now), "nba:7", "b", now)
        assertEquals(reports, parseWrongFeeds(encodeWrongFeeds(reports), now + 1))
        assertTrue(parseWrongFeeds(encodeWrongFeeds(reports), now + WRONG_GAME_HOLD_MS).isEmpty())
        val damaged = "nfl:1\ta\tsoon\n\nnfl:1\t\t${now + 5}\nonly-one\nnfl:9\tz\t${now + 10 * WRONG_GAME_HOLD_MS}\nnfl:3\tc\t${now + 50}"
        assertEquals(listOf(WrongFeed("nfl:3", "c", now + 50)), parseWrongFeeds(damaged, now))
        assertTrue(parseWrongFeeds(null, now).isEmpty())
        assertTrue((1..200).fold(emptyList<WrongFeed>()) { all, i -> markWrongFeed(all, "nfl:$i", "f", now) }.size <= 60)
    }

    @Test fun reportedFeedsLeaveAutomaticPicksButStayListed() {
        val picks = listOf(pick(1, "Network"), pick(2, "Local A"), pick(3, "Local B"))
        val (usable, reported) = splitWrongFeeds(picks, setOf(picks[0].channel.tileKey()))
        assertEquals(listOf(2, 3), usable.map { it.channel.index })
        assertEquals(listOf(1), reported.map { it.channel.index })
        assertEquals(picks to emptyList<GameStreamCandidate>(), splitWrongFeeds(picks, emptySet()))
    }

    @Test fun cardNamesAFeedOnlyWhenThereIsExactlyOne() {
        assertNull(gameRouteLabel(listOf("FOX"), emptyList()))
        assertEquals("FOX  ·  KMSP 9", gameRouteLabel(listOf("FOX"), listOf(pick(1, "KMSP 9"))))
        assertEquals("FOX Minneapolis", gameRouteLabel(listOf("FOX"), listOf(pick(1, "FOX Minneapolis"))))
        assertEquals("NFL Net  ·  3 guide-checked feeds", gameRouteLabel(listOf("NFL Net"), listOf(pick(1, "A"), pick(2, "B"), pick(3, "C"))))
        assertEquals("2 guide-checked feeds", gameRouteLabel(emptyList(), listOf(pick(1, "A"), pick(2, "B"))))
    }

    @Test fun holdCountsOncePerPressAndOnlyWhenThePressBeganInThePlayer() {
        val hold = HoldOk()
        // The press that opened the player is still held: its repeats must not report anything.
        assertFalse(hold.sample(100, 900, 5, true))
        assertFalse(hold.sample(2_000, 2_000, 0, false))
        assertFalse(hold.sample(2_000, 2_300, 1, false))
        assertTrue(hold.sample(2_000, 2_700, 4, false))
        assertFalse(hold.sample(2_000, 3_500, 9, true))
        // Remote that flags the long press itself.
        assertFalse(hold.sample(5_000, 5_000, 0, false))
        assertTrue(hold.sample(5_000, 5_000, 1, true))
        hold.reset()
        assertFalse(hold.sample(5_000, 6_000, 2, true))
    }
}

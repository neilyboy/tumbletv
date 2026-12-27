package tv.vanilla.live

import org.junit.Assert.*
import org.junit.Test

class GameDayTest {
    @Test fun guideIncludesLocalBroadcastsAndDistinctRoutesWithoutExpiredOrRestrictedRows() {
        val ch = Channel(1, "Local", "1", "station", "", "Local", "http://example.invalid/one")
        val channels = listOf(ch, ch.copy(index = 2, group = "Sports"), ch.copy(index = 3, group = "Adult"),
            ch.copy(index = 4, idleEventSlot = true))
        val guide = mapOf("station" to listOf(Programme(0,10,"Football",""), Programme(10,50,"NHL Hockey",""),
            Programme(51,60,"Local roundup",""), Programme(22_000_000,23_000_000,"Tennis","")))
        val rows = localSports(channels,guide,listOf("sport"),10L)
        assertEquals(listOf(1,2,2), rows.map { it.channel.index })
        assertEquals("Local roundup", rows.last().show.title)
    }
    @Test fun multiviewDoesNotHammerBusyRelays() {
        for (code in listOf(401,403,404,409,429,500,503)) assertNull(tileRetryDelay(code, 0))
        assertEquals(4000L, tileRetryDelay(null, 0))
        assertEquals(12000L, tileRetryDelay(null, 1))
        assertNull(tileRetryDelay(null, 2))
    }

    @Test fun managedPinsShareATileButStandaloneQueriesRemainDistinct() {
        val a = Channel(0, "Fixture", "1", "chanmesh.1", "", "Lab", "http://example.invalid/live/test/demo/1.ts?source=a")
        val b = a.copy(url = a.url.substringBefore('?') + "?source=b")
        assertEquals(a.tileKey(), b.tileKey())
        assertNotEquals(a.copy(tvgId = "other").tileKey(), b.copy(tvgId = "other").tileKey())
    }
    private val home = Team("H", "Home", "Home", "", "", "14")
    private val away = Team("A", "Away", "Away", "", "", "6")
    private val game = Game("nfl", "1", "Fixture", "in", "", 0, away, home, emptyList())
    private fun board(games: List<Game>, lane: GameLane) =
        gameBoard(games, listOf("nfl"), setOf("H"), setOf(gameKey(game)), lane)

    @Test fun unlistedLeaguesSurviveAndDuplicateCardsCollapse() {
        val games = listOf(game, game.copy(league = "local"), game.copy(league = "other"), game)
        assertEquals(listOf("nfl", "local", "other"), board(games, GameLane.All).keys.toList())
        assertEquals(3, board(games, GameLane.Live).values.flatten().size)
        assertEquals(1, board(games, GameLane.Alerts).size)
        assertEquals(3, board(games, GameLane.Teams).size)
    }

    @Test fun closeMeansLiveWithValidScoresAndSportSpecificMargin() {
        assertTrue(closeGame(game))
        assertFalse(closeGame(game.copy(league = "nba")))
        assertFalse(closeGame(game.copy(away = away.copy(score = ""))))
        assertFalse(closeGame(game.copy(state = "post")))
        assertFalse(closeGame(game.copy(state = "pre")))
        assertTrue(closeGame(game.copy(league = "nhl", home = home.copy(score = "7"))))
    }

    @Test fun eveningJumpIsLocalAndBounded() {
        val noon = java.time.LocalDate.now().atTime(12, 10).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals(7 * 3_600_000L, guideOffset(noon, 19))
        assertEquals(-2 * 3_600_000L, guideOffset(noon + 9 * 3_600_000L, 19))
    }
}

package tv.vanilla.live

import org.junit.Assert.*
import org.junit.Test

class GameDayTest {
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

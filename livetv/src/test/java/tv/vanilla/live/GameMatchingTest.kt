package tv.vanilla.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GameMatchingTest {
    private val now = System.currentTimeMillis()
    private fun team(abbr: String, short: String, name: String) = Team(abbr, name, short, "", "", "0")
    private val game = Game(
        league = "nfl", id = "1", name = "A at B", state = "in", detail = "Q2", start = now,
        away = team("AAA", "Alpha", "Alpha City"), home = team("BBB", "Beta", "Beta Town"), networks = listOf("ESPN"),
    )
    private fun ch(index: Int, name: String, id: String = "id$index") = Channel(index, name, index.toString(), id, "", "Sports", "http://x/$index")
    private fun guide(title: String) = mapOf("id1" to listOf(Programme(now - 1, now + 3_600_000, title, "")))

    @Test fun multipleRemindersCanBeDueEvenWhenTheFirstHasNoChannel() {
        val missing = game.copy(id = "reminder-1", networks = listOf("Unavailable"))
        val available = game.copy(id = "reminder-2")
        val games = listOf(missing, available)
        val reminders = games.map(::gameKey).toSet()
        val due = dueKickoffs(games, emptySet(), reminders)
        assertEquals(games, due)
        val channels = listOf(ch(1, "ESPN"))
        assertEquals(available, due.first { findChannelForGame(it, channels, emptyMap(), emptyMap()) != null })
    }

    @Test fun networkPlusGuideOutranksNetworkOnlyAndAllVariantsRemain() {
        val channels = listOf(ch(1, "ESPN"), ch(2, "ESPN"), ch(3, "ESPN 4K Backup"), ch(4, "FOX"))
        val matches = findChannelsForGame(game, channels, guide("Alpha at Beta"), emptyMap())
        assertEquals(listOf(1, 2), matches.take(2).map { it.channel.index })
        assertTrue(matches.any { it.channel.index == 3 })
        assertTrue(matches.none { it.channel.index == 4 })
        assertEquals("network + guide", matches.first().reason)
    }

    @Test fun teamNamesInGuideFindEventChannelWithoutNetwork() {
        val event = ch(7, "NFL 12")
        val matches = findChannelsForGame(game, listOf(ch(1, "Movies"), event), mapOf(event.tvgId to listOf(Programme(now - 1, now + 3_600_000, "Alpha City at Beta Town", ""))), emptyMap())
        assertEquals(7, matches.first().channel.index)
        assertEquals("guide matchup", matches.first().reason)
    }

    @Test fun streamingOnlyNetworkDoesNotCaptureLinearChannel() {
        val plusGame = game.copy(networks = listOf("ESPN+"))
        val matches = findChannelsForGame(plusGame, listOf(ch(1, "ESPN"), ch(2, "ESPN+")), emptyMap(), emptyMap())
        assertEquals(listOf(2), matches.map { it.channel.index })
    }
    @Test fun equalMatchesKeepPlaylistFeedPriorityOverChannelNumber() {
        val channels = listOf(ch(20, "ESPN"), ch(2, "ESPN"))
        val matches = findChannelsForGame(game, channels, emptyMap(), emptyMap())
        assertEquals(listOf(20, 2), matches.map { it.channel.index })
    }
    @Test fun finishedGamesRequireGuideConfirmedReplay() {
        val postGame = game.copy(state = "post")
        assertTrue(findChannelsForGame(postGame, listOf(ch(1, "ESPN")), emptyMap(), emptyMap()).isEmpty())
        val replay = ch(2, "ESPN", "replay")
        val matches = findChannelsForGame(postGame, listOf(replay), mapOf(replay.tvgId to listOf(Programme(now - 1, now + 3_600_000, "Alpha City at Beta Town", ""))), emptyMap())
        assertEquals(listOf(2), matches.map { it.channel.index })
    }
    @Test fun guideConfirmedDifferentGameIsNotACandidate() {
        val espn = ch(1, "ESPN")
        val guide = mapOf(espn.tvgId to listOf(Programme(now - 1, now + 3_600_000, "Gamma at Delta", "")))
        assertTrue(findChannelsForGame(game, listOf(espn), guide, emptyMap()).isEmpty())
    }
    @Test fun genericCoverageTimeDoesNotHideBroadcaster() {
        val espn = ch(1, "ESPN")
        val guide = mapOf(espn.tvgId to listOf(Programme(now - 1, now + 3_600_000, "Coverage begins at 7", "")))
        assertEquals(listOf(1), findChannelsForGame(game, listOf(espn), guide, emptyMap()).map { it.channel.index })
    }

    @Test fun channelStayedEligibleWhenRequestedGameIsNext() {
        val espn = ch(1, "ESPN")
        val guide = mapOf(espn.tvgId to listOf(
            Programme(now - 3_600_000, now + 60_000, "Gamma at Delta", ""),
            Programme(now + 60_000, now + 3_600_000, "Alpha City at Beta Town", ""),
        ))
        assertEquals(listOf(1), findChannelsForGame(game, listOf(espn), guide, emptyMap()).map { it.channel.index })
    }
    @Test fun digitLeadingAwayTeamStillCountsAsConflict() {
        val espn = ch(1, "ESPN")
        val guide = mapOf(espn.tvgId to listOf(Programme(now - 1, now + 3_600_000, "Celtics at 76ers", "")))
        assertTrue(findChannelsForGame(game, listOf(espn), guide, emptyMap()).isEmpty())
    }
    @Test fun punctuatedCoverageTimeDoesNotHideBroadcaster() {
        val espn = ch(1, "ESPN")
        val guide = mapOf(espn.tvgId to listOf(Programme(now - 1, now + 3_600_000, "Coverage begins at 7:30.", "")))
        assertEquals(listOf(1), findChannelsForGame(game, listOf(espn), guide, emptyMap()).map { it.channel.index })
    }
    @Test fun numberedClubNameStillCountsAsConflict() {
        val espn = ch(1, "ESPN")
        val guide = mapOf(espn.tvgId to listOf(Programme(now - 1, now + 3_600_000, "Bayern Munich at 1. FC Union Berlin", "")))
        assertTrue(findChannelsForGame(game, listOf(espn), guide, emptyMap()).isEmpty())
    }
    @Test fun sentenceEndingCoverageTimeDoesNotHideBroadcaster() {
        val espn = ch(1, "ESPN")
        val guide = mapOf(espn.tvgId to listOf(Programme(now - 1, now + 3_600_000, "Coverage begins at 7.", "")))
        assertEquals(listOf(1), findChannelsForGame(game, listOf(espn), guide, emptyMap()).map { it.channel.index })
    }
}

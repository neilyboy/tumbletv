package tv.vanilla.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GameMatchingTest {
    @Test fun pickerReusesScoreTicksButNotClockChangesOrDifferentInputs() {
        val scans = GameScans()
        val channels = listOf(ch(1, "ESPN"))
        val epg = guide("Alpha at Beta")
        val aliases = emptyMap<String, List<String>>()
        val first = scans.results(game, channels, epg, aliases, now)
        assertTrue(first === scans.results(game.copy(detail = "Q3", home = game.home.copy(score = "7")), channels, epg, aliases, now + 1))
        assertTrue(first !== scans.results(game.copy(state = "post"), channels, epg, aliases, now + 1))
        assertTrue(first !== scans.results(game, channels, epg, aliases, now - 1))
        assertTrue(first !== scans.results(game, channels, epg, aliases, now + 60_000))
        assertTrue(scans.results(game, emptyList(), epg, aliases, now).rows.isEmpty())
        val warm = scans.results(game, channels, epg, aliases, now)
        assertTrue(warm !== scans.results(game, channels, epg, mapOf("ESPN" to listOf("Sports")), now))
        scans.results(game, channels, epg, aliases, now)
        assertTrue(scans.results(game, channels, guide("Gamma vs Delta"), aliases, now).rows.isEmpty())
    }

    @Test fun pickerExpiresAtOverlapsAndUpcomingWindowEvenBeforeOneMinute() {
        val scans = GameScans()
        val channels = listOf(ch(1, "ESPN"))
        val current = Programme(now - 1, now + 30000, "Alpha at Beta", "")
        val conflict = Programme(now + 3000, now + 4000, "Gamma vs Delta", "")
        val epg = mapOf("id1" to listOf(current, conflict))
        fun at(ms: Long) = scans.results(game, channels, epg, emptyMap(), now + ms)
        assertEquals(now + 3000, at(0).until)
        assertTrue(at(3000).rows.none { it.confirmedUntil > now + 3000 })
        assertEquals(now + 30000, at(4000).until)
        val soon = current.copy(start = now + 1800500, stop = now + 3600000)
        assertEquals(now + 500, scans.results(game, channels, mapOf("id1" to listOf(soon)), emptyMap(), now).until)
    }
    @Test fun largeLineupKeepsGuideConflictsOutOfNetworkFallbacks() {
        val lineup = (1..4000).map { ch(it, "Regional Cinema $it") } +
            listOf(ch(4001, "ESPN"), ch(4002, "ESPN 2"), ch(4003, "ESPN News"), ch(4004, "ESPN Backup"))
        val rows = lineup.associate { channel ->
            val title = when (channel.index) {
                4001 -> "Alpha at Beta"
                4002, 4004 -> "Gamma vs Delta"
                else -> "Evening magazine"
            }
            channel.tvgId to listOf(Programme(now - 1000, now + 60_000, title, "Local news and features. ".repeat(12)))
        }
        repeat(4) {
            val start = System.nanoTime()
            val results = findChannelsForGame(game, lineup, rows, emptyMap())
            println("Synthetic guide scan ms: " + (System.nanoTime() - start) / 1_000_000)
            assertEquals(listOf(4001, 4003), results.map { it.channel.index })
            assertEquals(listOf(4001), results.filter { it.confirmedUntil > now }.map { it.channel.index })
        }
    }
    private val now = System.currentTimeMillis()
    private fun team(abbr: String, short: String, name: String) = Team(abbr, name, short, "", "", "0")
    private val game = Game(
        league = "nfl", id = "1", name = "A at B", state = "in", detail = "Q2", start = now,
        away = team("AAA", "Alpha", "Alpha City"), home = team("BBB", "Beta", "Beta Town"), networks = listOf("ESPN"),
    )
    private fun ch(index: Int, name: String, id: String = "id$index") = Channel(index, name, index.toString(), id, "", "Sports", "http://x/$index")
    private fun guide(title: String) = mapOf("id1" to listOf(Programme(now - 1, now + 3_600_000, title, "")))

    @Test fun multipleRemindersCanBeDueEvenWhenTheFirstHasNoChannel() {
        val missing = game.copy(id = "reminder-1", networks = listOf("Unavailable"),
            home = team("CCC", "Gamma", "Gamma City"))
        val available = game.copy(id = "reminder-2")
        val games = listOf(missing, available)
        val reminders = games.map(::gameKey).toSet()
        val due = dueKickoffs(games, emptySet(), reminders)
        assertEquals(games, due)
        val channels = listOf(ch(1, "ESPN"))
        assertEquals(null, findChannelForGame(available, channels, emptyMap(), emptyMap()))
        val listing = guide("Alpha at Beta")
        assertEquals(available, due.first { findChannelForGame(it, channels, listing, emptyMap()) != null })
    }

    @Test fun networkPlusGuideOutranksNetworkOnlyAndAllVariantsRemain() {
        val channels = listOf(ch(1, "ESPN"), ch(2, "ESPN"), ch(3, "ESPN 4K Backup"), ch(4, "FOX"))
        val matches = findChannelsForGame(game, channels, guide("Alpha at Beta"), emptyMap())
        assertEquals(listOf(1, 2), matches.take(2).map { it.channel.index })
        assertTrue(matches.any { it.channel.index == 3 })
        assertTrue(matches.none { it.channel.index == 4 })
        assertEquals("network + guide", matches.first().reason)
    }

    @Test fun nflDocumentaryCannotBeatAnAffiliateShowingBothTeams() {
        val matchup = game.copy(away = team("WSH","Commanders","Washington Commanders"),
            home = team("MIN","Vikings","Minnesota Vikings"), networks = listOf("NFL Network"))
        val choices = listOf(ch(1,"NFL Network"), ch(2,"Local FOX"), ch(3,"Local FOX alternate"),
            ch(4,"NFL Network"), ch(5,"Event channel"))
        fun current(title: String) = listOf(Programme(now-60_000, now+600_000, title, ""))
        val guide = mapOf("id1" to current("A Football Life: Player profile"),
            "id2" to current("NFL Football : Washington Commanders at Minnesota Vikings"),
            "id3" to current("Commanders @ Vikings"),
            "id4" to current("NFL Network studio show"),
            "id5" to current("Commanders vs Vikings highlights"))
        val results = findChannelsForGame(matchup, choices, guide, emptyMap())
        assertEquals(listOf(2,3), results.take(2).map { it.channel.index })
        assertEquals(listOf(3), gameAlternates(results.first().channel, results, now).map { it.channel.index })
        assertTrue(results.filter { it.channel.name == "NFL Network" }.all { it.confirmedUntil == 0L })
        assertTrue(results.none { it.channel.index == 5 })
        assertEquals(null, findChannelForGame(matchup, listOf(choices.first()), guide, emptyMap()))
        assertEquals(choices[1], findChannelForGame(matchup, choices, guide, emptyMap()))
    }

    @Test fun liveGuideDoesNotConfirmBlackoutsAnalysisOrAmbiguousRows() {
        val channels = listOf(ch(1,"Event blackout"), ch(2,"Sports desk"), ch(3,"Local"), ch(4,"News"), ch(5,"Live"))
        val match = Programme(now-1000, now+600000, "Alpha at Beta", "")
        val news = Programme(now-1000, now+600000, "Evening News", "Alpha at Beta")
        val guide = mapOf("id1" to listOf(match),
            "id2" to listOf(Programme(now-1000, now+600000, "Alpha at Beta NFL Football In-Game Gameday", "")),
            "id3" to listOf(match, news), "id4" to listOf(news), "id5" to listOf(match))
        assertEquals(listOf(5), findChannelsForGame(game.copy(state="in"), channels, guide, emptyMap())
            .filter { it.confirmedUntil > now }.map { it.channel.index })
    }

    @Test fun currentMatchOutranksBigNetworkAndUpcomingCoverage() {
        val channels = listOf(ch(1,"ESPN"), ch(2,"Event"), ch(3,"Alternate"), ch(4,"Regional"),
            ch(5,"Alpha vs Beta"), ch(6,"Replay"), ch(7,"ESPN"), ch(8,"Station"))
        val guide = mapOf(
            "id2" to listOf(Programme(now-1000,now+600000,"Alpha at Beta","")),
            "id3" to listOf(Programme(now+60000,now+600000,"Alpha at Beta","")),
            "id4" to listOf(Programme(now-1000,now+600000,"AAA @ BBB","")),
            "id6" to listOf(Programme(now-1000,now+600000,"Alpha at Beta highlights","")),
            "id7" to listOf(Programme(now-1000,now+600000,"Alpha at Delta","")),
            "id8" to listOf(Programme(now-1000,now+600000,"Alpha at Beta","")))
        val matches = findChannelsForGame(game, channels, guide, emptyMap())
        assertEquals(listOf(2,4,8,5,3,1), matches.map { it.channel.index })
        assertEquals(listOf(4,8), gameAlternates(channels[1],matches,now).map { it.channel.index })
        assertTrue(gameAlternates(channels[1],matches,now+600000).isEmpty())
        assertEquals(2, gameAlternates(channels[0],matches,now).size)
    }

    @Test fun stalledGameCanUseAnEarlierWindowOnlyWhenAnotherListingIsConfirmed() {
        val watch = LiveStallWatchdog()
        assertTrue(!watch.sample(0,false,0,null,true))
        assertTrue(!watch.sample(7999,false,0,null,true))
        assertTrue(watch.sample(8000,false,0,null,true))
        watch.reset()
        assertTrue(!watch.sample(0,false,0,null))
        assertTrue(!watch.sample(8000,false,0,null))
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

    @Test fun otherLanguageBroadcastsStayListedButOpenLast() {
        val channels = listOf(ch(1, "FRCAN: RDS 2"), ch(2, "Alpha vs. Beta (ESP)"), ch(3, "KXYZ Local 9"), ch(4, "ESPN Deportes"), ch(5, "US: ESPN"))
        val row = listOf(Programme(now - 1, now + 3_600_000, "Alpha at Beta", ""))
        val guide = mapOf("id1" to row, "id3" to row, "id4" to row)
        val matches = findChannelsForGame(game, channels, guide, emptyMap())
        // The English local feed with a guide match opens first; the French and Spanish ones remain as later choices.
        assertEquals(3, matches.first().channel.index)
        assertEquals("guide matchup", matches.first().reason)
        assertEquals(listOf(1, 4), matches.filter { it.reason == "guide matchup · other language" }.map { it.channel.index })
        assertTrue(matches.any { it.channel.index == 2 && it.reason.endsWith("other language") })
        assertTrue(matches.all { it.channel.index != 3 || it.confirmedUntil > now })
        for ((name, expected) in listOf("FRCAN: RDS 2" to true, "ES: DAZN 1" to true, "TUDN" to true, "Game (ESP)" to true,
            "US: ESPN" to false, "CA: TSN 4" to false, "UK: Sky Sports" to false, "NFL NETWORK" to false, "DESTINATION AMERICA" to false,
            "ITV 1" to false, "FRESNO KFSN" to false, "ESPN" to false, "ARIZONA SPORTS: KTAR" to false))
            assertEquals(name, expected, otherLanguageFeed(ch(9, name)))
    }
}

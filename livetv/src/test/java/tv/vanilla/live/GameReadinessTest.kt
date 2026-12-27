package tv.vanilla.live

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.util.concurrent.TimeUnit

class GameReadinessTest {
    private val legacy = """[{"Primary":false,"Measured":true,"WatchedSeconds":90,"Failures":2,"Stalls":0}]"""

    @Test fun loadingIsNotEvidenceOfAMissingMatch() {
        assertEquals("Guide loading", guideNotice(true, true))
        assertEquals("Guide unavailable", guideNotice(false, true))
        assertEquals(null, guideNotice(true, false))
        assertEquals(null, guideNotice(false, false))
    }

    @Test fun badRelayDataCannotPretendToBeAHealthySource() {
        assertEquals(2.0, parseReadiness(legacy).single().failures, .001)
        val current = legacy.replace("90,", """90,"Recent":0.25,"Verified":false,""")
        assertEquals(.25, parseReadiness(current).single().failures, .001)
        assertEquals(-200, readinessScore(parseReadiness(current)))
        listOf("not-json", "[{}]", "[null]", legacy.replace("90", "-1"),
            current.replace("0.25", "-0.01"), current.replace("false", "\"true\"")).forEach {
            assertTrue(runCatching { parseReadiness(it) }.isFailure)
        }
    }

    @Test fun localRelayRejectsRedirectOversizeAndSlowTrickle() {
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/channel-sources/1").toString()
            server.enqueue(MockResponse().setBody(legacy))
            assertEquals(90L, fetchReadiness(url).single().watchedSeconds)
            server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", server.url("/ignore")))
            assertTrue(runCatching { fetchReadiness(url) }.isFailure)
            assertEquals(2, server.requestCount)
            server.enqueue(MockResponse().setBody(legacy + " ".repeat(262145)))
            assertTrue(runCatching { fetchReadiness(url) }.isFailure)
            server.enqueue(MockResponse().setBody(legacy).throttleBody(4, 180, TimeUnit.MILLISECONDS))
            val start = System.nanoTime()
            assertTrue(runCatching { fetchReadiness(url) }.isFailure)
            assertTrue(System.nanoTime() - start < 2_500_000_000L)
        }
    }

    @Test fun readinessDoesNotPromoteAnotherLanguageOverPreferredGuideMatch() {
        val picks = listOf(pick(1, "Network"), pick(2, "FRCAN: Local", 118))
        assertEquals(picks, orderByReadiness(picks, mapOf(picks.last().channel.url to 1000)))
    }
    private fun ch(index: Int, name: String) =
        Channel(index, name, index.toString(), "chanmesh.$index", "", "Sports", "http://relay.test/live/u/p/$index.ts")
    private fun pick(index: Int, name: String, score: Int = 130) = GameStreamCandidate(ch(index, name), score, "guide matchup", Long.MAX_VALUE)

    @Test fun failingSingleSourceLosesToUntestedChannelWithBackups() {
        val network = listOf(SourceReadiness(failures = 2.0))
        val affiliate = List(6) { SourceReadiness() }
        assertTrue(readinessScore(affiliate) > readinessScore(listOf(SourceReadiness())))
        assertTrue(readinessScore(listOf(SourceReadiness())) > readinessScore(network))
    }

    @Test fun broadcastAnotherRoomIsWatchingStartsFirstAndUncheckedBackupsDoNotCount() {
        val shared = listOf(SourceReadiness(playing = true), SourceReadiness(failures = 3.0))
        val proven = List(4) { SourceReadiness(measured = true, watchedSeconds = 7_200) }
        assertTrue(readinessScore(shared) > readinessScore(proven))
        val contradicted = List(8) { SourceReadiness(measured = true, watchedSeconds = 7_200, verified = false) }
        assertTrue(readinessScore(contradicted) < readinessScore(listOf(SourceReadiness(failures = 3.0, stalls = 3))))
        // A contradicted source that happens to be playing must not make the channel look ready.
        assertTrue(readinessScore(listOf(SourceReadiness(playing = true, verified = false))) < 0)
        assertEquals(0, readinessScore(emptyList()))
    }

    @Test fun onlyTheFirstThreeGuideMatchesAreReorderedAndTiesKeepGuideOrder() {
        val picks = listOf(pick(1, "Network", 140), pick(2, "Local A"), pick(3, "Local B"), pick(4, "Other language"))
        val same = orderByReadiness(picks, mapOf(picks[0].channel.url to 5, picks[1].channel.url to 5, picks[2].channel.url to 5))
        assertEquals(listOf(1, 2, 3, 4), same.map { it.channel.index })
        val ready = orderByReadiness(picks, mapOf(picks[0].channel.url to -80, picks[1].channel.url to 40,
            picks[2].channel.url to 48, picks[3].channel.url to 1_000))
        assertEquals(listOf(3, 2, 1, 4), ready.map { it.channel.index })
        // Relay unreachable or a plain playlist: the guide order is untouched.
        assertEquals(picks, orderByReadiness(picks, emptyMap()))
        // Backups follow the reordered list, never the feed already chosen.
        assertEquals(listOf(2, 1), gameAlternates(ready.first().channel, ready, 0).map { it.channel.index })
    }

    @Test fun readinessAsksTheRelayOnlyAboutTheFirstThreeAndSurvivesAFailure() = runBlocking {
        val picks = (1..6).map { pick(it, "Feed $it") } + GameStreamCandidate(
            Channel(9, "Plain", "9", "x", "", "Sports", "http://other.test/stream.m3u8"), 130, "guide matchup", Long.MAX_VALUE)
        val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
        val scores = gameReadiness(picks) { url ->
            asked += url
            if ("/channel-sources/2" in url) error("relay busy")
            List(if ("/channel-sources/3" in url) 4 else 1) { SourceReadiness() }
        }
        assertEquals(3, asked.size)
        assertTrue(asked.all { "/channel-sources/" in it && "username=u" in it })
        assertEquals(setOf(picks[0].channel.url, picks[2].channel.url), scores.keys)
        assertEquals(listOf(3, 1, 2), orderByReadiness(picks, scores).take(3).map { it.channel.index })
        assertTrue(gameReadiness(picks.takeLast(1)) { error("must not be called") }.isEmpty())
    }
}

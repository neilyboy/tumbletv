package tv.vanilla.live

import java.io.ByteArrayOutputStream
import java.lang.ref.Reference
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.kxml2.io.KXmlParser

class LargeLineupTest {
    @Test fun preservesEmojiInCategoryNames() {
        val channel = parseM3u(sequenceOf("#EXTM3U", "#EXTINF:-1 group-title=\"🏒 Hockey ⭐\",Fixture", "http://fixture.test/live/1.ts")).single()
        assertEquals("🏒 Hockey ⭐", channel.group)
    }
    @Test fun sportsMatchingIgnoresIdleSlotNamesAndGuidePlaceholders() {
        val channels = parseM3u("""
            #EXTM3U
            #EXTINF:-1 tvg-id="idle" group-title="ESPN+ Events" chanmesh-idle="1",ESPN+
            http://fixture.test/idle
            #EXTINF:-1 tvg-id="active" group-title="PPV / Events",Hawks vs Owls
            http://fixture.test/active
        """.trimIndent())
        val now = System.currentTimeMillis()
        fun team(name: String) = Team("", name, name, "", "", "")
        val game = Game("test", "1", "Hawks vs Owls", "in", "", now, team("Hawks"), team("Owls"), listOf("ESPN+"))
        val placeholder = listOf(Programme(now - 10_000, now + 10_000, "Hawks vs Owls", ""))
        assertTrue(channels[0].idleEventSlot)
        assertTrue(!guideLineupChanged(channels, channels.toList()))
        assertTrue(guideLineupChanged(channels, listOf(channels[0].copy(idleEventSlot = false), channels[1])))
        assertEquals(null, findChannelForGame(game, channels, mapOf("idle" to placeholder), emptyMap()))
        assertEquals(channels[1], findChannelForGame(game, channels, mapOf("idle" to placeholder, "active" to placeholder), emptyMap()))
    }

    @Test fun liveStartupLeavesRoomForBurstGaps() {
        assertEquals(10_000, liveStartupMs(liveWindow = false, rebuffering = false))
        assertEquals(3_000, liveStartupMs(liveWindow = true, rebuffering = false))
        assertEquals(5_000, liveStartupMs(liveWindow = false, rebuffering = true))
    }
    @Test fun channelNumbersAreHiddenUnlessEnabled() {
        assertEquals("", Look().channelNumber("42"))
        assertEquals("42", Look(channelNumbers = true).channelNumber("42"))
    }
    private val ids = (1..10_000).map { "chanmesh.$it" }.toSet()

    @Test
    fun sourcePanelTargetsOnlyChanMeshChannelAndPinsWithoutChangingItsIdentity() {
        val ch = Channel(0, "Fixture", "17", "chanmesh.17", "", "", "http://fixture.test/live/tv/key/17.ts")
        val request = ch.sourceRequest()!!
        assertEquals("http://fixture.test/channel-sources/17?username=tv&password=key", request.infoUrl)
        assertEquals("http://fixture.test/live/tv/key/17.ts?source=a%3A2", request.pinned("a:2"))
        assertEquals("http://fixture.test/adaptive-quality/17?username=tv&password=key&from=720p", request.qualityUrl("720p"))
        assertEquals("http://fixture.test/live/tv/key/17.ts?source=a%3A2&adaptive=480p&from=720p",
            request.adaptiveUrl(request.pinned("a:2"), "480p", "720p"))
        assertEquals(null, ch.copy(tvgId = "provider.17").sourceRequest())
    }

    @Test
    fun adaptiveQualityNeedsRecentRepeatedProblems() {
        val struggle = LiveStruggle()
        struggle.buffered(5_000, 2_000)
        assertEquals(false, struggle.needsHelp(5_000))
        struggle.reconnected(10_000)
        assertEquals(false, struggle.needsHelp(10_000))
        struggle.reconnected(20_000)
        assertEquals(true, struggle.needsHelp(20_000))
        assertEquals(false, struggle.needsHelp(135_000))
        struggle.clear()
        struggle.buffered(200_000, 7_500)
        struggle.buffered(215_000, 7_500)
        assertEquals(true, struggle.needsHelp(215_000))
    }

    @Test
    fun liveRecoveryCapsConsecutiveRetries() {
        val budget = LiveRetryBudget()
        assertEquals(listOf(true, true, true, false, false), List(5) { budget.take() })
        budget.reset()
        assertEquals(true, budget.take())
    }

    @Test
    fun xtreamOverrideAddsVodWithoutDuplicatingExistingLiveFeed() {
        val xc = xtreamOverride("http://fixture.test:9393/", "tv", "device-token")
        assertEquals(Xc("http://fixture.test:9393", "tv", "device-token"), xc)
        val m3u = "http://fixture.test:9393/output/m3u?username=tv&password=device-token"
        val epg = "http://fixture.test:9393/output/epg?username=tv&password=device-token"
        val config = LiveConfig(m3u, epg, emptyList(), emptySet(), emptyList(), emptyMap(), "", xc = xc)
        assertEquals(xc, config.vodSources.single().second)
        assertEquals(Feed("M3U playlist", m3u, epg, null), config.feeds().single())

        val xtreamOnly = config.copy(m3uUrl = "", epgUrl = "")
        assertEquals("http://fixture.test:9393/get.php?username=tv&password=device-token&type=m3u_plus&output=ts", xtreamOnly.feeds().single().m3u)
        assertEquals("http://fixture.test:9393/xmltv.php?username=tv&password=device-token", xtreamOnly.feeds().single().epg)
        val existing = xtreamOnly.copy(sources = listOf(Source("ChanMesh", "xtream", xc!!.base, xc.user, xc.pass)))
        assertEquals(1, existing.feeds().size)
        assertEquals(1, existing.vodSources.size)
        assertEquals(null, xtreamOverride(xc.base, "tv", null))
    }

    @Test
    fun readsLargeHttpPlaylistWithWrappedDeviceUrl() {
        val count = 35_000
        val sports = 6_250
        val logoPrefix = "http://fixture.test/" + "x".repeat(230)
        val body = buildString {
            appendLine("#EXTM3U")
            for (i in 1..count) {
                val group = if (i <= sports) "Sports" else "Fixture ${(i - sports - 1) % 130 + 1}"
                appendLine("#EXTINF:-1 tvg-id=\"chanmesh.$i\" tvg-logo=\"$logoPrefix/$i\" group-title=\"$group\",Channel $i")
                appendLine("http://fixture.test/live/$i.ts")
            }
        }
        assertTrue(body.length > 4_000_000)
        MockWebServer().use { server ->
            val response = MockResponse().setBody(body)
            server.enqueue(response)
            val url = server.url("/output/m3u?username=fixture&password=device-token")
            val runtime = Runtime.getRuntime()
            System.gc()
            val heapBefore = runtime.totalMemory() - runtime.freeMemory()
            val started = System.nanoTime()
            val channels = readPlaylist("<$url>")
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            System.gc()
            val retainedBytes = runtime.totalMemory() - runtime.freeMemory() - heapBefore
            Reference.reachabilityFence(channels)
            Reference.reachabilityFence(response)
            Reference.reachabilityFence(body)
            val groups = channels.groupingBy { it.group }.eachCount()
            assertEquals(count, channels.size)
            assertEquals(131, groups.size)
            assertEquals(sports, groups.getValue("Sports"))
            assertEquals("chanmesh.$sports", channels[sports - 1].tvgId)
            assertEquals("chanmesh.$count", channels.last().tvgId)
            assertEquals("device-token", server.takeRequest().requestUrl?.queryParameter("password"))
            println("LargeLineup: channels=${channels.size} groups=${groups.size} sports=${groups.getValue("Sports")} localhost_parse_ms=$elapsedMs retained_heap_delta_bytes=$retainedBytes")
        }
    }

    @Test
    fun distinguishesHttpRejectionFromInvalidUrlWithoutShowingCredentials() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(401))
            val url = server.url("/output/m3u?username=fixture&password=device-token")
            val rejected = runCatching { readPlaylist(url.toString()) }.exceptionOrNull()
            assertEquals("HTTP 401 — check the device credentials and the full URL", sourceError(rejected))
            val invalid = runCatching { readPlaylist("not-a-url?password=device-token") }.exceptionOrNull()
            assertEquals("Enter a complete HTTP or HTTPS URL", sourceError(invalid))
        }
    }

    @Test
    fun streamsChanMeshPlaylistAndGzippedGuide() {
        val now = Instant.parse("2026-06-01T12:00:00Z").toEpochMilli()
        val format = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z").withZone(ZoneOffset.UTC)
        fun time(hours: Int) = format.format(Instant.ofEpochMilli(now + hours * 3_600_000L))
        val playlist = sequence {
            yield("#EXTM3U")
            for (id in ids) {
                yield("#EXTINF:-1 tvg-id=\"$id\" group-title=\"Fixture\",Channel $id")
                yield("http://fixture.test/live/$id.ts")
            }
        }
        val channels = parseM3u(playlist)
        assertEquals(ids, channels.map { it.tvgId }.toSet())
        val bytes = ByteArrayOutputStream()
        GZIPOutputStream(bytes).bufferedWriter().use { xml ->
            xml.write("<tv>")
            for (id in ids + "unknown") {
                for (hour in -3..6) {
                    xml.write("<programme channel=\"$id\" start=\"${time(hour)}\" stop=\"${time(hour + 1)}\"><title>Show $hour</title></programme>")
                }
            }
            xml.write("</tv>")
        }
        val compressed = bytes.toByteArray()
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Encoding", "gzip").setBody(Buffer().write(compressed)))
            val (conn, stream) = httpOpen(server.url("/output/epg?username=fixture&password=fixture").toString())
            val guide = try {
                stream.use { parseEpg(KXmlParser(), it, channels.map { it.tvgId }.toSet(), now, 4) }
            } finally {
                conn.disconnect()
            }
            assertEquals(ids, guide.keys)
            assertEquals(50_000, guide.values.sumOf { it.size })
            assertEquals("Show 0", guide.getValue("chanmesh.10000")[1].title)
        }
    }

    @Test
    fun exactAndPrefixMatchesBeatNumberedEventSlots() = runBlocking {
        val names = (1..80).map { "ESPN+ EVENT $it" } + listOf("ESPN News", "ESPN")
        val channels = names.mapIndexed { i, name -> Channel(i, name, "", "", "", "Sports", "") }
        assertEquals(listOf("ESPN", "ESPN News", "ESPN+ EVENT 1"),
            search(channels, emptyMap(), "espn", adult = false).channels.take(3).map { it.name })
    }

    @Test
    fun boundsAndOrdersLargeLineupSearch() = runBlocking {
        val now = System.currentTimeMillis()
        val channels = ids.mapIndexed { i, id ->
            Channel(i, if (i >= 9_900) "News $i" else "Local News $i", "", id, "",
                if (i == 9_999) "Adult" else "News", "http://fixture.test/live/$id.ts")
        }
        val guide = channels.associate { c ->
            c.tvgId to listOf(Programme(now + (10_000 - c.index) * 1_000L, now + 3_600_000L, "News", ""))
        }
        val result = search(channels, guide, "news", adult = false)
        assertEquals(40, result.channels.size)
        assertEquals("News 9900", result.channels.first().name)
        assertEquals(80, result.shows.size)
        assertEquals(9_998, result.shows.first().first.index)
        assertTrue(result.shows.zipWithNext().all { (a, b) -> a.second.start <= b.second.start })
    }
}

package tv.vanilla.live

import org.junit.Assert.*
import org.junit.Test

class RecoveryProgressTest {
    @Test fun decoderRecoveryKeepsThePinAndNeverChangesOtherSources() {
        val url = "https://example.test/live/room/fixture/1.ts"
        val request = ChannelSourceRequest("unused", url)
        val pin = request.pinned("alternate:1")
        assertEquals("$url?cm_join=fresh", request.decoderRetry(url))
        assertEquals("$pin&cm_join=fresh", request.decoderRetry(pin))
        assertEquals(url, request.streamUrl)
        for (other in listOf("$url?adaptive=720p", "$url?cm_join=fresh", "$pin&extra=1",
            "$url#fragment", url.replace("example.test", "other.test"))) {
            assertEquals(other, request.decoderRetry(other))
        }
        val hls = url.replace(".ts", ".m3u8")
        assertEquals(hls, ChannelSourceRequest("unused",hls).decoderRetry(hls))
        assertTrue(decoderBoundsFailure(java.io.IOException(ArrayIndexOutOfBoundsException())))
        assertFalse(decoderBoundsFailure(java.net.SocketTimeoutException()))
    }
    @Test fun resumedVideoRequiresPositionAndNewFrames() {
        val mark = ProgressMark(1000, 32)
        assertFalse(mark.resumed(ProgressMark(2000, 32)))
        assertFalse(mark.resumed(ProgressMark(1000, 60)))
        assertFalse(mark.resumed(ProgressMark(1100, null)))
        assertTrue(mark.resumed(ProgressMark(1200, 33)))
        assertTrue(ProgressMark(1000, null).resumed(ProgressMark(1200, null)))
    }

    @Test fun avoidedRetryDoesNotConsumeAnAttempt() {
        val budget = LiveRetryBudget()
        assertEquals(1000L, budget.schedule())
        budget.cancelPending()
        repeat(5) {
            assertEquals(2000L, budget.schedule())
            budget.withdraw()
            budget.withdraw()
            assertEquals(1, budget.attempt)
        }
        assertEquals(2000L, budget.schedule())
        budget.cancelPending()
        assertEquals(4000L, budget.schedule())
        budget.cancelPending()
        budget.withdraw()
        assertNull(budget.schedule())
    }
}

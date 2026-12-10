package tv.vanilla.live

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(UnstableApi::class)
class LiveAudioRecoveryTest {
    private val discontinuity = AudioSink.UnexpectedDiscontinuityException(9_658_667, 10_000_000)

    @Test fun repeatedDiscontinuitiesTriggerEarlyReconnectAndCooldown() {
        val recovery = LiveAudioRecovery()
        assertFalse(recovery.shouldReconnect(0, discontinuity))
        assertFalse(recovery.shouldReconnect(680, discontinuity))
        assertTrue(recovery.shouldReconnect(1_360, discontinuity))
        recovery.clearWindow()
        for (now in listOf(2_040L, 2_720L, 3_400L)) assertFalse(recovery.shouldReconnect(now, discontinuity))
        assertFalse(recovery.shouldReconnect(17_000, discontinuity))
        assertFalse(recovery.shouldReconnect(17_680, discontinuity))
        assertTrue(recovery.shouldReconnect(18_360, discontinuity))
    }

    @Test fun ignoresIsolatedDiscontinuitiesAndUnrelatedErrors() {
        val recovery = LiveAudioRecovery()
        assertFalse(recovery.shouldReconnect(0, discontinuity))
        assertFalse(recovery.shouldReconnect(2_000, Exception()))
        assertFalse(recovery.shouldReconnect(6_000, discontinuity))
        assertFalse(recovery.shouldReconnect(7_000, discontinuity))
        recovery.clearWindow()
        assertFalse(recovery.shouldReconnect(8_000, discontinuity))
    }

    @Test fun retuningClearsThePreviousChannelsCooldown() {
        val recovery = LiveAudioRecovery()
        for (now in listOf(1_000L, 2_000L, 3_000L)) recovery.shouldReconnect(now, discontinuity)
        recovery.reset()
        assertFalse(recovery.shouldReconnect(4_000, discontinuity))
        assertFalse(recovery.shouldReconnect(5_000, discontinuity))
        assertTrue(recovery.shouldReconnect(6_000, discontinuity))
    }
}

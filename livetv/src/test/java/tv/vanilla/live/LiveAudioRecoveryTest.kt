package tv.vanilla.live

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveAudioRecoveryTest {
    @Test fun firstAudioSinkErrorTriggersImmediateReconnect() {
        val recovery = LiveAudioRecovery()
        assertTrue(recovery.shouldReconnect(0))
    }

    @Test fun consecutiveAudioSinkErrorsRespectTheCooldown() {
        val recovery = LiveAudioRecovery()
        assertTrue(recovery.shouldReconnect(1_000))
        assertFalse(recovery.shouldReconnect(1_680))
        assertFalse(recovery.shouldReconnect(15_999))
        assertTrue(recovery.shouldReconnect(16_000))
    }

    @Test fun retuningClearsThePreviousChannelsCooldown() {
        val recovery = LiveAudioRecovery()
        assertTrue(recovery.shouldReconnect(1_000))
        recovery.reset()
        assertTrue(recovery.shouldReconnect(4_000))
    }
}

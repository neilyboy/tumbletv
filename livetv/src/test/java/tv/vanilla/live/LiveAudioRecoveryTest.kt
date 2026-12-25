package tv.vanilla.live

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveAudioRecoveryTest {
    private class UnexpectedDiscontinuityException : Exception()

    @Test fun correctedAudioClockDoesNotSpendRetries() {
        val recovery = LiveAudioRecovery()
        repeat(372) { assertFalse(recovery.shouldReconnect(it * 100L, UnexpectedDiscontinuityException())) }
        assertFalse(recovery.shouldReconnect(38_000, Exception(UnexpectedDiscontinuityException())))
        assertTrue(recovery.shouldReconnect(38_001, IllegalStateException()))
    }

    @Test fun repeatedStallsGrowBufferWithoutDelayingRetunes() {
        val c = LiveCushion()
        c.interrupted(0)
        assertTrue(c.extra(false, 0) == 0)
        c.interrupted(20_000)
        c.interrupted(40_000)
        assertTrue(c.extra(false, 40_100) == 4_000)
        assertTrue(c.extra(true, 40_100) == 2_000)
        assertTrue(c.extra(true, 51_000) == 0)
        c.interrupted(150_000)
        assertTrue(c.extra(false, 150_001) == 0)
        c.interrupted(155_000)
        c.reset()
        assertTrue(c.extra(false, 155_001) == 0)
    }

    @Test fun firstHardAudioSinkErrorTriggersImmediateReconnect() {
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

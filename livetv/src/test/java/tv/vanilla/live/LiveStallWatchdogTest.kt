package tv.vanilla.live

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveStallWatchdogTest {
    @Test fun bufferingAfterReadyKeepsTheSameStallWindow() {
        val watchdog = LiveStallWatchdog()
        assertFalse(watchdog.sample(1_000, true, 5_000, 100))
        assertFalse(watchdog.sample(9_000, false, 5_000, 100))
        assertTrue(watchdog.sample(11_000, false, 5_000, 100))
    }

    @Test fun readyWithoutFramesStallsEvenWhenThePositionAdvances() {
        val watchdog = LiveStallWatchdog()
        assertFalse(watchdog.sample(0, true, 0, 0))
        assertFalse(watchdog.sample(9_000, true, 9_000, 0))
        assertTrue(watchdog.sample(10_000, true, 10_000, 0))
    }

    @Test fun readyWithoutPositionProgressStallsEvenWhenFramesAdvance() {
        val watchdog = LiveStallWatchdog()
        assertFalse(watchdog.sample(0, true, 0, 0))
        assertFalse(watchdog.sample(9_000, true, 0, 270))
        assertTrue(watchdog.sample(10_000, true, 0, 300))
    }

    @Test fun audioOnlyDoesNotRequireFramesButStillChecksPosition() {
        val watchdog = LiveStallWatchdog()
        assertFalse(watchdog.sample(0, true, 0, null))
        assertFalse(watchdog.sample(10_000, true, 10_000, null))
        assertTrue(watchdog.sample(20_000, true, 10_000, null))
    }

    @Test fun coldStartsAndRetunesKeepTheStartupAllowance() {
        val watchdog = LiveStallWatchdog()
        assertFalse(watchdog.sample(0, false, 0, null))
        assertFalse(watchdog.sample(19_999, false, 0, null))
        assertTrue(watchdog.sample(20_000, false, 0, null))
        watchdog.reset()
        assertFalse(watchdog.sample(20_000, false, 0, null))
        assertFalse(watchdog.sample(35_000, true, 0, 0))
        assertFalse(watchdog.sample(44_999, true, 0, 0))
        assertTrue(watchdog.sample(45_000, true, 0, 0))
    }
}

package tv.vanilla.live

import org.junit.Assert.*
import org.junit.Test

class GuideNavigationTest {
    @Test fun timerExpandsBeforeReleaseEvenWithoutRemoteRepeats() {
        val key = PreviewBack()
        key.down(100, 0, false)
        assertFalse(key.takeHold(100, 599, 500))
        assertTrue(key.takeHold(100, 600, 500))
        assertTrue(key.active)
        key.down(100, 1, true)
        assertFalse(key.takeHold(100, 650, 500))
        assertNull(key.release(100, 900, 500, false))
        assertFalse(key.active)
    }
    @Test fun markedRepeatWinsOnceAndStaleTimerCannotExpandANewPress() {
        val key = PreviewBack()
        key.down(100, 0, false)
        key.down(100, 1, true)
        assertTrue(key.takeHold(100, 300, 500))
        assertNull(key.release(100, 310, 500, false))
        key.down(400, 0, false)
        assertFalse(key.takeHold(100, 600, 500))
        assertNull(key.release(400, 610, 500, true))
        assertFalse(key.takeHold(400, 900, 500))
    }
    @Test fun backAcceptsMarkedAndTimedHoldsButNotOrphanedOrCancelledReleases() {
        val key = PreviewBack()
        key.down(1, 0, false)
        key.down(1, 1, true)
        assertEquals(true, key.release(1, 30, 500, false))
        assertNull(key.release(1, 40, 500, false))
        key.down(50, 0, false)
        assertEquals(false, key.release(50, 549, 500, false))
        key.down(600, 0, false)
        assertEquals(true, key.release(600, 1100, 500, false))
        key.down(1200, 0, false)
        assertNull(key.release(1200, 1800, 500, true))
        key.down(2000, 1, true)
        assertNull(key.release(2000, 2800, 500, false))
        assertFalse(key.active)
    }
    @Test fun nextTimingIncludesGapsAndNeverCountsDownFromAnArchivedSelection() {
        val live = Programme(0, 120000, "Live", "")
        val next = Programme(180000, 240000, "Next", "")
        assertEquals("in 2 min", nextCountdown(live, next, 60000))
        assertEquals("in 1 min", nextCountdown(live, next.copy(start = 120000), 119999))
        assertNull(nextCountdown(live, next, 120000))
        assertNull(nextCountdown(live, next.copy(start = 100000), 50000))
        assertNull(nextCountdown(null, next, 50000))
    }
    @Test fun singlePendingRecoveryWithBoundedBackoff() {
        val budget = LiveRetryBudget()
        for (delay in listOf(1000L, 2000L, 4000L)) {
            assertEquals(delay, budget.schedule())
            assertNull(budget.schedule())
            assertFalse(budget.take())
            budget.cancelPending()
        }
        assertNull(budget.schedule())
        budget.reset()
        assertEquals(1000L, budget.schedule())
    }
    @Test fun pageKeepsOneRowAndClamps() {
        assertEquals(4,guideJump(0,2,50,5))
        assertEquals(0,guideJump(2,-2,50,6))
        assertEquals(49,guideJump(48,2,50,6))
        assertEquals(9,guideJump(10,-1,50,8))
        assertEquals(1,guideJump(0,2,2,0))
        assertEquals(0,guideJump(0,-2,0,5))
    }
    @Test fun programmeBoundaries() {
        val current = Programme(0L,120000L,"Now","")
        val next = Programme(120000L,180000L,"Next","")
        assertEquals(.5f, guideFraction(current, 60000L)!!, .001f)
        assertNull(guideFraction(current, 120000L))
        assertNull(guideFraction(current.copy(stop = 0L), 0L))
        assertEquals(2L, guideMinutesLeft(current,0L))
        assertEquals(1L, guideMinutesLeft(current,119999L))
        assertNull(guideMinutesLeft(current,120000L))
        assertNull(guideMinutesLeft(current,-1L))
        assertEquals(next,followingProgramme(listOf(next.copy(start=140000L),current,next,next.copy(start=100000L)),current))
        assertNull(followingProgramme(emptyList(),current))
    }
}

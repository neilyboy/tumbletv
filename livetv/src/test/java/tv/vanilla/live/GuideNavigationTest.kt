package tv.vanilla.live

import org.junit.Assert.*
import org.junit.Test

class GuideNavigationTest {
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

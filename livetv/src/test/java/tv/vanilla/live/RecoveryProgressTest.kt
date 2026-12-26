package tv.vanilla.live

import org.junit.Assert.*
import org.junit.Test

class RecoveryProgressTest {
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

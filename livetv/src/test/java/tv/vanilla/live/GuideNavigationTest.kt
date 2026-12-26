package tv.vanilla.live

import org.junit.Assert.*
import org.junit.Test

class GuideNavigationTest {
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
        assertEquals(2L, guideMinutesLeft(current,0L))
        assertEquals(1L, guideMinutesLeft(current,119999L))
        assertNull(guideMinutesLeft(current,120000L))
        assertNull(guideMinutesLeft(current,-1L))
        assertEquals(next,followingProgramme(listOf(next.copy(start=140000L),current,next,next.copy(start=100000L)),current))
        assertNull(followingProgramme(emptyList(),current))
    }
}

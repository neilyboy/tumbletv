package tv.vanilla.live

import org.junit.Assert.*
import org.junit.Test

class SettingsScaleTest {
    @Test fun scalesMoveOneGridLineAndStopAtTheEnds() {
        assertEquals(105, stepInt(100, 1, 70, 145, 5))
        assertEquals(95, stepInt(100, -1, 70, 145, 5))
        assertEquals(145, stepInt(145, 1, 70, 145, 5))
        assertEquals(70, stepInt(70, -1, 70, 145, 5))
        assertEquals(100, stepInt(100, 0, 70, 145, 5))
    }

    @Test fun savedValuesOffTheGridSnapInTheDirectionPressed() {
        assertEquals(64, stepInt(62, 1, 48, 104, 4))
        assertEquals(60, stepInt(62, -1, 48, 104, 4))
        assertEquals(48, stepInt(20, -1, 48, 104, 4))
        assertEquals(104, stepInt(400, 1, 48, 104, 4))
    }

    @Test fun everyOldPresetIsReachableOnTheFinerScale() {
        for (old in listOf(70, 80, 90, 100, 115, 130, 145)) {
            var v = 70
            while (v < old) v = stepInt(v, 1, 70, 145, 5)
            assertEquals(old, v)
        }
    }

    @Test fun choicesWrapBothWays() {
        assertEquals(0, stepChoice(2, 1, 3))
        assertEquals(2, stepChoice(0, -1, 3))
        assertEquals(1, stepChoice(0, 1, 3))
        assertEquals(0, stepChoice(-1, 0, 3))
        assertEquals(0, stepChoice(5, 1, 0))
    }

    @Test fun trackShowsPositionWithinRange() {
        assertEquals(0f, scaleFraction(70, 70, 145), 0f)
        assertEquals(1f, scaleFraction(145, 70, 145), 0f)
        assertEquals(.4f, scaleFraction(100, 70, 145), .0001f)
        assertEquals(0f, scaleFraction(5, 5, 5), 0f)
    }

    @Test fun rowHeightFollowsThePresetUntilItIsFineTuned() {
        assertEquals(62, Look().guideRowDp())
        assertEquals(50, Look(rows = 0, background = "gander slate").guideRowDp())
        assertEquals(76, Look(background = "gander slate").guideRowDp())
        assertEquals(88, Look(background = "gander slate", rowDp = 88).guideRowDp())
    }
}

package tv.vanilla.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.vanilla.live.LivePresentation.Mode

class LivePresentationTest {
    @Test fun guideAndFullscreenReuseThePlayingStream() {
        val live = LivePresentation()
        assertTrue(live.select("channel", "channel", preview = true))
        assertEquals(Mode.Preview, live.mode)
        live.tuned("channel", "channel")
        assertFalse(live.select("channel", "channel", preview = true))
        assertEquals(Mode.Fullscreen, live.mode)
        live.showGuide()
        assertEquals(Mode.Preview, live.mode)
        live.showFullscreen()
        assertEquals(Mode.Fullscreen, live.mode)
        live.showGuide()
        assertFalse(live.select("channel", "channel", preview = true))
    }

    @Test fun tuningAnotherChannelOrExplicitSourceStartsAStream() {
        val live = LivePresentation()
        live.select("first", "pinned", preview = false)
        live.tuned("first", "pinned")
        live.showGuide()
        assertFalse(live.select("first", "first", preview = true))
        assertTrue(live.select("first", "other-source", preview = false))
        assertTrue(live.select("second", "second", preview = true))
        assertEquals(Mode.Preview, live.mode)
        live.tuned("second", "second")
        assertTrue(live.select("second", "second", preview = false, scheduled = true))
        live.clear()
        assertEquals(Mode.Closed, live.mode)
        assertTrue(live.select("second", "second", preview = true))
    }
}

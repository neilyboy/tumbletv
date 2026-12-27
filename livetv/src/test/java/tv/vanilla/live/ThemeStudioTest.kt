package tv.vanilla.live

import org.junit.Assert.*
import org.junit.Test

class ThemeStudioTest {
    @Test fun allCollectionsRoundTripAndWrapBackToCurrent() {
        val look = Look(background = "navy", adult = true, guideHours = 5, scale = .95f, channelColumn = 120)
        val s = ThemeStudio(look)
        assertNull(s.commit(look))
        for (d in collections.values) {
            s.adjust(1)
            assertEquals(d, s.draft)
            assertEquals(d, ThemeDesign.decode(d.encode()))
            assertEquals(look.copy(background = d.base, design = d), s.commit(look))
        }
        s.adjust(1)
        assertNull(s.commit(look))
    }

    @Test fun burstsStayInBoundsAndDoNotArmSave() {
        val s = ThemeStudio(Look())
        repeat(2400) {
            s.pressed = true
            s.move(if (it % 32 < 16) 1 else -1)
            s.adjust(if (it % 3 == 0) -1 else 1)
            assertFalse(s.pressed)
            assertTrue(s.index in 0..14)
            assertTrue(s.value(s.index).isNotBlank())
            assertEquals(s.draft, ThemeDesign.decode(s.draft.encode()))
        }
    }

    @Test fun legacyAndInvalidInputs() {
        val legacy = Look(background = "home", wallOpacity = 65, text = 1.2f)
        val converted = legacy.migrateWallpaper()
        assertEquals("ridge", converted.design?.artwork)
        assertEquals(65, converted.design?.strength)
        assertEquals(legacy.text, converted.text)
        assertNull(ThemeDesign.decode("broken"))
        assertNull(ThemeDesign.decode(ThemeDesign(artwork = "invalid").encode()))
        assertEquals(60, ThemeDesign.decode(ThemeDesign(opacity = -1).encode())?.opacity)
    }

    @Test fun customHueAndSavedDesignAreIndependentOfGander() {
        val start = Look(scene = SceneStyle("orbit","dark","circle","s","left"), background = "gander slate")
        val s = ThemeStudio(start)
        assertNull(s.commit(start))
        s.move(6)
        repeat(72) { s.adjust(1) }
        assertEquals("custom", s.draft.accent)
        assertEquals(150, s.draft.hue)
        val saved = s.commit(start)!!
        assertNull(saved.scene)
        assertEquals("orbit", saved.design?.artwork)
        assertNull(ThemeStudio(saved).commit(saved))
    }
}

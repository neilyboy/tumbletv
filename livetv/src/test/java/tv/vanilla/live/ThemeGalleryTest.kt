package tv.vanilla.live

import org.junit.Assert.*
import org.junit.Test

class ThemeGalleryTest {
    @Test fun rapidMovesNeverEscapeOrChangeTheSavedChoice() {
        val look = Look(background = "gander slate")
        val gallery = ThemeGallery(false, look)
        assertNull(gallery.commit(look))
        repeat(2000) {
            gallery.move(listOf(5, 1, -5, -1, -1, 5)[it % 6])
            assertTrue(gallery.index in gallery.options.indices)
            assertEquals("gander slate", gallery.saved)
        }
        repeat(30) { gallery.move(5) }
        assertEquals(gallery.options.lastIndex, gallery.index)
        repeat(30) { gallery.move(-5) }
        assertEquals(0, gallery.index)
        assertEquals(look.copy(background = "home"), gallery.commit(look))
    }

    @Test fun everyThemeIsReachableAndCurrentChoiceIsANoOp() {
        val look = Look(background = "home", channelColumn = 115)
        val gallery = ThemeGallery(false, look)
        for (name in Look.BACKGROUNDS.keys) {
            gallery.move(1)
            assertEquals(look.copy(background = name), gallery.commit(look))
        }
        repeat(gallery.options.size) { gallery.move(-1) }
        assertNull(gallery.commit(look))
    }

    @Test fun unknownAccentIsPreservedUntilExplicitSelection() {
        val look = Look(accent = "#123456")
        val gallery = ThemeGallery(true, look)
        assertNull(gallery.commit(look))
        gallery.pressed = true
        gallery.move(1)
        assertFalse(gallery.pressed)
        assertEquals(look.copy(accent = ""), gallery.commit(look))
    }
}

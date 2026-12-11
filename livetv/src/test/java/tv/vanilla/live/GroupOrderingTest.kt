package tv.vanilla.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupOrderingTest {
    private val sourceOrder = listOf("Entertainment", "Locals", "News 🗞️", "Movies", "National ABC", "Sports", "UK")

    @Test fun defaultOrderPreservesTheSourcePlaylist() {
        assertEquals(sourceOrder, orderedChannelGroups(sourceOrder, emptyList(), listOf("Sports"), 0, liveGames = true))
    }

    @Test fun profileGroupMatchingIgnoresEmojiAndHierarchyPunctuation() {
        assertEquals(listOf("News 🗞️"), matchingGroups(listOf("News"), sourceOrder))
        assertEquals(listOf("Sports"), matchingGroups(listOf("Sports"), sourceOrder))
    }

    @Test fun exactCategoryNamesBeatFuzzyMatches() {
        val actual = listOf("Fox Sports", "Sports")
        assertEquals(listOf("Sports"), matchingGroups(listOf("Sports"), actual))
    }

    @Test fun liveSportsOrderingIsOptIn() {
        val expected = listOf("Sports", "Entertainment", "Locals", "News 🗞️", "Movies", "National ABC", "UK")
        assertEquals(sourceOrder, orderedChannelGroups(sourceOrder, emptyList(), listOf("Sports"), 1, liveGames = false))
        assertEquals(expected, orderedChannelGroups(sourceOrder, emptyList(), listOf("Sports"), 1, liveGames = true))
        assertEquals(expected, orderedChannelGroups(sourceOrder, emptyList(), listOf("Sports"), 2, liveGames = false))
    }

    @Test fun configuredProfileGroupsStillLeadWhenChosen() {
        val ordered = orderedChannelGroups(sourceOrder, listOf("Movies"), listOf("Sports"), 0, liveGames = false)
        assertEquals("Movies", ordered.first())
        assertEquals(sourceOrder.filter { it != "Movies" }, ordered.drop(1))
    }

    @Test fun localVariantsSupportLegacyAndHierarchicalNames() {
        assertTrue(isLocalVariantGroup("Locals — Illinois"))
        assertTrue(isLocalVariantGroup("US Locals / IL / CBS"))
        assertTrue(isLocalVariantGroup("ChanMesh · US Locals / IL / CBS"))
        assertFalse(isLocalVariantGroup("Locals"))
        assertEquals("Illinois", localGroupState("Locals — Illinois"))
        assertEquals("IL", localGroupState("US Locals / IL / CBS"))
        assertEquals("IL", localGroupState("ChanMesh · US Locals / IL / CBS"))
    }
}

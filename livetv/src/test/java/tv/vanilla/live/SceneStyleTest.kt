package tv.vanilla.live

import org.junit.Assert.*
import org.junit.Test

class SceneStyleTest {
    @Test fun sceneContract() {
        for (scene in listOf("ridge","valley","shore","boreal","sienna","orbit"))
            for (tone in listOf("dark","light","color")) {
                val raw = "$scene:$tone:circle:s:left"
                assertEquals(raw, SceneStyle.decode(raw)?.encode())
            }
        assertNull(SceneStyle.decode("ridge:dark:circle:s:up"))
        assertNull(SceneStyle.decode("unknown:dark:tile:m:right"))
        assertNull(SceneStyle.decode(null))
    }

    @Test fun groupsKeepChannelOrderAndNewCategories() {
        val groups = listOf("News", "US Locals / IL", "News", "US Locals / TN", "New arrivals")
        val channels = parseM3u(sequenceOf("#EXTM3U") + groups.asSequence().flatMapIndexed { i, name ->
            sequenceOf("#EXTINF:-1 group-title=\"$name\",Station $i", "https://example.test/$i.ts")
        })
        val index = guideIndex(channels)
        assertEquals(listOf("News", LOCALS_NATIONAL, "New arrivals"), index.keys.toList())
        assertEquals(listOf("Station 0","Station 2"), index["News"]?.map { it.name })
        assertEquals(2, index[LOCALS_NATIONAL]?.size)
        assertEquals(groups.size, index.values.sumOf { it.size })
    }
}

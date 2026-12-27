package tv.vanilla.live

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily

private val scenes = listOf("none", "ridge", "valley", "shore", "boreal", "sienna", "orbit")
private val tones = listOf("color", "dark", "light")
private val fonts = listOf("Sans", "Serif", "Monospace")
private val sizes = listOf("s", "m", "l")
private val backgrounds = Look.BACKGROUNDS.keys.toList()
private fun String.pretty() = split(" ").joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }

/** Only presentation fields belong here. A preset must never replace a profile or lineup. */
data class ThemeDesign(
    val base: String = "gander slate", val artwork: String = "ridge", val tone: String = "color",
    val strength: Int = 45, val accent: String = "#72EDAF", val hue: Int = 150,
    val panels: String = "auto", val opacity: Int = 95, val radius: Int = 14,
    val font: Int = 0, val contrast: Int = 0, val tiles: Boolean = false, val size: String = "s",
    val left: Boolean = true
) {
    fun encode() = listOf(base, artwork, tone, strength, accent, hue, panels, opacity, radius,
        font, contrast, tiles, size, left).joinToString("|")

    fun chrome() = SceneStyle(artwork, tone, if (tiles) "tile" else "circle", size, if (left) "left" else "right")
    fun tint() = if (accent == "custom") Color.hsv(hue.toFloat(), .65f, 1f) else parseColor(accent, Palette.live)
    fun family() = when (font) { 1 -> FontFamily.Serif; 2 -> FontFamily.Monospace; else -> FontFamily.SansSerif }
    fun ink() = when (contrast) { 1 -> Color.White; 2 -> Color(0xFFFFEAD3); else -> Color(0xFFE7F0EB) }
    fun secondary() = when (contrast) { 1 -> Color(0xFFD6DFE9); 2 -> Color(0xFFCEBBA6); else -> Color(0xFFA6B5BF) }
    fun colors(): Triple<Color, Color, Color> {
        val ground = Look.BACKGROUNDS.getValue(base)
        val cards = Look.BACKGROUNDS[panels] ?: ground
        return Triple(ground.first, cards.second.copy(alpha = opacity / 100f), cards.third.copy(alpha = opacity / 100f))
    }

    companion object {
        fun decode(raw: String?): ThemeDesign? = runCatching {
            val v = raw?.split('|') ?: return null
            require(v.size == 14 && v[0] in backgrounds && v[1] in scenes && v[2] in tones &&
                (v[4] == "custom" || v[4].matches(Regex("#[0-9a-fA-F]{6}"))) &&
                (v[6] == "auto" || v[6] in backgrounds) && v[12] in sizes)
            ThemeDesign(v[0], v[1], v[2], v[3].toInt().coerceIn(0,100), v[4], v[5].toInt().coerceIn(0,355),
                v[6], v[7].toInt().coerceIn(60,100), v[8].toInt().coerceIn(0,28), v[9].toInt().coerceIn(0,2),
                v[10].toInt().coerceIn(0,2), v[11].toBooleanStrict(), v[12], v[13].toBooleanStrict())
        }.getOrNull()
    }
}

internal fun Look.migrateWallpaper() = if (background != "home") this else copy(background = "gander slate",
    design = ThemeDesign(strength = wallOpacity.coerceIn(10,100)))

internal val collections = linkedMapOf(
    "Slate Ridge" to ThemeDesign(tone = "dark", strength = 35),
    "Alpine" to ThemeDesign("gander glacier", "valley", accent = "#68DDFD", radius = 8, tiles = true),
    "Tidewater" to ThemeDesign("ocean", "shore", accent = "#88DED8", radius = 22, opacity = 85),
    "Evergreen" to ThemeDesign("forest", "boreal", accent = "#91E5BC", panels = "teal"),
    "Copper" to ThemeDesign("gander ember", "sienna", accent = "#FFBC91", contrast = 2, font = 1),
    "After Hours" to ThemeDesign("dusk", "orbit", accent = "#CABBFF", radius = 20, opacity = 85),
    "Blackout" to ThemeDesign("oled", "none", opacity = 100, radius = 0, contrast = 1, tiles = true),
    "Scoreboard" to ThemeDesign("navy", "none", accent = "#FFCA28", radius = 4, font = 2, tiles = true, contrast = 1)
)

internal fun Look.studioSeed(): ThemeDesign {
    if (background == "home") return migrateWallpaper().design!!
    return design ?: ThemeDesign(base = background.takeIf { it in backgrounds } ?: "midnight",
        artwork = scene?.scene ?: "none", tone = scene?.tone ?: "color",
        strength = when (scene?.tone) { "dark" -> 30; "light" -> 60; else -> 45 },
        accent = accent.takeIf { background != "gander slate" && it.matches(Regex("#[0-9a-fA-F]{6}")) } ?: "#72EDAF",
        tiles = scene?.shape == "tile", size = scene?.size ?: "m", left = scene?.clock == "left", opacity = 100)
}

internal class ThemeStudio(look: Look) {
    val original = look.studioSeed()
    private val presets = listOf(original) + collections.values
    private val names = listOf("Current") + collections.keys
    private val accents = (Look.ACCENTS.drop(1) + listOf("custom" to "Custom hue") +
        (presets.map { it.accent to it.accent })).distinctBy { it.first }
    val labels = listOf("Collection", "Background", "Artwork", "Art tone", "Art strength",
        "Accent", "Custom hue", "Card color", "Card opacity", "Corners",
        "Typeface", "Text contrast", "Tab shape", "Tab spacing", "Clock")
    var draft by mutableStateOf(original)
        private set
    var index by mutableIntStateOf(0)
        private set
    var pressed = false
    private var preset by mutableIntStateOf(0)
    fun value(row: Int) = with(draft) {
        when (row) {
            0 -> if (this == presets[preset]) names[preset] else "Custom"
            1 -> base.pretty()
            2 -> artwork.pretty()
            3 -> when (tone) { "dark" -> "Mono"; "light" -> "Silver"; else -> "Color" }
            4 -> "$strength%"
            5 -> accents.firstOrNull { it.first == accent }?.second ?: accent
            6 -> "$hue°"
            7 -> panels.pretty()
            8 -> "$opacity%"
            9 -> if (radius == 0) "Square" else "$radius dp"
            10 -> fonts[font]
            11 -> listOf("Natural","High","Warm")[contrast]
            12 -> if (tiles) "Tile" else "Pill"
            13 -> listOf("Compact","Normal","Roomy")[sizes.indexOf(size)]
            else -> if (left) "Left" else "Right"
        }
    }
    fun move(delta: Int) {
        pressed = false
        index = (index + delta).coerceIn(0, labels.lastIndex)
    }
    fun adjust(d: Int) {
        pressed = false
        fun next(list: List<String>, current: String) = list[stepChoice(list.indexOf(current), d, list.size)]
        draft = with(draft) {
            when (index) {
                0 -> { preset = stepChoice(preset, d, presets.size); presets[preset] }
                1 -> copy(base = next(backgrounds, base))
                2 -> copy(artwork = next(scenes, artwork))
                3 -> copy(tone = next(tones, tone))
                4 -> copy(strength = stepInt(strength, d, 0, 100, 5))
                5 -> copy(accent = next(accents.map { it.first }, accent))
                6 -> copy(accent = "custom", hue = (hue + 360 + d * 5) % 360)
                7 -> copy(panels = next(listOf("auto") + backgrounds, panels))
                8 -> copy(opacity = stepInt(opacity, d, 60, 100, 5))
                9 -> copy(radius = stepInt(radius, d, 0, 28, 2))
                10 -> copy(font = stepChoice(font, d, 3))
                11 -> copy(contrast = stepChoice(contrast, d, 3))
                12 -> copy(tiles = !tiles)
                13 -> copy(size = next(sizes, size))
                else -> copy(left = !left)
            }
        }
    }
    fun commit(current: Look): Look? = if (draft == original) null else
        current.copy(design = draft, background = draft.base, scene = null)
}

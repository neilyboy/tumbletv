package tv.vanilla.live

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil.compose.AsyncImage

private fun title(key: String) = when (key) {
    "home" -> "Home wallpaper"
    "oled" -> "OLED black"
    else -> key.split(" ").joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }
}

/** A local cursor only. No timers, palette writes or preference reads during key repeat. */
internal class ThemeGallery(val accents: Boolean, look: Look) {
    val saved = if (accents) look.accent else look.background
    val options = (if (accents) Look.ACCENTS else
        (listOf("home") + Look.BACKGROUNDS.keys).map { it to title(it) }).let { list ->
        if (list.any { it.first == saved }) list else listOf(saved to "Custom") + list
    }
    var index by mutableIntStateOf(options.indexOfFirst { it.first == saved })
        private set
    var pressed = false
    fun move(delta: Int) {
        pressed = false
        index = (index + delta).coerceIn(0, options.lastIndex)
    }
    fun commit(current: Look): Look? {
        val key = options[index].first
        if (key == saved) return null
        return if (accents) current.copy(accent = key) else current.copy(background = key)
    }
}

private val notes = mapOf(
    "home" to "Your launcher artwork, at your wallpaper strength",
    "gander midnight" to "Deep blue with a pine-green glow",
    "gander glacier" to "Cool indigo fading into ice blue",
    "gander ember" to "Charcoal with warm copper edges",
    "gander slate" to "Blue-gray panels with a fixed mint accent",
    "midnight" to "Near black with a soft green tint",
    "oled" to "Black canvas with neutral gray cards",
    "navy" to "Deep blue with denim panels",
    "graphite" to "Neutral charcoal without a color tint",
    "slate" to "Blue-gray panels with your own accent",
    "plum" to "Muted violet with dark purple cards",
    "wine" to "Burgundy with a red undertone",
    "forest" to "Dark spruce with moss-green cards",
    "teal" to "Blue-green with cool petrol panels",
    "espresso" to "Warm brown with cocoa panels",
    "accent glow" to "A soft glow in your accent color",
    "aurora" to "Blue through teal to violet",
    "northern lights" to "Pine green fading to midnight purple",
    "ocean" to "Deep ocean blue fading to black",
    "sunset" to "Berry pink fading to charcoal",
    "ember" to "Burnt orange fading to black",
    "dusk" to "Twilight violet fading to dark blue"
)

@Composable
private fun Label(s: String, size: Int, color: Color = Palette.text, bold: Boolean = false, mod: Modifier = Modifier) {
    Text(s, modifier = mod, fontSize = size.sp, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium)
}

@Composable
internal fun ThemeBrowser(g: ThemeGallery, look: Look, config: String, tick: Int, themed: Boolean) {
    val i = g.index
    val (key, name) = g.options[i]
    val bg = if (g.accents) look.background else key
    val saved = key == g.saved
    val fallback = parseColor(config.takeUnless { it.trim().removePrefix("#").equals("E5484D", true) }.orEmpty(), Palette.live)
    val tint = if (bg == "gander slate") Palette.live else parseColor(if (g.accents) key else look.accent, fallback)
    val (base, card, raised) = Look.BACKGROUNDS[bg] ?: Look.BACKGROUNDS.getValue("midnight")
    val shape = RoundedCornerShape(16.dp)
    val start = (i / 5) * 5
    val end = minOf(start + 5, g.options.size)
    Column(Modifier.fillMaxSize().background(Color(0xFF10171F)).padding(horizontal = 48.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label(if (g.accents) "Accent colors" else "Theme gallery", 30, bold = true, mod = Modifier.weight(1f))
            Label("Current: " + g.options.first { it.first == g.saved }.second, 17, Palette.focus, true)
        }
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            Column(Modifier.weight(.36f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                for (j in start until end) {
                    val (id, label) = g.options[j]
                    val active = i == j
                    val sample = Look.BACKGROUNDS[id] ?: Look.BACKGROUNDS.getValue("midnight")
                    Row(Modifier.fillMaxWidth().weight(1f).clip(shape)
                        .background(if (active) Palette.selected else Color(0xFF1C2530))
                        .border(2.dp, if (active) Palette.focus else Color.Transparent, shape)
                        .padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        val chip = Modifier.width(76.dp).fillMaxHeight().clip(RoundedCornerShape(8.dp))
                        if (g.accents) Box(chip.background(parseColor(id, fallback)))
                        else Box(chip.background(backdrop(Look(background = id), tint, sample.first))) {
                            Box(Modifier.align(Alignment.BottomEnd).fillMaxWidth(.65f).fillMaxHeight(.56f).background(sample.third))
                        }
                        Label(label, 19, if (active) Palette.focus else Palette.text, active, Modifier.weight(1f))
                        if (id == g.saved) Label("Saved", 13, Palette.focus, true)
                    }
                }
                if (end - start < 5) Spacer(Modifier.weight((5 - end + start).toFloat()))
            }
            Column(Modifier.weight(.64f).fillMaxHeight().clip(shape).background(backdrop(Look(background = bg), tint, base))
                .border(1.dp, Color.White.copy(alpha = .21f), shape)) {
                Box(Modifier.fillMaxSize()) {
                    if (bg == "home") AsyncImage("$HOME_WALL?t=$tick", null, Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop, alpha = look.wallOpacity / 100f)
                    else if (saved && look.scene != null) AsyncImage(look.scene.art, null, Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop, alpha = .2f)
                    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Label(if (saved) "CURRENT LOOK" else "PREVIEW ONLY", 14, Palette.focus, true)
                        Label(name, 32, bold = true)
                        Label(if (g.accents) "Progress and details change. Focus stays mint." else notes[key].orEmpty(), 17)
                        Spacer(Modifier.weight(.5f))
                        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                            Label("Guide", 16, Palette.onFocus, true, Modifier.background(Palette.focus, shape).padding(horizontal = 16.dp, vertical = 4.dp))
                            Label("Sports", 16)
                            Label("Movies", 16)
                        }
                        listOf("Stadium Live", "Wild Coast", "Evening News").forEachIndexed { n, show ->
                            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Box(Modifier.weight(.29f).fillMaxHeight().background(raised, shape), contentAlignment = Alignment.Center) {
                                    Label(listOf("SPORT", "NATURE", "NEWS")[n], 15, bold = true)
                                }
                                Box(Modifier.weight(.71f).fillMaxHeight().clip(shape).background(card)
                                    .border(2.dp, if (n == 0) Palette.focus else Color.Transparent, shape).padding(horizontal = 18.dp)) {
                                    Label(show, 18, bold = true, mod = Modifier.align(Alignment.CenterStart))
                                    Box(Modifier.align(Alignment.BottomStart).padding(bottom = 6.dp).fillMaxWidth().height(4.dp).background(lerp(card, Color.White, .18f))) {
                                        Box(Modifier.fillMaxHeight().fillMaxWidth(.7f - n * .23f).background(tint))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label("${i + 1} / ${g.options.size}     Up / Down   Browse     Left / Right   Page", 16, Palette.sub, mod = Modifier.weight(1f))
            Label(if (saved) "OK   Keep current" else if (themed) "OK   Replace Home theme" else "OK   Apply", 16, Palette.focus, true)
            Label("     Back   Cancel", 16)
        }
    }
}

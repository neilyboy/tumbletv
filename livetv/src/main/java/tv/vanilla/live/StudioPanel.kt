package tv.vanilla.live

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.tv.material3.Text
import coil.compose.AsyncImage

/** Bundled art only. The preview and player share the same crop, tone and readability scrim. */
@Composable
internal fun StudioArt(d: ThemeDesign) {
    val image = d.chrome().art
    if (image == 0 || d.strength == 0) return
    val filter = remember(d.tone) {
        if (d.tone == "color") null else ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
    }
    val shade = when (d.tone) { "dark" -> .48f; "light" -> .84f; else -> .75f }
    AsyncImage(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
        alpha = shade * d.strength / 100f, colorFilter = filter)
    val scrim = remember(d.base) {
        val b = Look.BACKGROUNDS.getValue(d.base).first
        Brush.verticalGradient(listOf(b.copy(alpha = .54f), b.copy(alpha = .12f), b.copy(alpha = .72f)))
    }
    Box(Modifier.fillMaxSize().background(scrim))
}

private val muted = Color(0xFFB2BFCE)
private val paper = Color(0xFFF0F4F7)
private val pages = listOf("Scene", "Colors & cards", "Type & navigation")
private val tips = listOf(
    "Choose a starting look. Switching collections replaces the draft.",
    "Choose the color behind the picture and menus.",
    "Choose a built-in scene or None for a clean background.",
    "Color keeps the original hues. Mono and Silver remove color.",
    "Raise the picture level or set it to zero for just the background.",
    "Changes decorative details. Navigation always stays mint.",
    "Fine-tune your own accent in five-degree steps.",
    "Auto matches the background. Pick another palette to mix colors.",
    "Lower the opacity to let the picture show through the cards.",
    "Choose square corners or round them off.",
    "Compare the lettering on the sample guide.",
    "Use High for brighter labels or Warm for softer whites.",
    "Choose pill-shaped or squared navigation tabs.",
    "Compact fits more tabs. Roomy gives each label more space.",
    "Move the clock to either end of the navigation bar."
)

@Composable
private fun Line(str: String, size: Int, color: Color = paper, bold: Boolean = false,
                 mod: Modifier = Modifier, face: FontFamily? = null) {
    Text(str, modifier = mod, color = color, fontSize = size.sp, fontFamily = face, maxLines = 1,
        overflow = TextOverflow.Ellipsis, fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium)
}

@Composable
internal fun StudioPanel(studio: ThemeStudio, themed: Boolean) {
    val density = LocalDensity.current
    // Keep all five controls and the save / cancel legend visible at larger screen scales.
    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF0F161E))) {
        val factor = minOf(1f, maxHeight.value / 520f, maxWidth.value / 1060f).coerceAtLeast(.5f)
        CompositionLocalProvider(LocalDensity provides Density(density.density * factor, density.fontScale.coerceIn(.94f, 1.13f))) {
            StudioContent(studio, themed)
        }
    }
}

@Composable
private fun StudioContent(s: ThemeStudio, themed: Boolean) {
    val d = s.draft
    val row = s.index
    val page = row / 5
    val changed = d != s.original
    val rounded = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxSize().padding(horizontal = 44.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Line("Theme Studio", 30, bold = true, mod = Modifier.weight(1f))
            pages.forEachIndexed { i, name ->
                Line("${i + 1}   $name", 16, if (page == i) Palette.focus else muted, page == i,
                    Modifier.background(if (page == i) Palette.selected else Color.Transparent, rounded).padding(12.dp, 7.dp))
            }
        }
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(26.dp)) {
            Column(Modifier.weight(.38f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                for (i in page * 5 until page * 5 + 5) {
                    val active = i == row
                    val ink = if (active) Palette.focus else paper
                    Row(Modifier.fillMaxWidth().weight(1f).background(if (active) Palette.selected else Color(0xFF1C2632), rounded)
                        .border(2.dp, if (active) Palette.focus else Color.Transparent, rounded).padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Line(s.labels[i], 17, ink, active, Modifier.weight(.43f))
                        Line("‹", 25, ink)
                        Box(Modifier.weight(.57f), contentAlignment = Alignment.Center) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (i == 5 || i == 6) Box(Modifier.size(17.dp).background(d.tint(), RoundedCornerShape(5.dp)))
                                Line(s.value(i), 16, ink, true)
                            }
                        }
                        Line("›", 25, ink)
                    }
                }
                val hint = if (row in 3..4 && d.artwork == "none") "Choose artwork first to see this setting." else tips[row]
                Text(hint, color = muted, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().height(54.dp).padding(top = 4.dp))
            }
            Column(Modifier.weight(.62f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                StudioSample(d, Modifier.fillMaxWidth().weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Line(if (changed) "PREVIEW ONLY" else "CURRENT LOOK", 14, Palette.focus, true)
                    Line(if (changed && themed) "Saving replaces the player’s Gander theme" else s.value(1) + "   /   " + s.value(2), 15, muted, mod = Modifier.weight(1f))
                    val (bg, card, raised) = d.colors()
                    listOf(bg, card, raised, d.tint(), d.ink()).forEach {
                        Box(Modifier.size(28.dp, 18.dp).background(it, RoundedCornerShape(4.dp)).border(1.dp, Color.White.copy(alpha = .2f), RoundedCornerShape(4.dp)))
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Line("${row + 1} / 15      Up / Down   Browse      Left / Right   Adjust", 16, muted, mod = Modifier.weight(1f))
            Line(if (changed) "OK   Save on this TV" else "OK   Keep current", 17, Palette.focus, true)
            Line("      Back   Cancel", 17)
        }
    }
}

@Composable
private fun StudioSample(d: ThemeDesign, mod: Modifier) {
    val (base, card, raised) = d.colors()
    val face = d.family()
    val corners = RoundedCornerShape(d.radius.dp)
    val frame = RoundedCornerShape(18.dp)
    val tab = if (d.tiles) RoundedCornerShape(6.dp) else RoundedCornerShape(50)
    val gap = when (d.size) { "s" -> 8.dp; "l" -> 26.dp; else -> 16.dp }
    val tint = d.tint()
    Box(mod.clip(frame).background(backdrop(Look(background = d.base), tint, base)).border(1.dp, Color.White.copy(alpha = .24f), frame)) {
        StudioArt(d)
        Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gap)) {
                if (d.left) Line("8:12", 15, d.ink(), true, face = face)
                Line("Home", 15, d.secondary(), face = face)
                Line("Guide", 15, Palette.onFocus, true, Modifier.background(Palette.focus, tab).padding(14.dp, 5.dp), face)
                Line("Sports", 15, d.secondary(), face = face)
                Spacer(Modifier.weight(1f))
                if (!d.left) Line("8:12", 15, d.ink(), true, face = face)
            }
            Spacer(Modifier.weight(.55f))
            Line("NOW PLAYING    /    8:00 – 9:00", 13, d.ink(), true, face = face)
            Line("Across the Summit", 28, d.ink(), true, face = face)
            Box(Modifier.fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = .18f))) {
                Box(Modifier.fillMaxWidth(.35f).fillMaxHeight().background(tint))
            }
            listOf("Across the Summit", "Match Night", "Evening Edition").forEachIndexed { n, name ->
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.weight(.28f).fillMaxHeight().background(raised, corners), contentAlignment = Alignment.Center) {
                        Line(listOf("NATURE","SPORT","NEWS")[n], 14, d.ink(), true, face = face)
                    }
                    Box(Modifier.weight(.72f).fillMaxHeight().background(card, corners)
                        .border(2.dp, if (n == 0) Palette.focus else Color.Transparent, corners).padding(horizontal = 16.dp),
                        contentAlignment = Alignment.CenterStart) {
                        Line(name, 17, d.ink(), true, face = face)
                    }
                }
            }
        }
    }
}

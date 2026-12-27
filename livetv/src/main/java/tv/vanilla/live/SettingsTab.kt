@file:OptIn(ExperimentalTvMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package tv.vanilla.live

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private enum class PrefSection(val label: String, val about: String) {
    Display("Display", "Sizes, colors and the background on this TV."),
    Guide("Guide", "How the channel guide is laid out."),
    Home("Home & Sports", "What the Home screen and Game Day show."),
    Playback("Playback & DVR", "Start-up behavior and where recordings are kept."),
    Privacy("Profiles & privacy", "Who is watching and what stays hidden."),
    Sources("Sources", "Playlists and logins used by this TV."),
}

/** One row of Settings. Left and Right change it in place; OK does the obvious thing for its kind. */
private sealed class PrefRow(val id: String, val label: String, val help: String)

/** A fine-grained value on a track. OK restores the default. */
private class PrefScale(id: String, label: String, help: String, val value: Int, val min: Int, val max: Int, val step: Int,
    val show: (Int) -> String, val reset: () -> Unit, val set: (Int) -> Unit) : PrefRow(id, label, help)

/** One of a few named options, wrapping at either end. */
private class PrefChoice(id: String, label: String, help: String, val options: List<String>, val index: Int,
    val pick: (Int) -> Unit) : PrefRow(id, label, help)

private class PrefToggle(id: String, label: String, help: String, val on: Boolean, val onLabel: String = "On",
    val offLabel: String = "Off", val set: (Boolean) -> Unit) : PrefRow(id, label, help)

private class PrefAction(id: String, label: String, help: String, val value: String = "", val swatch: Color? = null,
    val focus: FocusRequester? = null, val run: () -> Unit) : PrefRow(id, label, help)

@Composable
internal fun SettingsTab(a: MainActivity, accent: Color) {
    val l = a.look.value
    var section by rememberSaveable { mutableStateOf(PrefSection.Display) }
    var focusedChip by remember { mutableStateOf<PrefSection?>(null) }
    var rowsFocused by remember { mutableStateOf(false) }
    var current by remember { mutableStateOf<String?>(null) }
    val armed = remember { mutableStateOf<String?>(null) }
    var pick by remember { mutableStateOf<String?>(null) }
    val chips = remember { PrefSection.entries.associateWith { FocusRequester() } }
    val firstRow = remember { FocusRequester() }
    val accReq = remember { FocusRequester() }
    val bgReq = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    a.recTick.intValue
    val groups = remember(a.shownChannels.value) { a.shownChannels.value.map { it.group }.distinct() }
    val rows = prefRows(a, section, l, groups, armed, accReq, bgReq, accent) { pick = it }
    // Move focus off the swatches before removing them, or the key event lands on a detached node.
    val closePicker: () -> Unit = {
        runCatching { (if (pick == "accent") accReq else bgReq).requestFocus() }
        scope.launch { delay(40); pick = null }
    }
    DisposableEffect(Unit) {
        val h: () -> Boolean = {
            when {
                pick != null -> { closePicker(); true }
                rowsFocused -> { runCatching { chips.getValue(section).requestFocus() }; true }
                else -> false
            }
        }
        a.tabBack = h
        onDispose { if (a.tabBack === h) a.tabBack = null }
    }
    DisposableEffect(section) {
        val chip = chips.getValue(section)
        a.tabDown.value = chip
        onDispose { if (a.tabDown.value === chip) a.tabDown.value = null }
    }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 48.dp, end = 48.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.Bottom) {
                Text("Settings", color = Palette.text, fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("Changes apply right away and are saved on this TV", color = Palette.sub, fontSize = 13.sp, maxLines = 1)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 48.dp, vertical = 8.dp).focusRestorer { chips.getValue(section) }.focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrefSection.entries.forEach { s ->
                    val quiet = s == section && focusedChip == null
                    Surface(
                        onClick = { section = s },
                        modifier = Modifier.focusRequester(chips.getValue(s)).onFocusChanged {
                            if (it.isFocused) { focusedChip = s; section = s; current = null; armed.value = null } else if (focusedChip == s) focusedChip = null
                        }.onPreviewKeyEvent { ev ->
                            ev.type == KeyEventType.KeyDown && (ev.key == Key.DirectionRight && s == PrefSection.entries.last() ||
                                ev.key == Key.DirectionLeft && s == PrefSection.entries.first())
                        }.jump(firstRow, null),
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = if (quiet) Palette.selected else Palette.card, focusedContainerColor = Palette.focus,
                            contentColor = if (quiet) Palette.focus else Palette.text, focusedContentColor = Palette.onFocus,
                        ),
                        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
                    ) { Text(s.label, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp)) }
                }
            }
            Row(Modifier.fillMaxSize().padding(start = 42.dp, end = 48.dp, top = 4.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                key(section) {
                    LazyColumn(Modifier.weight(1f).fillMaxHeight().onFocusChanged { rowsFocused = it.hasFocus },
                        contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 48.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(rows, key = { _, r -> r.id }) { i, r ->
                            PrefItem(r, if (i == 0) Modifier.focusRequester(firstRow).jump(null, chips.getValue(section)) else Modifier) { if (current != r.id) armed.value = null; current = r.id }
                        }
                        if (section == PrefSection.Sources) item("lineup") {
                            Text("${a.channels.value.size} channels   ·   ${a.config.value?.feeds()?.joinToString(", ") { it.name } ?: ""}",
                                color = Palette.sub, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 20.dp, top = 6.dp))
                        }
                    }
                }
                PrefHelp(rows.firstOrNull { it.id == current }, section, Modifier.width(340.dp).padding(top = 4.dp))
            }
        }
        pick?.let { what ->
            val cfgAccent = parseColor(a.config.value?.accent ?: "", Palette.live)
            val opts = if (what == "accent") Look.ACCENTS.map { (k, n) -> Triple(k, n, SolidColor(if (k.isBlank()) cfgAccent else parseColor(k, cfgAccent)) as Brush) }
                else listOf(Triple("home", "Home wallpaper", Brush.linearGradient(listOf(lerp(accent, Color.Black, 0.3f), Color(0xFF223A52), Color(0xFF0B0D12))) as Brush)) +
                    Look.BACKGROUNDS.map { (k, t) -> Triple(k, k.replaceFirstChar { it.uppercase() }, backdrop(Look(background = k), accent, t.first)) }
            // Swatches only preview. Nothing is saved, and a theme sent from Home is left alone, until OK picks a different one.
            val saved = remember(what) { if (what == "accent") l.accent else l.background }
            fun Look.with(k: String) = if (what == "accent") copy(accent = k) else copy(background = k, scene = if (k == saved) scene else null)
            DisposableEffect(what) { onDispose { a.endPreview() } }
            Box(Modifier.align(Alignment.TopEnd).padding(top = 16.dp, end = 40.dp)) {
                ColorPicker(if (what == "accent") "Accent color" else "Background", opts, saved, accent,
                    onFocus = { k -> a.previewLook(a.look.value.with(k)) },
                    onPick = { k -> a.endPreview(); if (k != saved) a.setLook(a.look.value.with(k)) },
                    done = closePicker, left = { pick = null })
            }
        }
    }
}

private fun rowHeightLabel(dp: Int): String {
    val name = when {
        dp < 58 -> "Compact"
        dp < 72 -> "Normal"
        dp < 88 -> "Roomy"
        else -> "Large"
    }
    return "$name   ·   $dp"
}

private fun prefRows(a: MainActivity, section: PrefSection, l: Look, groups: List<String>, armed: MutableState<String?>,
                     accReq: FocusRequester, bgReq: FocusRequester, accent: Color, pick: (String) -> Unit): List<PrefRow> {
    val pct = { v: Int -> "$v%" }
    fun look(change: Look.() -> Look) = a.setLook(a.look.value.change())
    val themed = a.homeThemed()
    return when (section) {
        PrefSection.Display -> listOfNotNull(
            PrefScale("scale", "Screen size", "Shrinks or grows everything on screen. Lower it if the edges are cut off; raise it if things look small from the couch.",
                (l.scale * 100).roundToInt(), 70, 145, 5, pct, { look { copy(scale = 1f) } }) { v -> look { copy(scale = v / 100f) } },
            PrefScale("text", "Text size", "Changes lettering only, leaving cards, rows and artwork the same size.",
                (l.text * 100).roundToInt(), 85, 140, 5, pct, { look { copy(text = 1f) } }) { v -> look { copy(text = v / 100f) } },
            if (l.background == "gander slate") PrefAction("accent", "Accent color",
                "Gander Slate always uses mint green. Choose a different background to pick your own accent.", "Mint   ·   part of Gander Slate", accent, accReq, run = {})
            else PrefAction("accent", "Accent color", "Tints progress bars and small details. Remote focus and selection always stay mint green." +
                if (themed) " Picking one here replaces the theme sent from Home." else "",
                Look.ACCENTS.firstOrNull { it.first == l.accent }?.second ?: if (themed) "From Home" else l.accent, accent, accReq) { pick("accent") },
            PrefAction("background", "Background", "The backdrop behind every screen. Moving over a swatch only previews it; OK saves it." +
                if (themed) " Saving a different one replaces the theme sent from Home." else "",
                (if (l.background == "home") "Home wallpaper" else l.background.replaceFirstChar { it.uppercase() }) + if (themed) "   ·   from Home" else "",
                Palette.bg, bgReq) { pick("background") },
            if (l.background == "home") PrefScale("wall", "Wallpaper strength", "How strongly the Home wallpaper shows through behind TumbleTV.",
                l.wallOpacity, 10, 100, 5, pct, { look { copy(wallOpacity = 50) } }) { v -> look { copy(wallOpacity = v) } } else null,
            PrefAction("reset", "Reset appearance", "Returns sizes, colors and guide layout to how TumbleTV first looked." +
                if (themed) " This also drops the theme sent from Home." else "",
                if (armed.value == "reset") "Press OK again to reset" else "") {
                if (armed.value == "reset") { armed.value = null; a.setLook(Look()) } else armed.value = "reset"
            },
        )
        PrefSection.Guide -> {
            val layouts = Look.LAYOUTS.keys.toList()
            listOf(
                PrefChoice("layout", "Guide layout", "Classic is the time grid. River groups what is on now by topic. Surf flips through channels full screen.",
                    Look.LAYOUTS.values.toList(), layouts.indexOf(l.layout).coerceAtLeast(0)) { i -> look { copy(layout = layouts[i]) } },
                PrefScale("hours", "Time shown", "How many hours fit across the grid. Fewer hours give each show more room for its title.",
                    l.guideHours, 1, 6, 1, { if (it == 1) "1 hour" else "$it hours" }, { look { copy(guideHours = 3) } }) { v -> look { copy(guideHours = v) } },
                PrefScale("rowdp", "Row height", "Taller rows are easier to read. Shorter rows fit more channels on screen.",
                    l.guideRowDp(), 48, 104, 4, ::rowHeightLabel, { look { copy(rowDp = 0, rows = 1) } }) { v -> look { copy(rowDp = v) } },
                PrefScale("chancol", "Channel column width", "Room for channel names and logos at the left of the grid.",
                    l.channelColumn, 70, 140, 5, pct, { look { copy(channelColumn = 100) } }) { v -> look { copy(channelColumn = v) } },
                PrefToggle("logos", "Channel logos", "Shows each channel's logo beside its name in the guide.", l.guideLogos) { v -> look { copy(guideLogos = v) } },
                PrefToggle("numbers", "Channel numbers", "Shows channel numbers in the guide and channel list.", l.channelNumbers) { v ->
                    look { copy(channelNumbers = v) }; a.writeGlance() },
                PrefToggle("empty", "Empty event slots", "Event channels with nothing scheduled. Hidden slots return as soon as a game is on.",
                    l.emptySlots, "Shown", "Hidden until a game is on") { v -> look { copy(emptySlots = v) } },
            )
        }
        PrefSection.Home -> {
            val keys = listOf("", "fav") + groups.map { "group:$it" }
            listOf(
                PrefChoice("onnow", "On now row", "Which channels Home lists first: what you watched lately, your favorites, or one guide group.",
                    listOf("Recent and favorites", "Favorites") + groups, keys.indexOf(l.onNow).coerceAtLeast(0)) { i ->
                    look { copy(onNow = keys[i]) }; a.writeGlance() },
                PrefChoice("hero", "Featured game", "The large game banner at the top of Home.", Look.HEROES, l.hero.coerceIn(0, 2)) { i -> look { copy(hero = i) } },
                PrefChoice("ticker", "Score bar while watching", "Live scores along the bottom of full-screen TV.",
                    listOf("Off", "Favorite teams", "All live games"), a.ticker.intValue.coerceIn(0, 2)) { i -> a.setTicker(i) },
                PrefChoice("sportsorder", "Sports category order", "Where the sports groups sit among the guide categories.",
                    listOf("Source playlist order", "First while games are live", "Always first"), a.sportsOrder.intValue.coerceIn(0, 2)) { i -> a.setSportsOrder(i) },
            )
        }
        PrefSection.Playback -> {
            val drives = Recorder.drives(a)
            val paths = listOf("") + drives.map { it.path }
            listOf(
                PrefToggle("resume", "Open on last channel", "Starts playing the channel you watched last as soon as TumbleTV opens.", a.resumeLast.value) { v -> a.setResumeLast(v) },
                PrefChoice("recordto", "Record to", "Where new recordings are made. Server DVR keeps recording while this TV is off.",
                    listOf("This TV", if (a.config.value?.dvr != null) "Server DVR" else "Server DVR (configure it in setup)"),
                    if (a.recordTo.value == "server") 1 else 0) { i -> a.setRecordTo(if (i == 1) "server" else "box") },
                PrefChoice("drive", "Save recordings on", "The drive used for recordings made on this TV.",
                    listOf("Automatic (most free space)") + drives.map { Recorder.driveName(it) },
                    paths.indexOf(a.settings.recordDrive).coerceAtLeast(0)) { i -> a.setRecordDrive(paths[i]) },
            )
        }
        PrefSection.Privacy -> {
            val kids = a.profile.value.kids
            val pin = a.adultPin.value.isNotBlank()
            listOfNotNull(
                PrefAction("profile", "Who's watching", "Switches profile. Each one keeps its own favorites and watch history.", a.profile.value.name) { a.cycleProfile() },
                PrefToggle("adult", "Adult content", "Shows or hides adult channel groups for this profile.", a.showAdult, "Shown",
                    if (kids) "Hidden for ${a.profile.value.name}" else "Hidden") { v -> if (v != a.showAdult) a.toggleAdult() },
                if (kids) null else PrefAction("pin", if (pin) "Remove adult PIN" else "Set adult PIN", "A four-digit PIN asked for before adult content is shown.",
                    if (pin) "On" else "Off") { a.adultPinAction.value = if (pin) MainActivity.AdultPinAction.Remove else MainActivity.AdultPinAction.Set },
            )
        }
        PrefSection.Sources -> buildList {
            val c = a.config.value
            if (c?.m3uUrl?.isNotBlank() == true) add(PrefAction("external", "M3U playlist", "This playlist is managed outside TumbleTV.", "Configured externally") {})
            c?.sources?.forEachIndexed { i, s ->
                val kind = if (s.kind == "xtream") "Xtream" else "M3U"
                add(PrefAction("source:$i", s.name, if (s.fromSetup) "Managed by the setup app. Change it there." else "Press OK twice to remove this source from this TV.",
                    when { s.fromSetup -> "$kind · from setup app"; armed.value == s.m3u() -> "Press OK again to remove"; else -> "$kind · OK to remove" }) {
                    if (!s.fromSetup) { if (armed.value == s.m3u()) { armed.value = null; a.removeSource(s) } else armed.value = s.m3u() }
                })
            }
            add(PrefAction("add-xtream", "Add Xtream Codes login", "Adds a provider with a server address, username and password.") { a.sourceForm.value = "xtream" })
            add(PrefAction("add-m3u", "Add M3U playlist", "Adds a playlist link, with an optional guide link.") { a.sourceForm.value = "m3u" })
            add(PrefAction("reload", "Reload playlist & guide", "Fetches the channel list and guide again now.") { a.reload(true) })
        }
    }
}

@Composable
private fun PrefItem(r: PrefRow, modifier: Modifier, onFocus: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val step: ((Int) -> Unit)? = when (r) {
        is PrefScale -> { { d: Int -> val v = stepInt(r.value, d, r.min, r.max, r.step); if (v != r.value) r.set(v) } }
        is PrefChoice -> { { d: Int -> if (r.options.size > 1) r.pick(stepChoice(r.index, d, r.options.size)) } }
        is PrefToggle -> { { d: Int -> if ((d > 0) != r.on) r.set(d > 0) } }
        is PrefAction -> null
    }
    val click: () -> Unit = when (r) {
        is PrefScale -> r.reset
        is PrefChoice -> { { if (r.options.size > 1) r.pick(stepChoice(r.index, 1, r.options.size)) } }
        is PrefToggle -> { { r.set(!r.on) } }
        is PrefAction -> r.run
    }
    val anchor = (r as? PrefAction)?.focus
    Surface(
        onClick = click,
        modifier = (if (anchor != null) modifier.focusRequester(anchor) else modifier).fillMaxWidth()
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocus() }
            .onPreviewKeyEvent { ev ->
                // Rows with nothing to adjust swallow Left and Right so focus cannot wander up to the top bar.
                if (ev.type != KeyEventType.KeyDown) false
                else if (step == null) ev.key == Key.DirectionLeft || ev.key == Key.DirectionRight
                else when (ev.key) {
                    Key.DirectionLeft -> { step(-1); true }
                    Key.DirectionRight -> { step(1); true }
                    else -> false
                }
            },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Palette.card, focusedContainerColor = Palette.selected, contentColor = Palette.text, focusedContentColor = Palette.text),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Palette.focus))),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.012f),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(r.label, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            when (r) {
                is PrefScale -> PrefStepper(r.show(r.value), focused, r.value > r.min, r.value < r.max, scaleFraction(r.value, r.min, r.max))
                is PrefChoice -> PrefStepper(r.options.getOrElse(r.index) { "" }, focused, r.options.size > 1, r.options.size > 1, null)
                is PrefToggle -> {
                    Text(if (r.on) r.onLabel else r.offLabel, fontSize = 15.sp, color = if (focused) Palette.focus else Palette.sub, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 280.dp))
                    Spacer(Modifier.width(14.dp))
                    PrefSwitch(r.on)
                }
                is PrefAction -> {
                    if (r.swatch != null) {
                        Box(Modifier.size(18.dp).clip(CircleShape).background(r.swatch).border(1.dp, Palette.sub, CircleShape))
                        Spacer(Modifier.width(10.dp))
                    }
                    if (r.value.isNotBlank()) Text(r.value, fontSize = 15.sp, color = if (focused) Palette.focus else Palette.sub, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 300.dp))
                }
            }
        }
    }
}

/** The value between two chevrons, with a track underneath when it sits on a scale. */
@Composable
private fun PrefStepper(value: String, focused: Boolean, less: Boolean, more: Boolean, fraction: Float?) {
    PrefChevron("‹", focused, less)
    Column(Modifier.width(236.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontSize = 16.sp, fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Medium,
            color = if (focused) Palette.focus else Palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (fraction != null) Box(Modifier.padding(top = 6.dp).width(176.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Palette.sub.copy(alpha = .25f))) {
            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(if (focused) Palette.focus else Palette.sub))
        }
    }
    PrefChevron("›", focused, more)
}

@Composable
private fun PrefChevron(glyph: String, focused: Boolean, enabled: Boolean) {
    Text(glyph, fontSize = 26.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(horizontal = 4.dp, vertical = 0.dp).offset(y = (-2).dp),
        color = when { !enabled -> Palette.sub.copy(alpha = .22f); focused -> Palette.focus; else -> Palette.sub.copy(alpha = .6f) })
}

@Composable
private fun PrefSwitch(on: Boolean) {
    Box(Modifier.size(width = 42.dp, height = 24.dp).clip(RoundedCornerShape(50)).background(if (on) Palette.focus else Palette.sub.copy(alpha = .3f)).padding(3.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart) {
        Box(Modifier.size(18.dp).clip(CircleShape).background(if (on) Palette.onFocus else Palette.text))
    }
}

/** What the focused setting does and which remote keys act on it. */
@Composable
private fun PrefHelp(r: PrefRow?, section: PrefSection, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(Palette.card.copy(alpha = .72f)).padding(22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(r?.label ?: section.label, color = Palette.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(r?.help ?: section.about, color = Palette.sub, fontSize = 15.sp)
        Spacer(Modifier.height(4.dp))
        val keys = when (r) {
            is PrefScale -> listOf("Left / Right" to "Adjust", "OK" to "Restore default", "Back" to "Sections")
            is PrefChoice -> listOf("Left / Right" to "Change", "OK" to "Next option", "Back" to "Sections")
            is PrefToggle -> listOf("Left / Right" to "Off / On", "OK" to "Switch", "Back" to "Sections")
            is PrefAction -> listOf("OK" to "Select", "Back" to "Sections")
            null -> listOf("Left / Right" to "Sections", "Down" to "Settings")
        }
        keys.forEach { (k, v) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(k, color = Palette.focus, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.width(112.dp))
                Text(v, color = Palette.text, fontSize = 14.sp, maxLines = 1)
            }
        }
    }
}

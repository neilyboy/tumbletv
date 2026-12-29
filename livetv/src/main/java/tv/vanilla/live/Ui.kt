@file:OptIn(ExperimentalTvMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package tv.vanilla.live

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private enum class Tab(val label: String) { Home("Home"), Sports("Sports"), Guide("Guide"), Favorites("Favorites"), Movies("Movies"), Series("Series"), Search("Search"), Recordings("Recordings"), Settings("Settings") }

/** Tabs that show the small playing preview instead of closing the stream. */
private fun keepsPreview(tab: Tab) = tab == Tab.Guide || tab == Tab.Favorites || tab == Tab.Sports

/** Where Back from full screen lands: the page the channel was opened from when it can keep the preview, else the Guide. */
private fun fullscreenReturnTab(tab: Tab) = if (keepsPreview(tab)) tab else Tab.Guide

private val timeFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a")
fun fmtTime(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(timeFmt)
private fun fmtKickoff(ms: Long): String {
    val z = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    val today = LocalDateTime.now().toLocalDate()
    return when (z.toLocalDate()) {
        today -> z.format(timeFmt)
        today.plusDays(1) -> "Tomorrow " + z.format(timeFmt)
        else -> z.format(DateTimeFormatter.ofPattern("EEE h:mm a"))
    }
}

private fun isFav(g: Game, favs: Set<String>) = g.home.abbr in favs || g.away.abbr in favs

/** Live games first (favorites first), then upcoming within a day, then recent finals. */
private fun sortGames(list: List<Game>, favs: Set<String>): List<Game> {
    fun rank(g: Game) = when (g.state) { "in" -> 0; "pre" -> 1; else -> 2 }
    val day = 86_400_000L
    val now = System.currentTimeMillis()
    return list
        .filter { it.state == "in" || (it.state == "pre" && it.start - now < day) || (it.state == "post" && now - it.start < day / 2) }
        .sortedWith(compareBy<Game>({ rank(it) }, { if (isFav(it, favs)) 0 else 1 }, { it.start }))
}

@Composable
fun LiveApp(a: MainActivity) {
    val c = a.config.value
    val look = a.look.value
    val slate = look.background == "gander slate"
    val accentHex = look.accent.ifBlank { c?.accent.orEmpty() }
    val accent = look.design?.tint() ?: if (slate) Palette.live else parseColor(accentHex.takeUnless { look.accent.isBlank() && it.trim().removePrefix("#").equals("E5484D", ignoreCase = true) }.orEmpty(), Palette.live)
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    val live = a.livePlayback
    val mode = live.presentation.mode
    val fullscreen = mode == LivePresentation.Mode.Fullscreen
    val preview = mode == LivePresentation.Mode.Preview && keepsPreview(tab)
    var previewTop by remember { mutableIntStateOf(0) }
    val spotlight = remember(tab, preview, look.layout) { mutableStateOf<GuideSpotlight?>(null) }
    val tabState = rememberSaveableStateHolder()
    fun pickTab(next: Tab) {
        if (tab != next) a.cancelGameCheck()
        if (mode == LivePresentation.Mode.Preview && !keepsPreview(next)) live.close()
        tab = next
    }
    LaunchedEffect(a.openSeries.value) { if (a.openSeries.value != null) pickTab(Tab.Series) }
    LaunchedEffect(a.searchNow.intValue) { if (a.searchNow.intValue > 0) pickTab(Tab.Search) }
    LaunchedEffect(a.openTab.value) { Tab.entries.firstOrNull { it.name.equals(a.openTab.value, true) }?.let { pickTab(it) }; a.openTab.value = null }
    val tabReq = remember { Tab.entries.associateWith { FocusRequester() } }
    var topFocused by remember { mutableStateOf(false) }
    var lastBack by remember { mutableStateOf(0L) }
    BackHandler(enabled = a.status.value != "setup" && a.pinFor.value == null && a.adultPinAction.value == null && !a.showPicker.value && !a.mvPicker.value && a.streamPickerGame.value == null) {
        if (a.cancelGameCheck()) return@BackHandler
        if (fullscreen) {
            // Back returns to where the channel was opened: the game board keeps its place and the stream keeps playing.
            tab = fullscreenReturnTab(tab)
            live.presentation.showGuide()
            if (tab == Tab.Sports) a.gameRestore.intValue++ else a.guideRestore.intValue++
        } else if (topFocused) {
            val now = System.currentTimeMillis()
            if (now - lastBack < 2_500) a.finish()
            else { lastBack = now; android.widget.Toast.makeText(a, "Press Back again to exit", android.widget.Toast.LENGTH_SHORT).show() }
        } else if (a.tabBack?.invoke() != true) runCatching { tabReq.getValue(tab).requestFocus() }
    }
    val d = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(d.density * look.scale * BASE_SCALE, d.fontScale * look.text)) {
    val scene = look.design?.chrome() ?: look.scene
    val ground = Palette.bg
    Box(Modifier.fillMaxSize().background(remember(look.background, accent, ground) { backdrop(look, accent, ground) })) {
        if (!fullscreen && look.design != null) {
            StudioArt(look.design)
        } else if (scene != null && !fullscreen && !(slate && keepsPreview(tab))) {
            val opacity = when (scene.tone) { "light" -> 0.46f; "color" -> 0.38f; else -> 0.22f }
            val filter = remember(scene.tone) {
                if (scene.tone == "color") null else androidx.compose.ui.graphics.ColorFilter.colorMatrix(
                    androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(0f) })
            }
            AsyncImage(scene.art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = opacity, colorFilter = filter)
            val scrim = remember(ground) { Brush.verticalGradient(listOf(ground.copy(alpha = .67f), ground.copy(alpha = .22f), ground.copy(alpha = .94f))) }
            Box(Modifier.fillMaxSize().background(scrim))
        }
        a.sourceForm.value?.let { SourceForm(a, it, accent) }
        if (a.status.value == "setup") { SetupScreen(a, accent); return@Box }
        a.pinFor.value?.let { p -> PinPad("Enter PIN for ${p.name}", p.pin.length, accent, a::unlock) { a.pinFor.value = null }; return@Box }
        a.adultPinAction.value?.let {
            PinPad(it.title, 4, accent, a::submitAdultPin) { a.adultPinAction.value = null }
            return@Box
        }
        if (a.showPicker.value) { ProfilePicker(a); return@Box }
        if (!fullscreen) Column(Modifier.fillMaxSize()) {
            val tabs = Tab.entries.filter { c?.vodSources?.isNotEmpty() == true || (it != Tab.Movies && it != Tab.Series) }
            TopBar(scene, tabs, tab, accent, a.profile.value, a.profileIndex(), tabReq, a.tabDown.value, { topFocused = it }, { a.cycleProfile() }, ::pickTab)
            if (slate) Box(Modifier.fillMaxWidth().padding(horizontal = 48.dp).height(1.dp).background(Palette.cardFocused))
            val s = a.status.value
            if (s.isNotBlank()) Text(s, color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 16.sp, modifier = Modifier.padding(horizontal = 48.dp, vertical = 4.dp))
            if (preview) Box(Modifier.fillMaxWidth().height(158.dp).onGloballyPositioned {
                previewTop = it.positionInRoot().y.roundToInt()
            }) {
                val focus = spotlight.value
                if (focus != null) Column(Modifier.align(Alignment.CenterStart).padding(end = 336.dp)) {
                    Text("PLAYING   /   " + live.channel?.name.orEmpty() + "     ·     Hold Back for full screen",
                        color = accent, fontFamily = Palette.design?.family(), fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 48.dp))
                    GuideDetails(focus.channel, focus.programme, focus.schedule, focus.now, accent)
                } else Column(Modifier.align(Alignment.CenterStart).padding(start = 48.dp, end = 352.dp)) {
                    val game = live.game.takeIf { tab == Tab.Sports }
                    Text("NOW PLAYING", color = accent, fontFamily = Palette.design?.family(), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text(game?.let { "${it.away.shortName.ifBlank { it.away.abbr }} at ${it.home.shortName.ifBlank { it.home.abbr }}" } ?: live.channel?.name.orEmpty(),
                        color = Palette.text, fontFamily = Palette.design?.family(), fontSize = 26.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (tab == Tab.Sports) listOfNotNull(live.channel?.name.takeIf { game != null }, "Hold Back for full screen", "OK on another game switches").joinToString("   ·   ")
                        else "OK on this channel or hold Back for full screen", color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Crossfade(tab, label = "tab") { t ->
                tabState.SaveableStateProvider(t.name) {
                    when (t) {
                        Tab.Home -> HomeTab(a, c, accent)
                        Tab.Sports -> SportsTab(a, c, accent)
                        Tab.Guide -> when (look.layout) { "river" -> RiverTab(a, c, accent); "surf" -> SurfTab(a, c, accent); else -> GuideTab(a, c, accent, spotlight = spotlight.takeIf { preview && tab == t }) }
                        Tab.Favorites -> GuideTab(a, c, accent, favoritesOnly = true, spotlight = spotlight.takeIf { preview && tab == t })
                        Tab.Movies -> c?.vodSources?.takeIf { it.isNotEmpty() }?.let { VodSources(a, it, false, accent) }
                        Tab.Series -> c?.vodSources?.takeIf { it.isNotEmpty() }?.let { VodSources(a, it, true, accent) }
                        Tab.Recordings -> RecordingsTab(a, accent)
                        Tab.Search -> key(a.profile.value, a.showAdult, c?.vodSources) { SearchTab(a, accent) }
                        Tab.Settings -> SettingsTab(a, accent)
                    }
                }
            }
        }
        if (live.channel != null && (fullscreen || preview)) {
            val video = if (fullscreen) Modifier.fillMaxSize() else Modifier.align(Alignment.TopEnd)
                .offset { IntOffset(-48.dp.roundToPx(), previewTop) }.size(width = 280.dp, height = 158.dp)
            live.Video(video)
            if (fullscreen) live.FullscreenControls()
            else Box(video, contentAlignment = Alignment.Center) { live.Status(Modifier) }
        }
        a.checkingGame.value?.let { label ->
            var visible by remember(label) { mutableStateOf(false) }
            LaunchedEffect(label) { delay(180); visible = true }
            if (visible) Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 36.dp).widthIn(max = 640.dp)
                    .clip(Palette.corners(28)).background(Palette.card)
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(Modifier.size(9.dp).background(accent, CircleShape))
                Text("Checking feeds  ·  $label", color = Palette.text, fontFamily = Palette.design?.family(), fontSize = 16.sp,
                    modifier = Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Back to cancel", color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 14.sp)
            }
        }
        if (a.mvPicker.value) MultiviewPicker(a, accent)
        a.streamPickerGame.value?.let { StreamPicker(a, it, accent) }
        a.sourceChannel.value?.let { ch ->
            ch.sourceRequest()?.let { ChannelSourcesDialog(a, ch, it) { a.sourceChannel.value = null } }
        }
        a.cellMenu.value?.let { (ch, p) -> CellMenu(a, ch, p, accent) }
        a.showRemind.value?.let { (t, ch) -> RemindCard(t, ch.name, accent, Modifier.align(Alignment.BottomEnd)) }
        a.kickoff.value?.let { (g, ch) -> KickoffCard(g, ch.name, accent, Modifier.align(Alignment.BottomEnd)) }
        if (!fullscreen && a.typed.value.isNotEmpty()) {
            Text(
                a.typed.value, color = Palette.text, fontFamily = Palette.design?.family(), fontSize = 44.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 90.dp, end = 48.dp).clip(RoundedCornerShape(14.dp)).background(Palette.card).padding(horizontal = 24.dp, vertical = 10.dp),
            )
        }
    }
    }
}

@Composable
private fun BarClock(compact: Boolean) {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) { while (true) { now = LocalDateTime.now(); delay(60_000L - System.currentTimeMillis() % 60_000L) } }
    Text(now.format(timeFmt), color = if (compact) Palette.text else Palette.sub, fontFamily = Palette.design?.family(), fontSize = if (compact) 15.sp else 20.sp, maxLines = 1)
}

@Composable
private fun TopBar(scene: SceneStyle?, tabs: List<Tab>, tab: Tab, accent: Color, profile: Profile, profileIdx: Int, req: Map<Tab, FocusRequester>, down: FocusRequester?, onFocusIn: (Boolean) -> Unit, onProfile: () -> Unit, onTab: (Tab) -> Unit) {
    val chip = if (scene?.shape == "tile") RoundedCornerShape(7.dp) else RoundedCornerShape(50)
    val inset = when (scene?.size) { "s" -> 9.dp; "l" -> 16.dp; else -> 13.dp }
    Row(
        Modifier.fillMaxWidth().padding(start = 32.dp, end = 32.dp, top = 16.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (scene?.clock == "left") {
            BarClock(true)
            Spacer(Modifier.padding(horizontal = 14.dp).width(1.dp).height(18.dp).background(Palette.sub.copy(alpha = .45f)))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf(12, 21, 15).forEach { h -> Box(Modifier.width(4.dp).height(h.dp).clip(CircleShape).background(accent)) }
        }
        Spacer(Modifier.width(10.dp))
        Text(stringResource(R.string.app_name), color = Palette.text, fontFamily = Palette.design?.family(), fontSize = 20.sp, fontWeight = FontWeight.Black, maxLines = 1)
        Spacer(Modifier.width(16.dp))
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).onFocusChanged { onFocusIn(it.hasFocus) }.focusRestorer { req.getValue(tab) }.focusGroup()) {
        tabs.forEach { t ->
            val selected = t == tab
            Surface(
                onClick = { onTab(t) },
                modifier = Modifier.padding(end = 8.dp).focusRequester(req.getValue(t)).onFocusChanged { if (it.isFocused) onTab(t) }.jump(down, null),
                shape = ClickableSurfaceDefaults.shape(chip),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = if (selected) Palette.selected else Color.Transparent,
                    focusedContainerColor = Palette.focus,
                    contentColor = if (selected) Palette.focus else Palette.sub,
                    focusedContentColor = Palette.onFocus,
                ),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
            ) {
                Column(Modifier.padding(horizontal = inset, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(t.label, fontFamily = Palette.design?.family(), fontSize = 16.sp, maxLines = 1, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
        }
        Spacer(Modifier.width(12.dp))
        Surface(
            onClick = onProfile,
            modifier = Modifier.padding(end = 20.dp),
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
            colors = ClickableSurfaceDefaults.colors(containerColor = Palette.card, focusedContainerColor = Palette.focus, contentColor = Palette.text, focusedContentColor = Palette.onFocus),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
        ) {
            Row(Modifier.padding(start = 5.dp, end = 16.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(profile, profileIdx, 24.dp)
                Spacer(Modifier.width(9.dp))
                Text(profile.name, modifier = Modifier.widthIn(max = 112.dp), fontFamily = Palette.design?.family(), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (scene?.clock != "left") BarClock(scene != null)
    }
}

// ---------------------------------------------------------------- Home

@Composable
private fun HomeTab(a: MainActivity, c: LiveConfig?, accent: Color) {
    val favTeams = c?.favoriteTeams ?: emptySet()
    val profile = a.profile.value
    val look = a.look.value
    val games = remember(a.games.value, c) { sortGames(a.games.value, favTeams) }
    val chans = a.shownChannels.value
    val guide = a.epg.value
    val favs = a.favorites.value
    val sportsOn = profile.sports
    val liveGames = sportsOn && games.any { it.state == "in" }
    // Your teams' games (live, then coming up) get the big cards; with none, the top live game does.
    val featured = if (!sportsOn || look.hero == 0) emptyList() else
        games.filter { (it.state == "in" || it.state == "pre") && isFav(it, favTeams) }.take(8)
            .ifEmpty { listOfNotNull(games.firstOrNull { it.state == "in" }) }
    val hero = featured.firstOrNull()
    val live = if (sportsOn) games.filter { it.state == "in" && it !in featured } else emptyList()
    val upcoming = if (sportsOn) games.filter { it.state == "pre" && it !in featured } else emptyList()
    val sportsKeys = c?.sportsGroupKeywords ?: emptyList()
    val groups = remember(chans) { chans.groupBy { it.group }.filterKeys { !isAdultGroup(it) } }
    val ordered = remember(groups, sportsKeys, profile, a.sportsOrder.intValue, games) {
        orderedChannelGroups(groups.keys.toList(), profile.groups, sportsKeys, a.sportsOrder.intValue, games.any { it.state == "in" })
    }
    val moods by produceState(emptyList<Pair<String, List<Channel>>>(), chans, guide, profile) {
        value = withContext(Dispatchers.Default) {
            profile.keywords.map { it to onNowMatching(chans, guide, it) }.filter { it.second.isNotEmpty() }
        }
    }
    val favChans = remember(chans, favs) { chans.filter { it.name in favs } }
    val recentNames = a.recents.value
    val byName = remember(chans) { chans.associateBy { it.name } }
    val recentChans = remember(byName, recentNames) {
        recentNames.mapNotNull { byName[it] }.filter { !isAdultGroup(it.group) }
    }
    val first = remember { FocusRequester() }
    val listState = rememberLazyListState()
    var homeTop by remember { mutableStateOf(0) }
    LaunchedEffect(homeTop) { if (homeTop > 0) listState.scrollToItem(0) }
    DisposableEffect(Unit) {
        val h: () -> Boolean = { homeTop++; false }
        a.tabBack = h
        onDispose { if (a.tabBack === h) a.tabBack = null }
    }
    var touched by remember { mutableStateOf(false) }
    LaunchedEffect(hero?.id, chans.isNotEmpty(), profile) {
        if (!touched && (hero != null || chans.isNotEmpty())) {
            listState.scrollToItem(0)
            delay(150); runCatching { first.requestFocus() }
        }
    }
    var firstTaken = false
    fun focusFor(): FocusRequester? = if (firstTaken) null else { firstTaken = true; first }

    LazyColumn(state = listState, modifier = Modifier.onPreviewKeyEvent { touched = true; false }, contentPadding = PaddingValues(top = 14.dp, bottom = 56.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
        if (featured.size == 1) { val f = focusFor(); item("hero") { Hero(hero!!, favTeams, accent, look.hero == 1, Modifier.focusRequester(f!!), onLong = { a.gameOptions(hero) }) { a.playGame(hero) } } }
        else if (featured.size > 1) {
            val f = focusFor()
            item("heroes") {
                LazyRow(contentPadding = PaddingValues(horizontal = 48.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    items(featured.size, key = { featured[it].league + featured[it].id }) { i ->
                        val g = featured[i]
                        Hero(g, favTeams, accent, true, if (i == 0) Modifier.focusRequester(f!!) else Modifier, width = 470.dp, onLong = { a.gameOptions(g) }) { a.playGame(g) }
                    }
                }
            }
        }
        if (sportsOn && games.any { it.state == "in" }) item("live") { GameShelf("Live now", live, favTeams, accent, a, multiview = true) { a.playGame(it) } }
        if (a.resume.value.isNotEmpty()) item("resume") { ResumeShelf(a, a.resume.value, accent) }
        if (recentChans.isNotEmpty()) { val f = focusFor(); item("recent") { ChannelShelf(a, "Recently watched", recentChans, guide, accent, f) } }
        if (favChans.isNotEmpty()) { val f = focusFor(); item("favs") { ChannelShelf(a, "Favorite channels", favChans, guide, accent, f) } }
        moods.forEach { (k, list) -> val f = focusFor(); item("m-$k") { ChannelShelf(a, "$k on now", list, guide, accent, f) } }
        if (upcoming.isNotEmpty() && liveGames) item("up") { GameShelf("Coming up", upcoming, favTeams, accent, a) { a.playGame(it) } }
        ordered.forEach { g -> val f = focusFor(); item("g-$g") { ChannelShelf(a, g, groups.getValue(g), guide, accent, f) } }
        if (upcoming.isNotEmpty() && !liveGames) item("up") { GameShelf("Coming up", upcoming, favTeams, accent, a) { a.playGame(it) } }
    }
}

@Composable
private fun Shelf(title: String, content: @Composable () -> Unit) {
    Column {
        Text(title, color = Palette.text, fontFamily = Palette.design?.family(), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 48.dp, bottom = 12.dp))
        content()
    }
}

@Composable
private fun Hero(g: Game, favs: Set<String>, accent: Color, compact: Boolean, modifier: Modifier, width: Dp? = null, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val awayC = parseColor(g.away.color, Palette.card)
    val homeC = parseColor(g.home.color, Palette.card)
    Surface(
        onClick = onClick,
        onLongClick = onLong,
        modifier = (if (width != null) modifier.width(width) else modifier.padding(horizontal = 48.dp).fillMaxWidth()).height(if (compact) 150.dp else 260.dp),
        shape = ClickableSurfaceDefaults.shape(Palette.corners(24)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Palette.card, focusedContainerColor = Palette.card),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Palette.focus))),
        glow = ClickableSurfaceDefaults.glow(focusedGlow = Glow(Palette.focus.copy(alpha = 0.35f), 24.dp)),
    ) {
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(lerp(awayC, Color.Black, 0.35f), lerp(Palette.bg, Color.Black, 0.2f), lerp(homeC, Color.Black, 0.35f)))))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x99000000)))))
        Column(Modifier.fillMaxSize().padding(horizontal = 36.dp, vertical = if (compact) 14.dp else 22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(LEAGUE_LABELS[g.league] ?: g.league.uppercase(), color = Palette.text.copy(alpha = 0.8f), fontFamily = Palette.design?.family(), fontSize = 14.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                if (isFav(g, favs)) { Spacer(Modifier.width(10.dp)); Pill("YOUR TEAM", Color(0x33FFFFFF)) }
                Spacer(Modifier.weight(1f))
                StatusPill(g)
            }
            Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                HeroTeam(g.away, compact, Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(if (width != null) 140.dp else 260.dp)) {
                    if (g.state == "pre") {
                        Text(fmtKickoff(g.start), color = Palette.text, fontFamily = Palette.design?.family(), fontSize = if (compact) 26.sp else 34.sp, fontWeight = FontWeight.SemiBold)
                    } else {
                        Text("${g.away.score}  –  ${g.home.score}", color = Palette.text, fontFamily = Palette.design?.family(), fontSize = if (compact) 38.sp else 56.sp, fontWeight = FontWeight.Bold)
                    }
                }
                HeroTeam(g.home, compact, Modifier.weight(1f))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(g.networks.joinToString("  ·  ").ifBlank { " " }, color = Palette.text.copy(alpha = 0.85f), fontFamily = Palette.design?.family(), fontSize = 15.sp, modifier = Modifier.weight(1f))
                Text(if (g.state == "post") "Final" else "Press OK to watch", color = Palette.text.copy(alpha = 0.7f), fontFamily = Palette.design?.family(), fontSize = 14.sp)
            }
        }
    }
}

@Composable
private fun HeroTeam(t: Team, compact: Boolean, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        AsyncImage(t.logo, t.name, Modifier.size(if (compact) 48.dp else 96.dp))
        Spacer(Modifier.height(if (compact) 4.dp else 8.dp))
        Text(t.shortName.ifBlank { t.abbr }, color = Palette.text, fontFamily = Palette.design?.family(), fontSize = if (compact) 17.sp else 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun Pill(text: String, bg: Color, fg: Color = Palette.text) {
    Text(
        text, color = fg, fontFamily = Palette.design?.family(), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
private fun StatusPill(g: Game) = when (g.state) {
    "in" -> Row(verticalAlignment = Alignment.CenterVertically) {
        Pill("LIVE", Palette.live, Palette.onLive)
        Spacer(Modifier.width(8.dp))
        Text(g.detail, color = Palette.text, fontFamily = Palette.design?.family(), fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
    "pre" -> Pill(fmtKickoff(g.start).uppercase(), Color(0x33FFFFFF))
    else -> Pill(g.detail.uppercase(), Color(0x22FFFFFF), Palette.sub)
}

@Composable
private fun GameShelf(title: String, list: List<Game>, favs: Set<String>, accent: Color, a: MainActivity? = null, multiview: Boolean = false, blind: Boolean = false, board: Boolean = false, onPlay: (Game) -> Unit) {
    val rem = a?.reminders?.value ?: emptySet()
    Shelf(title) {
        LazyRow(contentPadding = PaddingValues(horizontal = 48.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            if (a != null && multiview) item("multiview") { MultiviewCard(MultiviewActivity.MAX, accent) { a.mvPicker.value = true } }
            items(list, key = { gameKey(it) }) { g ->
                val channels = a?.shownChannels?.value
                val epg = a?.epg?.value
                val aliases = a?.config?.value?.networkAliases.orEmpty()
                val reported = a?.reportedFeeds(g).orEmpty()
                val found by produceState<List<GameStreamCandidate>>(emptyList(), gameKey(g), g.state, g.networks, channels, epg, aliases, reported) {
                    value = emptyList()
                    if (!channels.isNullOrEmpty() && epg != null && g.state != "post") {
                        delay(160)
                        val scan = withContext(Dispatchers.Default) { a!!.gameScans.results(g, channels, epg, aliases) }
                        value = splitWrongFeeds(scan.rows, reported).first
                    }
                }
                val match = found.firstOrNull()
                // The card may only promise what a press would open: feeds the guide confirms right now.
                val checked = if (g.state == "in") checkedFeeds(found, reported, System.currentTimeMillis()) else emptyList()
                val route = when {
                    checked.size > 1 -> g.networks.firstOrNull { it.isNotBlank() }.orEmpty()
                    else -> gameRouteLabel(g.networks, checked)
                }
                // Coming back from full screen puts focus on the game that was opened.
                val back = remember { FocusRequester() }
                val returning = a != null && board && a.returnGame.value == gameKey(g)
                if (returning) LaunchedEffect(a!!.gameRestore.intValue) {
                    if (a.gameRestore.intValue > 0) { delay(140); runCatching { back.requestFocus() }; a.gameRestore.intValue = 0 }
                }
                GameCard(g, favs, accent, if (returning) Modifier.focusRequester(back) else Modifier, gameKey(g) in rem, { a?.toggleReminder(g) },
                    (if (checked.size > 1) null else checked.firstOrNull() ?: match)?.channel?.logo.orEmpty(), blind, board, match, route, checked.size) { onPlay(g) }
            }
        }
    }
}

@Composable
private fun GameCard(g: Game, favs: Set<String>, accent: Color, modifier: Modifier, reminded: Boolean = false, onLong: (() -> Unit)? = null, logo: String = "", blind: Boolean = false, board: Boolean = false, match: GameStreamCandidate? = null, confirmedRoute: String? = null, checkedCount: Int = 0, onClick: () -> Unit) {
    val awayC = parseColor(g.away.color, Palette.card)
    val homeC = parseColor(g.home.color, Palette.card)
    val showScore = !blind && g.state != "pre"
    var longOk by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        onLongClick = onLong,
        modifier = modifier.size(width = if (board) 390.dp else 330.dp, height = if (board) 204.dp else 176.dp).onPreviewKeyEvent { ev ->
            if (onLong == null || (ev.key != Key.DirectionCenter && ev.key != Key.Enter && ev.key != Key.NumPadEnter)) false
            else if (ev.type == KeyEventType.KeyDown && ev.nativeKeyEvent.repeatCount == 1) { longOk = true; onLong(); true }
            else if (ev.type == KeyEventType.KeyUp && longOk) { longOk = false; true }
            else false
        },
        shape = ClickableSurfaceDefaults.shape(Palette.corners(18)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Palette.card, focusedContainerColor = Palette.card),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.07f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Palette.focus))),
        glow = ClickableSurfaceDefaults.glow(focusedGlow = Glow(Palette.focus.copy(alpha = 0.3f), 16.dp)),
    ) {
        Box(Modifier.fillMaxSize().background(Brush.linearGradient(if (board)
            listOf(Palette.cardFocused, Palette.card)
            else listOf(lerp(awayC, Color.Black, 0.45f), lerp(homeC, Color.Black, 0.45f)))))
        Box(Modifier.fillMaxSize().background(if (board) Color.Transparent else Color(0x40000000)))
        Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(LEAGUE_LABELS[g.league] ?: g.league.uppercase(), color = Palette.text.copy(alpha = 0.8f), fontFamily = Palette.design?.family(), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                if (isFav(g, favs)) { Spacer(Modifier.width(6.dp)); Text("★", color = Color(0xFFFFD166), fontFamily = Palette.design?.family(), fontSize = 13.sp) }
                Spacer(Modifier.weight(1f))
                if (blind && g.state != "pre") Pill(if (g.state == "in") "LIVE" else "FINAL", Palette.card)
                else StatusPill(g)
            }
            Spacer(Modifier.weight(1f))
            CardTeam(g.away, showScore, showScore && g.state == "post" && (g.away.score.toIntOrNull() ?: 0) < (g.home.score.toIntOrNull() ?: 0))
            Spacer(Modifier.height(8.dp))
            CardTeam(g.home, showScore, showScore && g.state == "post" && (g.home.score.toIntOrNull() ?: 0) < (g.away.score.toIntOrNull() ?: 0))
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (checkedCount > 0) {
                    Pill("$checkedCount EPG", Palette.live.copy(alpha = .14f), Palette.live)
                    Spacer(Modifier.width(8.dp))
                } else if (logo.isNotBlank()) {
                    AsyncImage(logo, null, Modifier.size(width = 28.dp, height = 16.dp), contentScale = ContentScale.Fit)
                    Spacer(Modifier.width(6.dp))
                }
                val route = confirmedRoute
                    ?: if (board && g.state == "in" && match != null) "Possible  /  " + match.channel.name
                    else g.networks.joinToString(" · ").ifBlank { " " }
                Text(route, color = Palette.text.copy(alpha = .86f), fontFamily = Palette.design?.family(), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (reminded) Text("REMINDER ON", color = accent, fontFamily = Palette.design?.family(), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                else if (onLong != null) Text(if (g.state == "pre") "Hold OK: remind" else "Hold OK: feeds", color = Palette.text.copy(alpha = .72f), fontFamily = Palette.design?.family(), fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun CardTeam(t: Team, showScore: Boolean, dim: Boolean) {
    val col = if (dim) Palette.text.copy(alpha = 0.55f) else Palette.text
    Row(verticalAlignment = Alignment.CenterVertically) {
        AsyncImage(t.logo, null, Modifier.size(34.dp))
        Spacer(Modifier.width(12.dp))
        Text(t.shortName.ifBlank { t.abbr }, color = col, fontFamily = Palette.design?.family(), fontSize = 19.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f), maxLines = 1)
        if (showScore) Text(t.score, color = col, fontFamily = Palette.design?.family(), fontSize = 26.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ChannelShelf(a: MainActivity, title: String, list: List<Channel>, guide: Map<String, List<Programme>>, accent: Color, focus: FocusRequester?, showGroup: Boolean = false) {
    Shelf("$title  ·  ${list.size}") {
        LazyRow(contentPadding = PaddingValues(horizontal = 48.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            items(list, key = { it.index }) { ch ->
                ChannelCard(a, ch, guide[ch.tvgId], accent, if (focus != null && ch === list.first()) Modifier.focusRequester(focus) else Modifier, showGroup)
            }
        }
    }
}

@Composable
internal fun ChannelCard(a: MainActivity, ch: Channel, progs: List<Programme>?, accent: Color, modifier: Modifier, showGroup: Boolean = false, preview: Boolean = false, guideTime: Long = 0L) {
    val (now, next) = nowNext(progs)
    val previous = if (preview) Catchup.latestPast(ch, progs, guideTime) else null
    val fav = ch.name in a.favorites.value
    Surface(
        onClick = { if (preview) a.preview(ch) else a.play(ch) },
        onLongClick = { if (preview) a.cellMenu.value = ch to now else a.channelAction(ch) },
        modifier = modifier.size(width = 250.dp, height = if (preview) 168.dp else 150.dp),
        shape = ClickableSurfaceDefaults.shape(Palette.corners(16)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Palette.card, focusedContainerColor = Palette.selected),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.07f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Palette.focus))),
    ) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().height(78.dp).background(if (Palette.design == null) Color(0xFF1E2230) else Palette.cardFocused), contentAlignment = Alignment.Center) {
                var logoFailed by remember(ch.logo) { mutableStateOf(false) }
                Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (preview && Catchup.supports(ch)) CatchupBadge("Channel has catch-up")
                    if (ch.logo.isNotBlank() && !logoFailed) AsyncImage(ch.logo, ch.name, Modifier.height(48.dp).width(140.dp), contentScale = ContentScale.Fit, onError = { logoFailed = true })
                    else Text(ch.name, color = Palette.text, fontFamily = Palette.design?.family(), fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(Modifier.align(Alignment.TopStart).padding(8.dp)) {
                    if (a.look.value.channelNumbers && ch.number.isNotBlank()) Text(ch.number, color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                if (fav) Text("★", color = Color(0xFFFFD166), fontFamily = Palette.design?.family(), fontSize = 14.sp, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp))
            }
            Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(now?.title ?: ch.name, color = Palette.text, fontFamily = Palette.design?.family(), fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(next?.let { "Next: ${it.title}" } ?: if (now != null) ch.name else " ", color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (previous != null) PastProgrammeLabel("Previous: ${previous.title}")
                if (showGroup) Text(ch.group, color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.weight(1f))
                if (now != null) ProgressBar(now, accent)
            }
        }
    }
}

@Composable
internal fun CatchupBadge(label: String, color: Color = Color(0xFF8DE5B4)) {
    Text("↺", color = color, fontFamily = Palette.design?.family(), fontSize = 14.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(end = 5.dp).clearAndSetSemantics { contentDescription = label })
}

@Composable
internal fun PastProgrammeLabel(title: String, color: Color = Palette.sub) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CatchupBadge("Available on catch-up", color)
        Text(title, color = color, fontFamily = Palette.design?.family(), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun ProgressBar(p: Programme, accent: Color) {
    val frac = ((System.currentTimeMillis() - p.start).toFloat() / (p.stop - p.start).coerceAtLeast(1)).coerceIn(0f, 1f)
    Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x33FFFFFF))) {
        Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(accent))
    }
}

// ---------------------------------------------------------------- Sports

@Composable
private fun SportsTab(a: MainActivity, c: LiveConfig?, accent: Color) {
    val games = a.games.value
    val favs = c?.favoriteTeams.orEmpty()
    val reminders = a.reminders.value
    var lane by rememberSaveable { mutableStateOf(GameLane.All) }
    var blind by rememberSaveable { mutableStateOf(false) }
    val board = remember(games, c, reminders, lane) {
        gameBoard(games, c?.leagues.orEmpty(), favs, reminders, lane)
    }
    val live = games.count { it.state == "in" }
    val next = games.filter { it.state == "pre" }.minByOrNull { it.start }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 48.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Game day", color = Palette.text, fontFamily = Palette.design?.family(), fontSize = 36.sp, fontWeight = FontWeight.Bold)
                Text(listOfNotNull("$live live", guideNotice(a.guideLoading.value, a.epg.value.isEmpty()), next?.let { "Next   ${it.away.abbr} at ${it.home.abbr}   ${fmtKickoff(it.start)}" }).joinToString("    /    "),
                    fontFamily = Palette.design?.family(), fontSize = 17.sp, color = Palette.sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            BoardAction(if (blind) "Show scores" else "Hide scores", blind, accent) {
                if (lane == GameLane.Close) lane = GameLane.Live
                blind = !blind
            }
            if (a.shownChannels.value.size >= 2) BoardAction("Multiview", false, accent) { a.mvPicker.value = true }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 48.dp, vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(GameLane.entries.filterNot { blind && it == GameLane.Close }, key = { it.name }) { option ->
                BoardAction(option.label, lane == option, accent) { lane = option }
            }
        }
        if (lane == GameLane.Guide || (games.isEmpty() && lane == GameLane.All)) {
            LocalSportsBoard(a, c, accent)
        } else if (board.isEmpty()) {
            Column(Modifier.padding(48.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(when {
                    games.isEmpty() -> "No scheduled games. Browse the sports channels in Guide."
                    lane == GameLane.Alerts -> "Hold OK on an upcoming game to set a reminder."
                    lane == GameLane.Teams -> "No games for your favorite teams on this schedule."
                    else -> "No games match this filter right now."
                }, color = Palette.text, fontFamily = Palette.design?.family(), fontSize = 18.sp)
                BoardAction(if (games.isEmpty()) "Open guide" else "All games", false, accent) {
                    if (games.isEmpty()) a.openTab.value = "Guide" else lane = GameLane.All
                }
            }
        } else key(lane) {
            LazyColumn(contentPadding = PaddingValues(top = 14.dp, bottom = 56.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
                board.forEach { (league, list) ->
                    item(league) {
                        val count = list.count { it.state == "in" }
                        GameShelf((LEAGUE_LABELS[league] ?: league.uppercase()) + if (count > 0) "   /   $count live" else "",
                            list, favs, accent, a, blind = blind, board = true) { game ->
                            when (game.state) {
                                "pre" -> a.toggleReminder(game)
                                else -> a.playGame(game)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalSportsBoard(a: MainActivity, c: LiveConfig?, accent: Color) {
    val channels = a.shownChannels.value
    val guide = a.epg.value
    val keywords = c?.sportsGroupKeywords ?: listOf("sport")
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(60_000); now = System.currentTimeMillis() } }
    val local by produceState<List<LocalEvent>?>(null, channels, guide, keywords, now) {
        value = withContext(Dispatchers.Default) { localSports(channels, guide, keywords, now) }
    }
    val events = local.orEmpty()
    var remindTick by remember { mutableIntStateOf(0) }
    LazyColumn(contentPadding = PaddingValues(horizontal = 48.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)) {
        item {
            Text(when {
                local == null -> "Reading the saved guide…"
                events.isEmpty() -> "No sports listings in the next six hours."
                else -> "On TV   /   Next six hours     ·     OK to watch or set a reminder"
            }, color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 15.sp, modifier = Modifier.padding(bottom = 6.dp))
        }
        if (events.isEmpty()) item {
            BoardAction("Browse all channels", false, accent) { a.openTab.value = "Guide" }
        }
        items(events, key = { "${it.channel.index}:${it.show.start}:${it.show.title}" }) { event ->
            val (ch, p) = event
            val playing = p.start <= now
            val reminded = remember(ch, p, remindTick) { !playing && a.hasShowReminder(ch, p) }
            Surface(onClick = {
                val instant = System.currentTimeMillis()
                when {
                    instant >= p.stop || ch !in a.shownChannels.value -> now = instant
                    instant >= p.start -> a.play(ch)
                    else -> { a.toggleShowReminder(ch, p); remindTick++ }
                }
            }, onLongClick = { if (ch in a.shownChannels.value) a.cellMenu.value = ch to p },
                modifier = Modifier.fillMaxWidth().height(74.dp),
                shape = ClickableSurfaceDefaults.shape(Palette.corners(16)),
                colors = ClickableSurfaceDefaults.colors(containerColor = Palette.card, focusedContainerColor = Palette.focus,
                    contentColor = Palette.text, focusedContentColor = Palette.onFocus),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1.018f)) {
                Row(Modifier.fillMaxSize().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(if (playing) "ON NOW" else fmtTime(p.start), fontFamily = Palette.design?.family(), fontSize = 14.sp,
                        fontWeight = FontWeight.Bold, modifier = Modifier.width(88.dp))
                    AsyncImage(ch.logo, null, Modifier.size(38.dp), contentScale = ContentScale.Fit)
                    Column(Modifier.weight(1f)) {
                        Text(p.title, fontFamily = Palette.design?.family(), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(ch.name, fontFamily = Palette.design?.family(), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(if (playing) "${guideMinutesLeft(p, now)} min left" else if (reminded) "Reminder on" else "Remind me",
                        fontFamily = Palette.design?.family(), fontSize = 14.sp)
                }
            }
        }
    }
}

@Composable
private fun BoardAction(label: String, selected: Boolean, accent: Color, modifier: Modifier = Modifier, click: () -> Unit) {
    Surface(onClick = click, modifier = modifier, shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(containerColor = if (selected) Palette.selected else Palette.card,
            focusedContainerColor = Palette.focus, contentColor = if (selected) Palette.focus else Palette.text,
            focusedContentColor = Palette.onFocus),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Palette.focus)))) {
        Text(label, fontFamily = Palette.design?.family(), fontSize = 14.sp, maxLines = 1, fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 15.dp, vertical = 8.dp))
    }
}

// ---------------------------------------------------------------- Guide

private data class GuideSpotlight(val channel: Channel?, val programme: Programme?, val schedule: List<Programme>, val now: Long)

@Composable
private fun GuideTab(a: MainActivity, c: LiveConfig?, accent: Color, favoritesOnly: Boolean = false, spotlight: MutableState<GuideSpotlight?>? = null) {
    val chans = a.shownChannels.value
    val guide = a.epg.value
    val favs = a.favorites.value
    val sportsKeys = c?.sportsGroupKeywords ?: emptyList()
    val profile = a.profile.value
    val showAdult = a.showAdult
    if (favoritesOnly && favs.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(48.dp)) {
            Text("No favorites yet", color = Palette.text, fontFamily = Palette.design?.family(), fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Text("Hold OK on any channel in Home, Guide or Search to add it here.", color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 15.sp, modifier = Modifier.padding(top = 8.dp))
        }
        return
    }
    val index = remember(chans) { guideIndex(chans) }
    val groupNames = remember(index, favs.isNotEmpty(), profile, showAdult, favoritesOnly, a.sportsOrder.intValue, a.games.value.any { it.state == "in" }, sportsKeys) {
        if (favoritesOnly) return@remember listOf("★ Favorites")
        val all = index.keys.filter { showAdult || !isAdultGroup(it) }
        val ordered = orderedChannelGroups(all, profile.groups, sportsKeys, a.sportsOrder.intValue, a.games.value.any { it.state == "in" })
        val list = buildList {
            if (favs.isNotEmpty()) add("★ Favorites")
            addAll(ordered)
        }.toMutableList()
        if (LOCALS_NATIONAL in list && "Locals" in list) { list.remove(LOCALS_NATIONAL); list.add(list.indexOf("Locals") + 1, LOCALS_NATIONAL) }
        list
    }
    var group by rememberSaveable { mutableStateOf<String?>(null) }
    val lastUrl = a.lastChannelUrl()
    val lastGroup = remember(chans,lastUrl) { chans.firstOrNull { it.url == lastUrl }?.group?.let { if (isLocalVariantGroup(it)) LOCALS_NATIONAL else it } }
    val selected = group?.takeIf { it in groupNames } ?: lastGroup?.takeIf { it in groupNames } ?: groupNames.firstOrNull()
    var locNet by rememberSaveable { mutableStateOf<String?>(null) }
    var locState by rememberSaveable { mutableStateOf<String?>(null) }
    val nationals = index[LOCALS_NATIONAL].orEmpty()
    val networks = remember(nationals) { nationals.mapNotNull { localNetwork(it.name) }.distinct().sortedBy { LOCAL_NETWORKS.indexOf(it) } }
    val states = remember(nationals) { nationals.mapNotNull { localGroupState(it.group) }.distinct().sorted() }
    var letter by rememberSaveable(selected) { mutableStateOf<String?>(null) }
    val groupRows = remember(chans, selected, favs, locNet, locState) {
        when (selected) {
            "★ Favorites" -> chans.filter { it.name in favs }
            LOCALS_NATIONAL -> nationals.filter { (locNet == null || localNetwork(it.name) == locNet) && (locState == null || localGroupState(it.group) == locState) }
            else -> index[selected].orEmpty()
        }
    }
    // Big groups (24/7 and the like) get an A–Z row; the letter skips prefixes such as "24/7".
    val letters = remember(groupRows, selected) {
        if (selected == LOCALS_NATIONAL || groupRows.size < 60) emptyList() else groupRows.map { titleLetter(it.name) }.distinct().sorted()
    }
    val rows = remember(groupRows, letter) {
        if (letter == null) groupRows else groupRows.filter { titleLetter(it.name) == letter }.sortedBy { titleKey(it.name) }
    }
    val azFocus = remember { FocusRequester() }
    var showLetters by rememberSaveable(selected) { mutableStateOf(false) }
    val expanded = letters.isNotEmpty() && showLetters
    // Highlighting a group chip loads its channels after a short pause, without pressing OK.
    var focusedGroup by remember { mutableStateOf<String?>(null) }
    var hovered by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(hovered) { val h = hovered ?: return@LaunchedEffect; delay(400); group = h }
    val nowFocus = remember { FocusRequester() }
    val netFocus = remember { FocusRequester() }
    val stateFocus = remember { FocusRequester() }
    // Down from the chips lands on what's on now in the first row, not wherever the cursor lines up.
    val downToNow = Modifier.onPreviewKeyEvent { ev ->
        if (ev.key == Key.DirectionDown && ev.type == KeyEventType.KeyDown && rows.isNotEmpty()) runCatching { nowFocus.requestFocus(); true }.getOrDefault(false) else false
    }
    var focusedProg by remember(selected, letter, locNet, locState) { mutableStateOf<Pair<Channel, Programme?>?>(null) }
    val gridState = rememberLazyListState()
    val chipFocus = remember { FocusRequester() }
    val controls = remember { FocusRequester() }
    var picking by remember { mutableStateOf<Long?>(null) }
    var editTime by remember { mutableStateOf(false) }
    var confirmJump by remember { mutableStateOf(false) }
    // Controls stay composed even when scrolled; categories have their own lazy viewport.
    var chipOn by remember { mutableStateOf(false) }
    val chipUp = chipFocus.takeIf { chipOn }
    DisposableEffect(controls) { a.tabDown.value = controls; onDispose { if (a.tabDown.value === controls) a.tabDown.value = null } }
    var gridFocused by remember { mutableStateOf(false) }
    var previousGroup by rememberSaveable { mutableStateOf(selected) }
    var previousLetter by rememberSaveable { mutableStateOf(letter) }
    var previousNetwork by rememberSaveable { mutableStateOf(locNet) }
    var previousState by rememberSaveable { mutableStateOf(locState) }
    LaunchedEffect(selected, letter, locNet, locState) {
        if (previousGroup != selected || previousLetter != letter || previousNetwork != locNet || previousState != locState) gridState.scrollToItem(0)
        previousNetwork = locNet
        previousState = locState
        previousGroup = selected
        previousLetter = letter
    }
    var guideTime by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // Left from the first show / Right from the last moves the timeline by half an hour (back up to a week for catch-up).
    // A picked slot is absolute, so it does not drift forward when the live clock ticks.
    var fixedSlot by rememberSaveable { mutableStateOf<Long?>(null) }
    val windowStart = fixedSlot ?: guideSlot(guideTime)
    var timeAnchor by rememberSaveable { mutableLongStateOf(windowStart) }
    fun goTo(target: Long?) {
        guideTime = System.currentTimeMillis()
        fixedSlot = target?.let { guideBound(it, guideTime) }?.takeUnless { it == guideSlot(guideTime) }
        timeAnchor = fixedSlot ?: guideTime
        focusedProg = null
        picking = null
    }
    val shift: (Int) -> Unit = { d ->
        val before = fixedSlot ?: guideSlot(guideTime)
        val after = guideBound(before + d * GUIDE_STEP, guideTime)
        fixedSlot = after.takeUnless { it == guideSlot(guideTime) }
        timeAnchor += after - before
    }
    LaunchedEffect(Unit) { while (true) { delay(30_000); guideTime = System.currentTimeMillis() } }
    val look = a.look.value
    val windowMs = look.guideHours * 3_600_000L

    // Compose hands focus to the nearest cell geometry. Keep the row list in state instead:
    // returning from playback and vertical channel movement can then choose the exact programme time.
    var rowSnapshot by remember { mutableStateOf(rows) }
    SideEffect { rowSnapshot = rows }
    val playingUrl = lastUrl
    val returnFocusIndex = remember(rows, playingUrl) { rows.indexOfFirst { it.url == playingUrl } }
    val returnFocus = remember { FocusRequester() }
    var verticalTargetRow by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(a.guideRestore.intValue) {
        if (a.guideRestore.intValue == 0) return@LaunchedEffect
        val url = a.lastChannelUrl()
        val playing = chans.firstOrNull { it.url == url }
        fixedSlot = null
        guideTime = System.currentTimeMillis()
        timeAnchor = guideTime
        letter = null
        locNet = null
        locState = null
        if (!favoritesOnly && playing != null) group = if (isLocalVariantGroup(playing.group)) LOCALS_NATIONAL else playing.group
        var targetRows = rowSnapshot
        for (attempt in 0 until 15) {
            if (targetRows.any { it.url == url }) break
            delay(30)
            targetRows = rowSnapshot
        }
        val targetIndex = targetRows.indexOfFirst { it.url == url }.takeIf { it >= 0 } ?: 0
        verticalTargetRow = null
        if (targetRows.isNotEmpty()) {
            gridState.scrollToItem(targetIndex)
            var restored = false
            for (attempt in 0 until 8) {
                withFrameNanos { }
                if (runCatching { returnFocus.requestFocus() }.isSuccess) { restored = true; break }
                delay(40)
            }
            if (!restored) runCatching { chipFocus.requestFocus() }
        }
        a.guideRestore.intValue = 0
    }
    val verticalFocus = remember { FocusRequester() }
    fun moveVertical(fromRow: Int, delta: Int): Boolean {
        if (rows.isEmpty()) return false
        val target = guideJump(fromRow, delta, rows.size, gridState.layoutInfo.visibleItemsInfo.size)
        if (target == fromRow) return false
        verticalTargetRow = target
        return true
    }
    LaunchedEffect(verticalTargetRow,rows) {
        val target = verticalTargetRow ?: return@LaunchedEffect
        if (target !in rows.indices) { verticalTargetRow = null; return@LaunchedEffect }
        val first = gridState.firstVisibleItemIndex
        val visibleCount = gridState.layoutInfo.visibleItemsInfo.size
        if (target < first || target >= first + visibleCount) gridState.scrollToItem((target - 2).coerceAtLeast(0))
        var focused = false
        for (attempt in 0 until 8) {
            withFrameNanos { }
            if (runCatching { verticalFocus.requestFocus() }.isSuccess) { focused = true; break }
            delay(40)
        }
        if (focused) withFrameNanos { }
        verticalTargetRow = null
    }
    DisposableEffect(Unit) {
        val h: () -> Boolean = {
            when {
                picking != null -> { picking = null; confirmJump = false; true }
                gridFocused -> { runCatching { chipFocus.requestFocus() }.onFailure { controls.requestFocus() }; true }
                else -> false
            }
        }
        a.tabBack = h
        onDispose { if (a.tabBack === h) a.tabBack = null }
    }

    Column(Modifier.fillMaxSize()) {
        val previewChannel = focusedProg?.first ?: rows.firstOrNull()
        val schedule = previewChannel?.let { guide[it.tvgId] }.orEmpty()
        val selection = focusedProg?.second
        val previewProgramme = remember(schedule, guideTime, windowStart, windowMs, selection) {
            selection?.let { old -> schedule.firstOrNull { it.start == old.start && it.stop > windowStart && it.start < windowStart + windowMs } }
                ?:
            schedule.firstOrNull { it.start <= guideTime && it.stop > guideTime && it.stop > windowStart && it.start < windowStart + windowMs }
                ?: schedule.firstOrNull { it.stop > windowStart && it.start < windowStart + windowMs }
        }
        if (spotlight == null) GuideDetails(previewChannel, previewProgramme, schedule, guideTime, accent)
        else SideEffect { spotlight.value = GuideSpotlight(previewChannel, previewProgramme, schedule, guideTime) }
        val evening = guideSlot(guideTime) + guideOffset(guideTime, look.primeHour)
        val tomorrow = guideDate(guideTime, 1)
        val picker = picking
        val toolsMod = Modifier.fillMaxWidth().onPreviewKeyEvent { ev ->
            val cursor = picking
            if (cursor == null) {
                ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionDown && chipUp != null &&
                    runCatching { chipUp.requestFocus(); true }.getOrDefault(false)
            } else when (ev.key) {
                Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight -> {
                    if (ev.type == KeyEventType.KeyDown) {
                        confirmJump = false
                        when (ev.key) {
                            Key.DirectionUp, Key.DirectionDown -> editTime = !editTime
                            else -> {
                                val delta = if (ev.key == Key.DirectionLeft) -1 else 1
                                picking = guideBound(if (editTime) cursor + delta * GUIDE_STEP else guideDate(cursor, delta), guideTime)
                            }
                        }
                    }
                    true
                }
                Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                    if (ev.type == KeyEventType.KeyDown) confirmJump = true
                    else if (confirmJump) { confirmJump = false; goTo(cursor) }
                    true
                }
                else -> false
            }
        }
        Row(toolsMod.padding(horizontal = 48.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(if (favoritesOnly) "Favorites" else "Guide", fontFamily = Palette.design?.family(), fontSize = 19.sp,
                fontWeight = FontWeight.Bold, color = Palette.text)
            Box(Modifier.width(1.dp).height(19.dp).background(Palette.sub.copy(alpha = .4f)))
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).focusGroup().padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                BoardAction("Now", fixedSlot == null, accent, Modifier.focusRequester(controls)) { goTo(null) }
                BoardAction("Tonight", fixedSlot == evening, accent) { goTo(evening) }
                BoardAction("Tomorrow", fixedSlot == tomorrow, accent) { goTo(tomorrow) }
                BoardAction("Jump to…", picker != null, accent) {
                    editTime = false
                    confirmJump = false
                    picking = windowStart
                }
                if (letters.isNotEmpty()) BoardAction(letter ?: "A–Z", expanded, accent) {
                    showLetters = !showLetters
                    if (!showLetters) letter = null
                }
                if (chans.size >= 2) BoardAction("⊞  Multiview", false, accent) { a.mvPicker.value = true }
            }
            Text(fmtDay(windowStart), color = if (fixedSlot == null) Palette.sub else Palette.focus,
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
        if (picker != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 48.dp, vertical = 4.dp)
                .background(Palette.card, RoundedCornerShape(12.dp)).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                listOf(fmtDay(picker).substringBefore(" · "), fmtTime(picker)).forEachIndexed { i, value ->
                    val active = (i == 1) == editTime
                    Text("‹   $value   ›", fontSize = 16.sp, fontWeight = FontWeight.Bold,
                        color = if (active) Palette.onFocus else Palette.text,
                        modifier = Modifier.background(if (active) Palette.focus else Palette.cardFocused, RoundedCornerShape(8.dp))
                            .padding(horizontal = 16.dp, vertical = 6.dp))
                }
                Text("Up / Down   Switch field     Left / Right   Adjust     OK   Go     Back   Cancel",
                    color = Palette.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 48.dp).height(1.dp).background(Palette.sub.copy(alpha = .18f)))
        val categoryState = rememberLazyListState(initialFirstVisibleItemIndex = groupNames.indexOf(selected).coerceAtLeast(0))
        LaunchedEffect(selected, groupNames) {
            val i = groupNames.indexOf(selected)
            if (i >= 0 && focusedGroup == null && categoryState.layoutInfo.visibleItemsInfo.none { it.index == i })
                categoryState.scrollToItem(i)
        }
        LazyRow(state = categoryState, modifier = (if (selected == LOCALS_NATIONAL || expanded) Modifier else downToNow)
            .jump(null, controls), contentPadding = PaddingValues(horizontal = 48.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(groupNames, key = { it }) { g ->
                val sel = g == selected
                if (sel) DisposableEffect(Unit) { chipOn = true; onDispose { chipOn = false } }
                Surface(
                    onClick = { hovered = null; group = g },
                    modifier = (if (sel) Modifier.focusRequester(chipFocus) else Modifier).onFocusChanged { if (it.isFocused) { focusedGroup = g; hovered = g } else if (focusedGroup == g) focusedGroup = null }
                        .jump(if (selected == LOCALS_NATIONAL) netFocus else if (expanded) azFocus else if (rows.isNotEmpty()) nowFocus else null, null),
                    shape = ClickableSurfaceDefaults.shape(if (look.design?.tiles ?: (look.scene?.shape == "tile")) RoundedCornerShape(8.dp) else RoundedCornerShape(50)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = if (sel && focusedGroup == null) Palette.selected else Palette.card,
                        focusedContainerColor = Palette.focus,
                        contentColor = if (sel && focusedGroup == null) Palette.focus else Palette.text, focusedContentColor = Palette.onFocus,
                    ),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
                ) { Text(g, fontFamily = Palette.design?.family(), fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), maxLines = 1) }
            }
        }
        if (expanded) SubChips(listOf<String?>(null) + letters, letter, { it ?: "All" }, accent, downToNow, nowFocus.takeIf { rows.isNotEmpty() }, first = azFocus, up = chipUp) { letter = it }
        if (selected == LOCALS_NATIONAL) {
            SubChips(listOf<String?>(null) + networks, locNet, { it ?: "All networks" }, accent, Modifier, down = stateFocus, first = netFocus, up = chipUp) { locNet = it }
            SubChips(listOf<String?>(null) + states, locState, { it ?: "All states" }, accent, downToNow, nowFocus.takeIf { rows.isNotEmpty() }, first = stateFocus) { locState = it }
        }
        BoxWithConstraints(Modifier.fillMaxSize().padding(top = 4.dp, start = 48.dp, end = 24.dp).onFocusChanged { gridFocused = it.hasFocus }) {
            val chanW = (maxWidth * (if (look.guideLogos) .29f else .23f)).coerceIn(164.dp, if (look.guideLogos) 260.dp else 210.dp) * (look.channelColumn / 100f)
            val gridW = maxWidth - chanW - 8.dp
            val dpPerMs = gridW / windowMs.toFloat()
            Column {
                Row(Modifier.padding(bottom = 6.dp)) {
                    Text("${rows.size} channels  ·  ${selected.orEmpty()}", color = Palette.sub, fontWeight = FontWeight.Medium, fontFamily = Palette.design?.family(), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(chanW + 8.dp))
                    val slots = look.guideHours * 2
                    for (i in 0 until slots) Text(fmtTime(windowStart + i * 30 * 60_000L), color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 13.sp, modifier = Modifier.width(gridW / slots))
                }
                LazyColumn(state = gridState, contentPadding = PaddingValues(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(rows, key = { _, ch -> ch.index }) { i, ch ->
                        GuideRow(a, ch, guide[ch.tvgId], windowStart, windowMs, guideTime, timeAnchor, i, chanW, dpPerMs, accent, focusedProg?.first?.index == ch.index && gridFocused,
                            nowFocus.takeIf { i == 0 }, returnFocus.takeIf { i == returnFocusIndex }, verticalFocus.takeIf { i == verticalTargetRow }, shift, ::moveVertical) { focused ->
                            focusedProg = focused
                            val p = focused.second
                            if (p != null) timeAnchor = when {
                                p.start <= guideTime && p.stop > guideTime -> guideTime
                                p.start <= timeAnchor && p.stop > timeAnchor -> timeAnchor
                                else -> p.start + 1L
                            }
                        }
                    }
                }
            }
            val nowX = chanW + 8.dp + dpPerMs * (guideTime - windowStart).toFloat()
            if (guideTime in windowStart..(windowStart + windowMs)) Box(Modifier.offset(x = nowX).width(2.dp).fillMaxHeight().background(accent.copy(alpha = 0.8f)))
        }
    }
}

private val TITLE_PREFIX = Regex("""^(24/7|24-7|247)[\s:|\-–—]*""", RegexOption.IGNORE_CASE)
private fun titleKey(name: String) = name.replace(TITLE_PREFIX, "").trimStart { !it.isLetterOrDigit() }.removePrefix("The ").removePrefix("the ")
/** A–Z chip for a channel name; digits and symbols go under #. */
fun titleLetter(name: String): String = titleKey(name).firstOrNull()?.uppercaseChar()?.takeIf { it in 'A'..'Z' }?.toString() ?: "#"

const val LOCALS_PREFIX = "Locals — "
const val CHANMESH_LOCALS_PREFIX = "US Locals / "
const val LOCALS_NATIONAL = "Locals National"
internal fun guideIndex(channels: List<Channel>): Map<String, List<Channel>> =
    channels.groupBy { if (isLocalVariantGroup(it.group)) LOCALS_NATIONAL else it.group }
private val LOCAL_NETWORKS = listOf("ABC", "CBS", "NBC", "FOX", "PBS", "CW", "My", "IND")
private val LOCAL_NET_RE = Regex(""":\s*(ABC|CBS|NBC|FOX|PBS|CW|My|IND)\b""")

/** Detailed locals groups collapse into one national chip while retaining their state filters. */
private fun unprefixedGroup(group: String) = group.substringAfterLast(" · ")

fun isLocalVariantGroup(group: String): Boolean {
    val bare = unprefixedGroup(group)
    return bare.startsWith(LOCALS_PREFIX) || bare.startsWith(CHANMESH_LOCALS_PREFIX)
}

fun localGroupState(group: String): String? {
    val bare = unprefixedGroup(group)
    return when {
        bare.startsWith(LOCALS_PREFIX) -> bare.removePrefix(LOCALS_PREFIX)
        bare.startsWith(CHANMESH_LOCALS_PREFIX) -> bare.removePrefix(CHANMESH_LOCALS_PREFIX).substringBefore('/').trim()
        else -> null
    }
}

/** Network of a Locals National channel, from names like "Peoria: CBS 31 WMBD". */
fun localNetwork(name: String): String? = LOCAL_NET_RE.find(name)?.groupValues?.get(1)

/** Down/Up to [down]/[up] when it's on screen, else normal focus search: an unattached FocusRequester throws. */
internal fun Modifier.jump(down: FocusRequester?, up: FocusRequester?) = onPreviewKeyEvent { ev ->
    val t = if (ev.type != KeyEventType.KeyDown) null else when (ev.key) { Key.DirectionDown -> down; Key.DirectionUp -> up; else -> null }
    t != null && runCatching { t.requestFocus() }.isSuccess
}

@Composable
private fun <T> SubChips(values: List<T>, current: T, label: (T) -> String, accent: Color, modifier: Modifier, down: FocusRequester? = null, first: FocusRequester? = null, up: FocusRequester? = null, onPick: (T) -> Unit) {
    LazyRow(modifier.padding(top = 8.dp), contentPadding = PaddingValues(horizontal = 48.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(values) { i, v ->
            val sel = v == current
            Surface(
                onClick = { onPick(v) },
                modifier = (if (i == 0 && first != null) Modifier.focusRequester(first) else Modifier)
                    .onFocusChanged { if (it.isFocused) onPick(v) }.jump(down, up),
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = if (sel) Palette.selected else Palette.card, focusedContainerColor = Palette.focus,
                    contentColor = if (sel) Palette.focus else Palette.text, focusedContentColor = Palette.onFocus,
                ),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
            ) { Text(label(v), fontFamily = Palette.design?.family(), fontSize = 13.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp), maxLines = 1) }
        }
    }
}

@Composable
private fun GuideDetails(ch: Channel?, p: Programme?, schedule: List<Programme>, now: Long, accent: Color) {
    val next = remember(schedule,p) { followingProgramme(schedule,p) }
    val left = guideMinutesLeft(p,now)
    Row(Modifier.fillMaxWidth().height(120.dp).padding(start = 48.dp, end = 24.dp, top = 9.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(listOfNotNull(when {
                left != null -> "LIVE"
                p == null -> null
                p.start > now -> "UPCOMING"
                else -> "EARLIER"
            }, ch?.name, p?.let { "${fmtTime(it.start)} – ${fmtTime(it.stop)}" }, left?.let { "$it min left" }).joinToString("   ·   "),
                color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(p?.title ?: ch?.name ?: "No channels in this filter", color = Palette.text, fontFamily = Palette.design?.family(), fontSize = 28.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(p?.desc?.takeIf { it.isNotBlank() && it.trim() != p.title.trim() } ?: when {
                ch == null -> "Choose a different group or filter."
                p == null -> "No schedule for this time   ·   Hold OK for channel options"
                p.start > now -> "OK for reminders and recording options"
                p.stop <= now -> "OK for replay or channel options"
                else -> "OK to preview   ·   Hold OK for options"
            },
                color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            guideFraction(p, now)?.let { fraction ->
                Box(Modifier.fillMaxWidth().height(3.dp).background(Palette.sub.copy(alpha = .22f))) {
                    Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(accent))
                }
            }
        }
        if (next != null) {
            Spacer(Modifier.width(20.dp))
            Box(Modifier.width(2.dp).height(74.dp).background(accent.copy(alpha = .75f)))
            Column(Modifier.fillMaxWidth(.32f).padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val countdown = nextCountdown(p, next, now)
                Text("UP NEXT   ${fmtTime(next.start)}" + (countdown?.let { "   ·   $it" } ?: ""), fontFamily = Palette.design?.family(), fontSize = 15.sp, color = Palette.sub, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (next.title == p?.title) "Same series" else next.title, color = Palette.text, fontFamily = Palette.design?.family(), fontSize = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun mintButtonColors() = ButtonDefaults.colors(
    containerColor = Palette.card, contentColor = Palette.text,
    focusedContainerColor = Palette.focus, focusedContentColor = Palette.onFocus,
)

@Composable
private fun GuideRow(
    a: MainActivity, ch: Channel, progs: List<Programme>?, windowStart: Long, windowMs: Long, now: Long, focusAnchor: Long, rowIndex: Int,
    chanW: Dp, dpPerMs: Dp, accent: Color, highlighted: Boolean, nowFocus: FocusRequester?, returnFocus: FocusRequester?, verticalFocus: FocusRequester?, shift: (Int) -> Unit,
    moveVertical: (Int, Int) -> Boolean, onFocus: (Pair<Channel, Programme?>) -> Unit,
) {
    // After the timeline moves, keep the cursor in this row on the show at the edge.
    val scope = rememberCoroutineScope()
    val firstReq = remember { FocusRequester() }
    val lastReq = remember { FocusRequester() }
    fun move(d: Int, req: FocusRequester) { shift(d); scope.launch { delay(60); runCatching { req.requestFocus() } } }
    fun edge(first: Boolean, last: Boolean) = (if (first) Modifier.focusRequester(firstReq) else Modifier)
        .then(if (last) Modifier.focusRequester(lastReq) else Modifier)
        .onPreviewKeyEvent { ev ->
            if (ev.type != KeyEventType.KeyDown) false
            else if (first && ev.key == Key.DirectionLeft) { move(-1, firstReq); true }
            else if (last && ev.key == Key.DirectionRight) { move(1, lastReq); true }
            else false
        }
    val nowMod = (nowFocus?.let { Modifier.focusRequester(it) } ?: Modifier)
        .then(returnFocus?.let { Modifier.focusRequester(it) } ?: Modifier)
    val verticalKeys = Modifier.onPreviewKeyEvent { ev ->
        if (ev.type != KeyEventType.KeyDown) false
        else when (ev.key) {
            Key.DirectionUp -> moveVertical(rowIndex, -1)
            Key.DirectionDown -> moveVertical(rowIndex, 1)
            Key.PageUp, Key.ChannelUp -> moveVertical(rowIndex, -2)
            Key.PageDown, Key.ChannelDown -> moveVertical(rowIndex, 2)
            else -> false
        }
    }
    fun verticalCell(target: Boolean) = verticalKeys.then(
        if (target && verticalFocus != null) Modifier.focusRequester(verticalFocus) else Modifier
    )
    val end = windowStart + windowMs
    val visible = remember(progs, windowStart, end) { progs.orEmpty().filter { it.stop > windowStart && it.start < end } }
    val anchorTarget = visible.firstOrNull { it.start <= focusAnchor && it.stop > focusAnchor }
        ?: visible.firstOrNull { it.stop > focusAnchor }
        ?: visible.lastOrNull()
    Row(Modifier.height(a.look.value.guideRowDp().dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.width(chanW).fillMaxHeight().clip(Palette.corners(9)).background(if (highlighted) Palette.selected else Palette.card).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (a.look.value.channelNumbers) Text(ch.number, color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 12.sp, maxLines = 1, modifier = Modifier.width(43.dp))
            if (a.look.value.guideLogos && ch.logo.isNotBlank()) { AsyncImage(ch.logo, null, Modifier.size(width = 38.dp, height = 30.dp), contentScale = ContentScale.Fit); Spacer(Modifier.width(7.dp)) }
            if (Catchup.supports(ch)) CatchupBadge("Channel has catch-up")
            Text(ch.name, color = Palette.text, fontFamily = Palette.design?.family(), fontSize = 14.sp, fontWeight = if (highlighted) FontWeight.Bold else FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        if (visible.isEmpty()) {
            val liveWindow = now in windowStart until end
            GuideCell(if (liveWindow) ch.name else "No listings for this time", "", dpPerMs * windowMs.toFloat(), false, accent,
                { if (liveWindow) a.preview(ch) else a.cellMenu.value = ch to null }, { a.cellMenu.value = ch to null },
                nowMod.then(verticalCell(true)).then(edge(true, true))) { onFocus(ch to null) }
        } else {
            var cursor = windowStart
            val target = visible.firstOrNull { it.start <= now && it.stop > now } ?: visible.first()
            visible.forEachIndexed { vi, p -> key(p.start) {
                val s = maxOf(p.start, windowStart)
                if (s > cursor) Spacer(Modifier.width(dpPerMs * (s - cursor).toFloat()))
                val e = minOf(p.stop, end)
                val archived = Catchup.hasPast(ch, p, now)
                GuideCell(
                    p.title, fmtTime(p.start), dpPerMs * (e - s).toFloat() - 4.dp, p.start <= now && p.stop > now, accent,
                    {
                        val at = System.currentTimeMillis()
                        when {
                            Catchup.hasPast(ch, p, at) -> a.playCatchup(ch, p)
                            at in p.start until p.stop -> a.preview(ch)
                            else -> a.cellMenu.value = ch to p
                        }
                    }, { a.cellMenu.value = ch to p },
                    (if (p === target) nowMod else Modifier).then(verticalCell(p === anchorTarget)).then(edge(vi == 0, vi == visible.lastIndex)),
                    archived = archived, elapsed = guideFraction(p, now),
                ) { onFocus(ch to p) }
                Spacer(Modifier.width(4.dp))
                cursor = e
            } }
        }
    }
}

@Composable
private fun GuideCell(title: String, sub: String, width: Dp, airing: Boolean, accent: Color, onClick: () -> Unit, onLong: () -> Unit, modifier: Modifier = Modifier, archived: Boolean = false, elapsed: Float? = null, onFocus: () -> Unit) {
    Surface(
        onClick = onClick,
        onLongClick = onLong,
        modifier = modifier.width(width.coerceAtLeast(8.dp)).fillMaxHeight().onFocusChanged { if (it.isFocused) onFocus() },
        shape = ClickableSurfaceDefaults.shape(Palette.corners(10)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (airing) lerp(Palette.card, Palette.focus, 0.09f) else Palette.card,
            focusedContainerColor = Palette.focus,
            contentColor = Palette.text, focusedContentColor = Palette.onFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Box(Modifier.fillMaxSize()) {
            if (airing) Box(Modifier.width(3.dp).fillMaxHeight().background(Palette.focus))
            if (elapsed != null && width >= 64.dp) {
                val ink = LocalContentColor.current
                Box(Modifier.align(Alignment.BottomStart).padding(horizontal = 10.dp).fillMaxWidth().height(3.dp).background(ink.copy(alpha = .15f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(elapsed).background(ink.copy(alpha = .8f)))
                }
            }
            Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                Text(title, fontFamily = Palette.design?.family(), fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val secondary = LocalContentColor.current.copy(alpha = 0.65f)
                if (archived) PastProgrammeLabel(sub, secondary)
                else if (sub.isNotBlank()) Text(sub, fontFamily = Palette.design?.family(), fontSize = 13.sp, maxLines = 1, color = secondary)
            }
        }
    }
}

// ---------------------------------------------------------------- Setup

@Composable
private fun SetupScreen(a: MainActivity, accent: Color) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Column(Modifier.fillMaxSize().padding(80.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text("Connect a Live TV source", color = Palette.text, fontFamily = Palette.design?.family(), fontSize = 30.sp)
        Text("Use your ChanMesh device login, or enter an M3U playlist and its optional XMLTV guide link.", color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 18.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Button(colors = mintButtonColors(), modifier = Modifier.focusRequester(focus), onClick = { a.sourceForm.value = "xtream" }) { Text("Xtream Codes login") }
            Button(colors = mintButtonColors(), onClick = { a.sourceForm.value = "m3u" }) { Text("M3U playlist") }
        }
    }
}

@Composable
fun KickoffCard(g: Game, channel: String, accent: Color, modifier: Modifier) {
    Column(
        modifier.padding(40.dp).width(440.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xF0101218))
            .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(18.dp)).padding(20.dp)
    ) {
        Text(if (g.state == "in") "GAME ON" else "KICKOFF", color = accent, fontFamily = Palette.design?.family(), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(g.away.logo, null, Modifier.size(32.dp))
            Text("  ${g.away.shortName}  at  ${g.home.shortName}  ", color = Color.White, fontFamily = Palette.design?.family(), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            AsyncImage(g.home.logo, null, Modifier.size(32.dp))
        }
        Text("on $channel", color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
        Text("OK to watch  ·  Back to dismiss", color = Color(0x99FFFFFF), fontFamily = Palette.design?.family(), fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
    }
}

@Composable
fun RemindCard(title: String, channel: String, accent: Color, modifier: Modifier) {
    Column(
        modifier.padding(40.dp).width(440.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xF0101218))
            .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(18.dp)).padding(20.dp)
    ) {
        Text("STARTING NOW", color = accent, fontFamily = Palette.design?.family(), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
        Text(title, color = Color.White, fontFamily = Palette.design?.family(), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
        Text("on $channel", color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
        Text("OK to watch  ·  Back to dismiss", color = Color(0x99FFFFFF), fontFamily = Palette.design?.family(), fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
    }
}


/** Hold OK on a guide show: watch, remind, favorite. */
@Composable
private fun CellMenu(a: MainActivity, ch: Channel, p: Programme?, accent: Color) {
    val close = { a.cellMenu.value = null }
    val now = System.currentTimeMillis()
    val future = p != null && p.start > now
    val items = buildList<Pair<String, () -> Unit>> {
        val archived = p != null && Catchup.has(ch, p, now)
        if (p != null && p.stop <= now) { if (archived) add("Watch (catch-up)" to { close(); a.playCatchup(ch, p) }); add("Watch ${ch.name} live" to { close(); a.play(ch) }) }
        else add((if (future) "Watch ${ch.name} now" else "Watch live") to { close(); a.play(ch) })
        if (p != null && archived && p.stop > now) add("Play from start" to { close(); a.playCatchup(ch, p) })
        if (future) add((if (a.hasShowReminder(ch, p)) "Cancel reminder" else "Remind me at ${fmtTime(p.start)}") to { close(); a.toggleShowReminder(ch, p) })
        if (p != null && p.stop > now) add((if (a.isRecording(ch, p)) "Cancel recording" else if (p.start <= now) "Record now" else "Record") to { close(); a.toggleRecord(ch, p) })
        if (p == null) {
            val active = Recorder.scheduled(a).firstOrNull { it.url == ch.url && it.start <= now && it.stop > now }
            add(if (active == null) "Record now" to {
                close(); a.toggleRecord(ch, Programme(now, now + 60 * 60_000L, ch.name, ""))
            } else "Cancel recording" to {
                close(); Recorder.cancel(a, active.start, ch.url); a.recTick.intValue++
            })
        }
        add((if (ch.name in a.favorites.value) "Remove from favorites" else "Add to favorites") to { close(); a.toggleFavorite(ch) })
        if (ch.sourceRequest() != null) add("Sources" to { close(); a.channelAction(ch) })
    }
    MenuDialog(p?.title ?: ch.name, listOfNotNull(ch.name, p?.let { "${fmtTime(it.start)} – ${fmtTime(it.stop)}" }).joinToString("  ·  "), items, accent, close)
}

@Composable
private fun MenuDialog(title: String, sub: String, items: List<Pair<String, () -> Unit>>, accent: Color, close: () -> Unit) {
    val first = remember { FocusRequester() }
    // The OK release from the long press that opened this menu must not pick an item.
    var armed by remember { mutableStateOf(false) }
    androidx.compose.ui.window.Dialog(onDismissRequest = close) {
        Column(
            Modifier.width(420.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xF0101218))
                .border(1.dp, accent.copy(alpha = 0.4f), RoundedCornerShape(16.dp)).padding(18.dp)
                .onPreviewKeyEvent { ev ->
                    val ok = ev.key == Key.DirectionCenter || ev.key == Key.Enter
                    if (!ok) false
                    else if (ev.type == KeyEventType.KeyDown) { if (ev.nativeKeyEvent.repeatCount == 0) { armed = true; false } else true }
                    else !armed
                }
        ) {
            Text(title, color = Color.White, fontFamily = Palette.design?.family(), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(sub, color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp, bottom = 6.dp))
            items.forEachIndexed { i, (label, act) ->
                Surface(
                    onClick = act,
                    modifier = (if (i == 0) Modifier.focusRequester(first) else Modifier).fillMaxWidth().padding(top = 6.dp),
                    shape = ClickableSurfaceDefaults.shape(Palette.corners(10)),
                    colors = ClickableSurfaceDefaults.colors(containerColor = Palette.card, focusedContainerColor = Palette.focus, contentColor = Palette.text, focusedContentColor = Palette.onFocus),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
                ) { Text(label, fontFamily = Palette.design?.family(), fontSize = 15.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp), maxLines = 1) }
            }
        }
        LaunchedEffect(Unit) { delay(60); runCatching { first.requestFocus() } }
    }
}

// ---------------------------------------------------------------- Recordings

private val dayFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE MMM d · h:mm a")
private fun fmtDay(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(dayFmt)

@Composable
private fun RecordingsTab(a: MainActivity, accent: Color) {
    val tick = a.recTick.intValue
    val dvr = a.config.value?.dvr
    var sched by remember { mutableStateOf<List<Recorder.Rec>>(emptyList()) }
    var saved by remember { mutableStateOf<List<Recorder.Saved>>(emptyList()) }
    var server by remember { mutableStateOf<List<Dvr.Item>>(emptyList()) }
    var menu by remember { mutableStateOf<Triple<String, String, () -> Unit>?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(tick, dvr) {
        while (true) {
            withContext(Dispatchers.IO) {
                sched = Recorder.scheduled(a); saved = Recorder.saved(a)
                server = dvr?.let { d -> runCatching { d.list() }.getOrDefault(emptyList()) } ?: emptyList()
            }
            delay(20_000)
        }
    }
    val now = System.currentTimeMillis()
    val upcoming = sched.filter { it.start > now }
    LazyColumn(contentPadding = PaddingValues(top = 12.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (upcoming.isEmpty() && saved.isEmpty() && server.isEmpty()) item {
            Text("No recordings yet. Hold OK on a show in the guide and pick Record.", color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 16.sp, modifier = Modifier.padding(horizontal = 48.dp, vertical = 12.dp))
        }
        fun header(t: String) = item { Text(t, color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 48.dp, top = 10.dp)) }
        if (upcoming.isNotEmpty()) {
            header("Scheduled on this TV")
            items(upcoming, key = { "s" + it.key }) { r ->
                RecRow(fmtDay(r.start), r.title, r.channel, null, accent, { menu = Triple(r.title, "Cancel recording") { Recorder.cancel(a, r.start, r.url); a.recTick.intValue++ } }) {}
            }
        }
        if (saved.isNotEmpty()) {
            header("On this TV  ·  ${Recorder.size(Recorder.dir(a).let { it.parentFile ?: it }.usableSpace)} free")
            items(saved, key = { "f" + it.file.path }) { s ->
                RecRow(fmtDay(s.start), s.title, "${s.channel}  ·  ${Recorder.size(s.file.length())}", if (s.recording) "REC" else null, accent,
                    { menu = Triple(s.title, if (s.recording) "Stop and delete" else "Delete recording") { Recorder.delete(a, s); a.recTick.intValue++ } }) {
                    a.playVod("file://" + s.file.path, s.title, s.channel, s.logo, "rec:" + s.file.name)
                }
            }
        }
        if (dvr != null && server.isNotEmpty()) {
            header("On the server DVR")
            items(server, key = { "d${it.id}" }) { d ->
                val future = d.start > now
                RecRow(fmtDay(d.start), d.title, d.channel, if (future) null else if (d.stop > now) "REC" else null, accent,
                    { menu = Triple(d.title, if (future) "Cancel recording" else "Delete recording") { scope.launch { withContext(Dispatchers.IO) { runCatching { dvr.delete(d.id) } }; a.recTick.intValue++ } } }) {
                    if (!future) a.playVod(dvr.fileUrl(d), d.title, d.channel, "", "rec:dvr${d.id}", apiKey = dvr.key)
                }
            }
        }
    }
    menu?.let { (t, label, act) -> MenuDialog(t, "", listOf(label to { menu = null; act() }, "Back" to { menu = null }), accent) { menu = null } }
}

@Composable
private fun RecRow(time: String, title: String, sub: String, badge: String?, accent: Color, onLong: () -> Unit, onClick: () -> Unit) {
    Surface(
        onClick = onClick, onLongClick = onLong,
        modifier = Modifier.padding(horizontal = 48.dp).fillMaxWidth(0.75f),
        shape = ClickableSurfaceDefaults.shape(Palette.corners(12)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Palette.card, focusedContainerColor = Palette.selected, contentColor = Palette.text, focusedContentColor = Palette.text),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Palette.focus))),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
    ) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontFamily = Palette.design?.family(), fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOf(time, sub).filter { it.isNotBlank() }.joinToString("  ·  "), color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (badge != null) Pill(badge, accent)
        }
    }
}

// ---------------------------------------------------------------- Search

@Composable
private fun SearchTab(a: MainActivity, accent: Color) {
    var q by rememberSaveable { mutableStateOf("") }
    val sources = a.config.value?.vodSources.orEmpty()
    val allFilter = remember { FocusRequester() }
    val term = q.trim()
    val ready = term.length >= 2 || (term.length == 1 && term[0].isDigit())
    var section by rememberSaveable { mutableIntStateOf(0) }
    var detail by remember { mutableStateOf<TitleHit?>(null) }
    val chans = a.shownChannels.value
    val guide = a.epg.value
    val showAdult = a.showAdult
    DisposableEffect(Unit) { a.searching = true; onDispose { a.searching = false } }
    val fm = LocalFocusManager.current
    val kb = LocalSoftwareKeyboardController.current
    val field = remember { FocusRequester() }
    var editing by remember { mutableStateOf(false) }
    LaunchedEffect(a.searchNow.intValue) {
        if (a.searchNow.intValue > 0) { delay(350); runCatching { field.requestFocus() }; editing = true }
    }
    LaunchedEffect(editing) { if (editing) { delay(80); kb?.show() } }
    val results by key(term) {
        produceState<SearchResults?>(null, chans, guide) {
            if (!ready) return@produceState
            delay(200)
            value = withContext(Dispatchers.Default) { search(chans, guide, term, showAdult) }
        }
    }
    val movies = searchTitles(a, sources, term, false, showAdult)
    val series = searchTitles(a, sources, term, true, showAdult)
    val live = results ?: SearchResults()
    val all = section == 0
    val showLive = all || section == 1
    val showMovies = all || section == 2
    val showSeries = all || section == 3
    val listState = rememberSaveableStateHolder()
    detail?.let { hit ->
        SeriesDetail(a, sources[hit.source].second, hit.item, accent) { detail = null }
        return
    }
    var fieldFocused by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        BasicTextField(
            value = q, onValueChange = { q = it }, singleLine = true, readOnly = !editing,
            textStyle = TextStyle(color = Palette.text, fontFamily = Palette.design?.family(), fontSize = 20.sp), cursorBrush = SolidColor(Palette.focus),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { kb?.hide(); editing = false; allFilter.requestFocus() }),
            modifier = Modifier
                .focusProperties { down = allFilter }
                .onFocusChanged { fieldFocused = it.isFocused; if (!it.isFocused) editing = false }
                .onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) false
                    else when (e.key) {
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                            if (editing) false else { editing = true; true }
                        }
                        Key.DirectionDown -> { kb?.hide(); allFilter.requestFocus(); true }
                        Key.DirectionUp -> { kb?.hide(); fm.moveFocus(FocusDirection.Up) }
                        else -> false
                    }
                }
                .focusRequester(field)
                .padding(horizontal = 48.dp).width(640.dp).clip(RoundedCornerShape(12.dp)).background(Palette.card)
                .border(if (fieldFocused) 2.dp else 1.dp, if (fieldFocused) Palette.focus else Palette.sub.copy(alpha = .4f), RoundedCornerShape(12.dp)).padding(horizontal = 18.dp, vertical = 14.dp),
            decorationBox = { inner ->
                Box { if (q.isEmpty()) Text(if (sources.isEmpty()) "Channel, program or episode" else "Channel, program, episode, movie or TV show", color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 20.sp); inner() }
            },
        )
        val labels = listOf("All", "Live TV", "Movies", "TV Shows")
        val liveSuffix = if (live.channels.size == 40 || live.shows.size == 80) "+" else ""
        val counts = listOf("", if (results == null) "…" else (live.channels.size + live.shows.size).toString() + liveSuffix,
            if (movies.loading) "…" else movies.count.toString(), if (series.loading) "…" else series.count.toString())
        SubChips(if (sources.isEmpty()) listOf(0, 1) else labels.indices.toList(), section,
            { i -> labels[i] + if (ready && i != 0) "  ·  " + counts[i] else "" }, accent, Modifier.fillMaxWidth(),
            first = allFilter, up = field) { section = it }
        Spacer(Modifier.height(12.dp))
        if (!ready) {
            SearchNote("Type at least two letters or a channel number.")
        } else listState.SaveableStateProvider(section) {
            key(term) {
                val rows = rememberLazyListState()
                var browsing by remember { mutableStateOf(false) }
                // Asynchronous shelves must not pin a late result above the first visible row.
                LaunchedEffect(fieldFocused, live.channels.size, movies.loading, series.loading) {
                    if (!browsing) rows.scrollToItem(0)
                }
                LazyColumn(modifier = Modifier.onFocusChanged { browsing = it.hasFocus }, state = rows,
                    contentPadding = PaddingValues(bottom = 56.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (showLive && live.channels.isNotEmpty()) item("ch") {
                        ChannelShelf(a, "Live TV  /  Channels", live.channels, guide, accent, null, showGroup = true)
                    }
                    if (showMovies && movies.hits.isNotEmpty()) item("movies") {
                        SearchShelf("Movies", movies, sources, accent) { hit ->
                            val v = hit.item
                            val xc = sources[hit.source].second
                            a.playVod(xc.movieUrl(v.id, v.ext), v.name, v.year, v.poster, "movie:${v.id}")
                        }
                    }
                    if (showSeries && series.hits.isNotEmpty()) item("series") {
                        SearchShelf("TV Shows", series, sources, accent) { detail = it }
                    }
                    if (showLive && live.shows.isNotEmpty()) {
                        item("sh") { Text("Live TV  /  Programs & episodes  ·  ${live.shows.size}", color = Palette.text,
                            fontFamily = Palette.design?.family(), fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = 48.dp, top = 8.dp)) }
                        itemsIndexed(live.shows) { _, (ch, p) ->
                            ShowRow(ch, p, accent, a.look.value.channelNumber(ch.number), { a.cellMenu.value = ch to p }) {
                                val now = System.currentTimeMillis()
                                if (now >= p.start && now < p.stop) a.play(ch) else a.cellMenu.value = ch to p
                            }
                        }
                    }
                    val pending = (showLive && results == null) || (showMovies && movies.loading) || (showSeries && series.loading)
                    val empty = (!showLive || (live.channels.isEmpty() && live.shows.isEmpty())) &&
                        (!showMovies || movies.hits.isEmpty()) && (!showSeries || series.hits.isEmpty())
                    val missing = listOfNotNull("Movies".takeIf { showMovies && movies.unavailable > 0 },
                        "TV Shows".takeIf { showSeries && series.unavailable > 0 })
                    if (missing.isNotEmpty()) item { SearchNote("Some catalogs unavailable: " + missing.joinToString()) }
                    if (pending) item { SearchNote(if (results == null) "Searching…" else "Searching on demand…") }
                    else if (empty && missing.isEmpty()) item { SearchNote("No matches for “$term” in " + labels[section]) }
                }
            }
        }
    }
}

@Composable
private fun searchTitles(a: MainActivity, sources: List<Pair<String, Xc>>, term: String, series: Boolean, adult: Boolean): TitleResults {
    if (term.length < 2 || sources.isEmpty()) return TitleResults()
    return key(term, series, sources, adult) {
        val state by produceState(TitleResults(loading = true)) {
            delay(350)
            value = withContext(Dispatchers.IO) {
                findTitles(sources.size, series, term, adult) { Vod.titleIndex(a.applicationContext, sources[it].second, series) }
            }
        }
        state
    }
}

@Composable
private fun SearchNote(message: String) {
    Text(message, color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 16.sp, modifier = Modifier.padding(horizontal = 48.dp))
}

@Composable
private fun SearchShelf(label: String, results: TitleResults, sources: List<Pair<String, Xc>>, accent: Color, select: (TitleHit) -> Unit) {
    val count = if (results.count > results.hits.size) "Top ${results.hits.size} of ${results.count} · refine search" else results.count.toString()
    Shelf("$label  /  On demand  ·  $count") {
        LazyRow(contentPadding = PaddingValues(horizontal = 48.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(results.hits) { hit ->
                val v = hit.item
                val meta = listOfNotNull(v.year.takeIf { it.isNotBlank() }, sources[hit.source].first.takeIf { sources.size > 1 })
                PosterCard(v.name, v.poster, meta.joinToString(" · "), accent) { select(hit) }
            }
        }
    }
}

@Composable
private fun ShowRow(ch: Channel, p: Programme, accent: Color, number: String, onLong: () -> Unit = {}, onClick: () -> Unit) {
    val live = p.start <= System.currentTimeMillis()
    Surface(
        onClick = onClick, onLongClick = onLong,
        modifier = Modifier.padding(horizontal = 48.dp).fillMaxWidth(0.75f),
        shape = ClickableSurfaceDefaults.shape(Palette.corners(12)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Palette.card, focusedContainerColor = Palette.selected, contentColor = Palette.text, focusedContentColor = Palette.text),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Palette.focus))),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
    ) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(96.dp)) {
                if (live) Pill("LIVE", Palette.live, Palette.onLive) else Text(fmtDay(p.start) + "\n" + fmtTime(p.start), color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 13.sp)
            }
            Column(Modifier.weight(1f)) {
                Text(p.title, fontFamily = Palette.design?.family(), fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (p.episode.isNotBlank()) Text("Episode: " + p.episode, color = Palette.focus, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOf(number, ch.name, ch.group).filter { it.isNotBlank() }.joinToString("  ·  "), color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// ---------------------------------------------------------------- Appearance

/** The full-screen backdrop for a look: a gradient, a glow of the accent color, or a faint top sheen. */
fun backdrop(l: Look, accent: Color, base: Color = Palette.bg): Brush {
    val g = Look.GRADIENTS[l.background]
    return when {
        g != null -> Brush.linearGradient(g)
        l.background == "accent glow" -> Brush.linearGradient(listOf(lerp(accent, Color.Black, 0.7f), lerp(accent, base, 0.92f), base))
        else -> Brush.verticalGradient(listOf(lerp(base, Color.White, 0.04f), base, base))
    }
}


// ---------------------------------------------------------------- Movies & Series

/** Movies/Series for one provider at a time, with a chip row to switch when there are several. */
@Composable
private fun VodSources(a: MainActivity, list: List<Pair<String, Xc>>, series: Boolean, accent: Color) {
    var pick by remember { mutableIntStateOf(0) }
    val i = pick.coerceIn(0, list.size - 1)
    Column(Modifier.fillMaxSize()) {
        if (list.size > 1) LazyRow(contentPadding = PaddingValues(horizontal = 48.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(list) { n, (name, _) ->
                Surface(
                    onClick = { pick = n },
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
                    colors = ClickableSurfaceDefaults.colors(containerColor = if (n == i) Palette.selected else Palette.card, focusedContainerColor = Palette.focus, contentColor = Palette.text, focusedContentColor = Palette.onFocus),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
                ) { Text(name, fontFamily = Palette.design?.family(), fontSize = 13.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) }
            }
        }
        key(list[i].second) { VodTab(a, list[i].second, series, accent) }
    }
}

@Composable
private fun VodTab(a: MainActivity, xc: Xc, series: Boolean, accent: Color) {
    val adult = a.showAdult
    val cats by produceState<List<VodCat>?>(null, adult, series) {
        value = withContext(Dispatchers.IO) { runCatching { Vod.cats(xc, series, adult) }.getOrDefault(emptyList()) }
    }
    var cat by remember(series) { mutableStateOf<VodCat?>(null) }
    var open by remember(series) { mutableStateOf<VodItem?>(null) }
    LaunchedEffect(series, a.openSeries.value) { if (series) a.openSeries.value?.let { open = it; a.openSeries.value = null } }
    open?.let { s -> SeriesDetail(a, xc, s, accent) { open = null }; return }
    val list = cats
    if (list == null) { Text("Loading…", color = Palette.sub, modifier = Modifier.padding(horizontal = 48.dp)); return }
    if (list.isEmpty()) {
        Text("Nothing here yet. Connect an Xtream source or enable VOD in your provider or playlist service.", color = Palette.sub, modifier = Modifier.padding(horizontal = 48.dp))
        return
    }
    LaunchedEffect(list) { if (cat == null || cat !in list) cat = list.first() }
    val items by produceState<List<VodItem>?>(null, cat, adult) {
        value = null
        val c = cat ?: return@produceState
        delay(300)
        value = withContext(Dispatchers.IO) { runCatching { Vod.items(xc, series, c.id, adult) }.getOrDefault(emptyList()) }
    }
    Row(Modifier.fillMaxSize().padding(start = 48.dp, end = 24.dp, top = 4.dp)) {
        LazyColumn(Modifier.width(230.dp), contentPadding = PaddingValues(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(list, key = { it.id }) { c ->
                val sel = c == cat
                Surface(
                    onClick = { cat = c },
                    modifier = Modifier.fillMaxWidth().onFocusChanged { if (it.isFocused) cat = c },
                    shape = ClickableSurfaceDefaults.shape(Palette.corners(10)),
                    colors = ClickableSurfaceDefaults.colors(containerColor = if (sel) Palette.selected else Color.Transparent, focusedContainerColor = Palette.focus, contentColor = if (sel) Palette.focus else Palette.sub, focusedContentColor = Palette.onFocus),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                ) { Text(c.name, fontFamily = Palette.design?.family(), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)) }
            }
        }
        Spacer(Modifier.width(20.dp))
        val shown = items
        when {
            shown == null -> Text("Loading…", color = Palette.sub)
            shown.isEmpty() -> Text("Nothing in this category.", color = Palette.sub)
            else -> LazyVerticalGrid(
                GridCells.Adaptive(112.dp), Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 6.dp, bottom = 40.dp, end = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                gridItems(shown, key = { it.id }) { v ->
                    PosterCard(v.name, v.poster, listOf(v.year, v.rating.let { if (it.isBlank()) "" else "★ $it" }).filter { it.isNotBlank() }.joinToString("  "), accent) {
                        if (series) open = v
                        else a.playVod(xc.movieUrl(v.id, v.ext), v.name, v.year, v.poster, "movie:${v.id}")
                    }
                }
            }
        }
    }
}

@Composable
private fun PosterCard(title: String, poster: String, meta: String, accent: Color, progress: Float = 0f, onClick: () -> Unit) {
    Column {
        Surface(
            onClick = onClick,
            modifier = Modifier.size(width = 112.dp, height = 166.dp),
            shape = ClickableSurfaceDefaults.shape(Palette.corners(10)),
            colors = ClickableSurfaceDefaults.colors(containerColor = Palette.card, focusedContainerColor = Palette.card),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f),
            border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Palette.focus))),
            glow = ClickableSurfaceDefaults.glow(focusedGlow = Glow(Palette.focus.copy(alpha = 0.3f), 12.dp)),
        ) {
            Text(title, color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 12.sp, maxLines = 4, modifier = Modifier.align(Alignment.Center).padding(8.dp))
            if (poster.isNotBlank()) AsyncImage(poster, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            if (progress > 0f) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color(0x80000000))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(accent))
            }
        }
        Text(title, color = Palette.text, fontFamily = Palette.design?.family(), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(112.dp).padding(top = 6.dp))
        if (meta.isNotBlank()) Text(meta, color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 11.sp, maxLines = 1, modifier = Modifier.width(112.dp))
    }
}

@Composable
private fun ResumeShelf(a: MainActivity, list: List<Resume>, accent: Color) {
    Shelf("Continue watching") {
        LazyRow(contentPadding = PaddingValues(horizontal = 48.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(list, key = { it.key }) { r ->
                PosterCard(r.title, r.poster, r.subtitle, accent, r.progress) { a.playVod(r.url, r.title, r.subtitle, r.poster, r.key) }
            }
        }
    }
}

@Composable
private fun SeriesDetail(a: MainActivity, xc: Xc, s: VodItem, accent: Color, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val eps by produceState<List<Episode>?>(null, s.id) {
        value = withContext(Dispatchers.IO) { runCatching { Vod.episodes(xc, s.id) }.getOrDefault(emptyList()) }
    }
    val resume = a.resume.value.associateBy { it.key }
    val first = remember { FocusRequester() }
    Row(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 8.dp)) {
        Column(Modifier.width(220.dp)) {
            Box(Modifier.size(width = 160.dp, height = 236.dp).clip(RoundedCornerShape(12.dp)).background(Palette.card)) {
                if (s.poster.isNotBlank()) AsyncImage(s.poster, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            Spacer(Modifier.height(12.dp))
            Text(s.name, color = Palette.text, fontFamily = Palette.design?.family(), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 3)
            Text(listOf(s.year, s.rating.let { if (it.isBlank()) "" else "★ $it" }).filter { it.isNotBlank() }.joinToString("  "), color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            Text(s.plot, color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 12.sp, maxLines = 8, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(24.dp))
        val list = eps
        when {
            list == null -> Text("Loading episodes…", color = Palette.sub)
            list.isEmpty() -> Text("No episodes found.", color = Palette.sub)
            else -> {
                LaunchedEffect(list) { delay(100); runCatching { first.requestFocus() } }
                LazyColumn(contentPadding = PaddingValues(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(list, key = { _, e -> e.id }) { i, e ->
                        val showSeason = i == 0 || list[i - 1].season != e.season
                        if (showSeason) Text("Season ${e.season}", color = Palette.text, fontFamily = Palette.design?.family(), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = if (i == 0) 0.dp else 12.dp, bottom = 4.dp))
                        val key = "ep:${e.id}"
                        val r = resume[key]
                        Surface(
                            onClick = { a.playVod(xc.episodeUrl(e.id, e.ext), e.title.ifBlank { "Episode ${e.num}" }, "${s.name} · S${e.season} E${e.num}", s.poster, key) },
                            modifier = Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                            shape = ClickableSurfaceDefaults.shape(Palette.corners(10)),
                            colors = ClickableSurfaceDefaults.colors(containerColor = Palette.card, focusedContainerColor = Palette.selected),
                            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.01f),
                            border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Palette.focus))),
                        ) {
                            Column(Modifier.padding(horizontal = 14.dp, vertical = 9.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("E${e.num}", color = accent, fontFamily = Palette.design?.family(), fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(44.dp))
                                    Text(e.title.ifBlank { "Episode ${e.num}" }, color = Palette.text, fontFamily = Palette.design?.family(), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    if (e.duration.isNotBlank()) Text(e.duration, color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 12.sp)
                                }
                                if (r != null) Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(3.dp).background(Color(0x40FFFFFF))) {
                                    Box(Modifier.fillMaxHeight().fillMaxWidth(r.progress).background(accent))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MultiviewCard(n: Int, accent: Color, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.size(width = 176.dp, height = 176.dp),
        shape = ClickableSurfaceDefaults.shape(Palette.corners(18)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Palette.card, focusedContainerColor = Palette.card),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.07f),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Palette.focus))),
        glow = ClickableSurfaceDefaults.glow(focusedGlow = Glow(Palette.focus.copy(alpha = 0.3f), 16.dp)),
    ) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(2) { r ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        repeat(2) { c ->
                            val on = r * 2 + c < n
                            Box(Modifier.size(width = 38.dp, height = 24.dp).clip(RoundedCornerShape(4.dp)).background(if (on) accent.copy(alpha = if (r + c == 0) 1f else 0.55f) else Palette.sub.copy(alpha = 0.2f)))
                        }
                    }
                }
            }
            Text("Multiview", color = Palette.text, fontFamily = Palette.design?.family(), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp))
            Text("Pick up to $n channels", color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 12.sp)
        }
    }
}

@Composable
private fun StreamPicker(a: MainActivity, g: Game, accent: Color) {
    val reported = a.reportedFeeds(g)
    val notice = guideNotice(a.guideLoading.value, a.epg.value.isEmpty())
    val channels = a.shownChannels.value
    val guide = a.epg.value
    val aliases = a.config.value?.networkAliases.orEmpty()
    val matches by produceState<List<GameStreamCandidate>?>(null, g, channels, guide, aliases, reported) {
        value = null
        while (true) {
            val scan = withContext(Dispatchers.Default) { a.gameScans.results(g, channels, guide, aliases) }
            val now = System.currentTimeMillis()
            if (now < scan.at || now >= scan.until) {
                value = null
                delay(100)
                continue
            }
            // A report changes presentation, never the shared scan.
            value = splitWrongFeeds(scan.rows, reported).let { it.first + it.second }
            delay(scan.until - now)
        }
    }
    val first = remember { FocusRequester() }
    BackHandler { a.streamPickerGame.value = null }
    LaunchedEffect(matches?.isEmpty()) { if (matches != null) { delay(100); runCatching { first.requestFocus() } } }
    // The picker often opens during a held OK press; ignore that key's release until a fresh press begins.
    var freshPress by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(Palette.bg.copy(alpha = 0.97f)).onPreviewKeyEvent { ev ->
        if (ev.key != Key.DirectionCenter && ev.key != Key.Enter && ev.key != Key.NumPadEnter) false
        else if (ev.type == KeyEventType.KeyDown && ev.nativeKeyEvent.repeatCount == 0) { freshPress = true; false }
        else !freshPress
    }) {
        Column(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 30.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${g.away.shortName.ifBlank { g.away.abbr }} at ${g.home.shortName.ifBlank { g.home.abbr }}", color = Palette.text, fontFamily = Palette.design?.family(), fontSize = 25.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                matches?.let { rows ->
                    val count = checkedFeeds(rows, reported, System.currentTimeMillis()).size
                    if (count > 0) Pill("$count GUIDE-CHECKED", Palette.live.copy(alpha = .14f), Palette.live)
                    else if (notice != null) Pill(notice.uppercase(), Palette.card, Palette.sub)
                    else if (rows.isNotEmpty()) Pill("NO CURRENT GUIDE MATCH", Palette.card, Palette.sub)
                    if (rows.size > count) {
                        Spacer(Modifier.width(10.dp))
                        Pill("${rows.size - count} OTHER", Palette.card, Palette.sub)
                    }
                }
            }
            Text("Choose a stream   ·   OK to watch   /   Back to cancel", color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp, bottom = 18.dp))
            when {
                matches == null -> Text("Scanning channels and guide…", color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 17.sp)
                matches!!.isEmpty() -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(if (notice != null && a.guideLoading.value) "Waiting for the guide. This list updates automatically."
                        else "No matching streams found for ${g.networks.joinToString().ifBlank { g.name }}.", color = Palette.text, fontFamily = Palette.design?.family(), fontSize = 17.sp)
                    PickButton("Close", false, accent, Modifier.focusRequester(first)) { a.streamPickerGame.value = null }
                }
                else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 34.dp)) {
                    items(matches!!, key = { it.channel.index }) { m ->
                        val nowNext = nowNext(guide[m.channel.tvgId])
                        val wrong = m.channel.tileKey() in reported
                        Surface(
                            onClick = {
                                a.streamPickerGame.value = null
                                if (wrong) a.restoreGameFeed(g, m.channel)
                                if (m.channel in a.shownChannels.value) a.play(m.channel, game = g)
                            },
                            modifier = Modifier.fillMaxWidth().height(76.dp).then(if (m == matches!!.first()) Modifier.focusRequester(first) else Modifier),
                            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
                            colors = ClickableSurfaceDefaults.colors(containerColor = Palette.card, focusedContainerColor = Palette.focus, contentColor = Palette.text, focusedContentColor = Palette.onFocus),
                            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.025f),
                        ) {
                            Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                AsyncImage(m.channel.logo, null, Modifier.size(42.dp))
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(m.channel.name, fontFamily = Palette.design?.family(), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(nowNext.first?.title ?: m.channel.group, fontFamily = Palette.design?.family(), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text(if (wrong) "REPORTED WRONG  ·  OK TO USE AGAIN" else m.reason.uppercase(), fontFamily = Palette.design?.family(), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MultiviewPicker(a: MainActivity, accent: Color) {
    val chans = a.shownChannels.value
    val guide = a.epg.value
    val showAdult = a.showAdult
    val gameOpts by produceState<List<Pair<Channel, String>>?>(null, a.games.value, chans) { value = a.liveGameChannels() }
    val sections = remember(chans, gameOpts, a.favorites.value, a.recents.value, showAdult) {
        val byName = chans.associateBy { it.name }
        val groups = chans.groupBy { it.group }.filterKeys { showAdult || !isAdultGroup(it) }
        buildList<Pair<String, List<Pair<Channel, String>>>> {
            add("Live games" to gameOpts.orEmpty())
            add("Favorites" to chans.filter { it.name in a.favorites.value }.map { it to it.name })
            add("Recently watched" to a.recents.value.mapNotNull { byName[it] }.map { it to it.name })
            groups.forEach { (g, list) -> add(g to list.map { it to it.name }) }
        }.filter { it.second.isNotEmpty() || it.first == "Live games" }
    }
    var section by remember { mutableStateOf(0) }
    val opts = sections.getOrNull(section)?.second.orEmpty()
    val picked = remember { mutableStateListOf<Pair<Channel, String>>() }
    val first = remember { FocusRequester() }
    val startReq = remember { FocusRequester() }
    val now = System.currentTimeMillis()
    BackHandler { a.mvPicker.value = false }
    LaunchedEffect(Unit) { delay(150); runCatching { first.requestFocus() } }
    Box(Modifier.fillMaxSize().background(Palette.bg.copy(alpha = 0.97f))) {
        Column(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 28.dp)) {
            Text("Multiview", color = Palette.text, fontFamily = Palette.design?.family(), fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text("Choose 2–4 distinct channels. Each may need a connection. ChanMesh can share a channel already playing.", color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp, bottom = 14.dp))
            Row(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.width(240.dp), verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(bottom = 40.dp)) {
                    items(sections.size, key = { "$it:${sections[it].first}" }) { i ->
                        val (name, list) = sections[i]
                        Surface(
                            onClick = { section = i },
                            modifier = Modifier.fillMaxWidth().height(38.dp).onFocusChanged { if (it.isFocused) section = i }.then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                            shape = ClickableSurfaceDefaults.shape(Palette.corners(10)),
                            colors = ClickableSurfaceDefaults.colors(containerColor = if (i == section) Palette.selected else Color.Transparent, focusedContainerColor = Palette.focus, contentColor = if (i == section) Palette.focus else Palette.sub, focusedContentColor = Palette.onFocus),
                            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
                        ) {
                            Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(name, fontFamily = Palette.design?.family(), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Text(if (name == "Live games" && gameOpts == null) "…" else "${list.size}", fontFamily = Palette.design?.family(), fontSize = 12.sp)
                            }
                        }
                    }
                }
                Spacer(Modifier.width(20.dp))
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 40.dp)) {
                    if (opts.isEmpty()) item("empty") {
                        Text(if (gameOpts == null) "Finding live games…" else "No live games with a channel right now.", color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
                    }
                    items(opts.size, key = { "$section-${opts[it].first.index}" }) { i ->
                        val o = opts[i]
                        val n = picked.indexOfFirst { it.first.tileKey() == o.first.tileKey() }
                        val onNow = guide[o.first.tvgId]?.firstOrNull { now in it.start until it.stop }?.title
                        PickRow(o.second, onNow, n + 1, accent) {
                            if (n >= 0) picked.removeAt(n) else if (picked.size < MultiviewActivity.MAX) picked += o
                        }
                    }
                }
                Spacer(Modifier.width(28.dp))
                Column(Modifier.width(280.dp).focusRestorer { startReq }.focusGroup()) {
                    PickButton(if (picked.size >= 2) "Start multiview" else "Pick at least 2", picked.size >= 2, accent, Modifier.focusRequester(startReq)) { a.startMultiview(picked.toList()) }
                    Spacer(Modifier.height(10.dp))
                    PickButton("Cancel", false, accent) { a.mvPicker.value = false }
                    Spacer(Modifier.height(20.dp))
                    Text("Selected ${picked.size} of ${MultiviewActivity.MAX}", color = Palette.text, fontFamily = Palette.design?.family(), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    picked.forEachIndexed { i, p -> Text("${i + 1}.  ${p.second}", color = Palette.sub, fontFamily = Palette.design?.family(), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp)) }
                }
            }
        }
    }
}

@Composable
private fun PickButton(label: String, primary: Boolean, accent: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(44.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(containerColor = if (primary) Palette.selected else Palette.card, focusedContainerColor = Palette.focus, contentColor = Palette.text, focusedContentColor = Palette.onFocus),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.03f),
    ) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(label, fontFamily = Palette.design?.family(), fontSize = 15.sp, fontWeight = FontWeight.SemiBold) } }
}

@Composable
private fun PickRow(label: String, sub: String?, n: Int, accent: Color, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(48.dp),
        shape = ClickableSurfaceDefaults.shape(Palette.corners(10)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Palette.card, focusedContainerColor = Palette.focus, contentColor = Palette.text, focusedContentColor = Palette.onFocus),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.01f),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(24.dp).clip(CircleShape).background(if (n > 0) Palette.focus else Color(0x22FFFFFF)), contentAlignment = Alignment.Center) {
                if (n > 0) Text("$n", color = Palette.onFocus, fontFamily = Palette.design?.family(), fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text(label, fontFamily = Palette.design?.family(), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (sub != null) Text(sub, fontFamily = Palette.design?.family(), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.alpha(0.7f))
            }
        }
    }
}

@file:OptIn(ExperimentalTvMaterial3Api::class)

package tv.vanilla.live

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import androidx.tv.material3.*
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class MainActivity : ComponentActivity() {
    internal val livePlayback = LivePlayback(this)
    private val previewBack = PreviewBack()
    private val multiviewResult = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            val url = result.data?.getStringExtra("url")
            channels.value.firstOrNull { it.url == url }?.let { play(it) }
        }
    }
    lateinit var settings: Settings
    val config = mutableStateOf<LiveConfig?>(null)
    val channels = mutableStateOf<List<Channel>>(emptyList())
    val shownChannels = derivedStateOf {
        channels.value.filter { (showAdult || !isAdultGroup(it.group)) && (look.value.emptySlots || !isEmptySlot(it.name)) }
    }
    val epg = mutableStateOf<Map<String, List<Programme>>>(emptyMap())
    internal val gameScans = GameScans()
    internal val guideLoading = mutableStateOf(true)
    val games = mutableStateOf<List<Game>>(emptyList())
    val favorites = mutableStateOf<Set<String>>(emptySet())
    val status = mutableStateOf("Loading…")
    val look = mutableStateOf(Look())
    val profile = mutableStateOf(DEFAULT_PROFILES[0])

    val recents = mutableStateOf<List<String>>(emptyList())
    val showPicker = mutableStateOf(false)
    val pinFor = mutableStateOf<Profile?>(null)
    enum class AdultPinAction(val title: String) {
        Set("Set a four-digit adult PIN"), Unlock("Enter the adult PIN"), Remove("Enter the adult PIN to remove it")
    }
    val adultPin = mutableStateOf("")
    val adultPinAction = mutableStateOf<AdultPinAction?>(null)
    private val adultUnlocked = mutableStateOf(false)
    val showAdult get() = look.value.adult && !profile.value.kids && (adultPin.value.isBlank() || adultUnlocked.value)
    private var askedProfile = false
    private var resumed = false
    val typed = mutableStateOf("")
    val resumeLast = mutableStateOf(false)
    var searching = false
    val searchNow = mutableIntStateOf(0)
    /** A tab to open from the home screen, e.g. "sports". */
    val openTab = mutableStateOf<String?>(null)
    val reminders = mutableStateOf<Set<String>>(emptySet())
    val ticker = mutableIntStateOf(1)
    val sportsOrder = mutableIntStateOf(0)
    val kickoff = mutableStateOf<Pair<Game, Channel>?>(null)
    val streamPickerGame = mutableStateOf<Game?>(null)
    internal val checkingGame = mutableStateOf<String?>(null)
    private val selection = GameSelection { checkingGame.value = it }
    private var consumedGameBack = false
    internal fun cancelGameCheck() = selection.cancel()
    private fun checkGame(g: Game, use: (List<GameStreamCandidate>) -> Unit) {
        val label = listOf(g.away.abbr, g.home.abbr).filter { it.isNotBlank() }.joinToString(" at ").ifBlank { g.name }
        selection.start(lifecycleScope, label, { confirmedGameOrder(g) }, use)
    }
    /** The game last opened from the board, so Back can return focus to its card. */
    val returnGame = mutableStateOf<String?>(null)
    val gameRestore = mutableIntStateOf(0)
    internal val wrongFeeds = mutableStateOf<List<WrongFeed>>(emptyList())

    private fun saveWrongFeeds(next: List<WrongFeed>) {
        wrongFeeds.value = next
        settings.wrongFeeds = encodeWrongFeeds(next)
    }

    /** The viewer says this feed is showing something else: keep it away from this matchup for a while and move on. */
    fun reportWrongGame(g: Game, ch: Channel) {
        saveWrongFeeds(markWrongFeed(wrongFeeds.value, gameKey(g), ch.tileKey(), System.currentTimeMillis()))
        android.util.Log.i("TumbleHealth", "wrong_game")
        checkGame(g) { matches ->
            val order = matches.filter { it.channel.url != ch.url }
            val next = order.firstOrNull()
            if (next != null) {
                Toast.makeText(this@MainActivity, "Thanks. Skipping ${ch.name} for this game and trying ${next.channel.name}", Toast.LENGTH_LONG).show()
                play(next.channel, game = g, gameOrder = order)
            } else {
                Toast.makeText(this@MainActivity, "Thanks. ${ch.name} is skipped for this game. No other guide-checked feed right now", Toast.LENGTH_LONG).show()
                streamPickerGame.value = g
            }
        }
    }

    fun restoreGameFeed(g: Game, ch: Channel) =
        saveWrongFeeds(clearWrongFeed(wrongFeeds.value, gameKey(g), ch.tileKey(), System.currentTimeMillis()))

    fun reportedFeeds(g: Game) = wrongFeedsFor(wrongFeeds.value, gameKey(g), System.currentTimeMillis())

    /** Channels a game may be matched against: the visible lineup minus feeds reported wrong for it. */
    fun gamePool(g: Game): List<Channel> {
        val wrong = reportedFeeds(g)
        return if (wrong.isEmpty()) shownChannels.value else shownChannels.value.filter { it.tileKey() !in wrong }
    }

    fun toggleReminder(g: Game) {
        cancelGameCheck()
        if (g.state != "pre") { streamPickerGame.value = g; return }
        val k = gameKey(g)
        val s = reminders.value.toMutableSet()
        val on = s.add(k)
        if (!on) s.remove(k)
        reminders.value = s
        settings.reminders = s
        Toast.makeText(this, if (on) "We'll pop up when ${g.away.shortName} at ${g.home.shortName} starts" else "Reminder off", Toast.LENGTH_SHORT).show()
    }

    fun setTicker(v: Int) { ticker.intValue = v.coerceIn(0, 2); settings.ticker = ticker.intValue }
    fun setSportsOrder(v: Int) { sportsOrder.intValue = v.coerceIn(0, 2); settings.sportsOrder = sportsOrder.intValue }

    private fun checkKickoff() {
        if (kickoff.value != null || !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return
        val c = config.value ?: return
        val due = dueKickoffs(games.value, c.favoriteTeams, reminders.value)
        if (due.isEmpty()) return
        lifecycleScope.launch {
            for (g in due) {
                val pool = gamePool(g)
                val ch = withContext(Dispatchers.Default) { findChannelForGame(g, pool, epg.value, c.networkAliases) } ?: continue
                if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) || kickoff.value != null) return@launch
                if (!Repo.notified.add(gameKey(g)) || livePlayback.channel?.url == ch.url) continue
                kickoff.value = g to ch
                window.decorView.postDelayed({ if (kickoff.value?.first == g) kickoff.value = null }, 30_000)
                break
            }
        }
    }
    private val commitTyped = Runnable {
        val i = findByNumber(channels.value, typed.value)
        if (i >= 0) play(channels.value[i]) else Toast.makeText(this, "No channel ${typed.value}", Toast.LENGTH_SHORT).show()
        typed.value = ""
    }

    private val backTimer = android.os.Handler(android.os.Looper.getMainLooper())
    private fun canExpandPreview() =
        livePlayback.presentation.mode == LivePresentation.Mode.Preview && hasWindowFocus() &&
            adultPinAction.value == null && pinFor.value == null && !showPicker.value && !mvPicker.value &&
            sourceChannel.value == null && streamPickerGame.value == null && cellMenu.value == null &&
            kickoff.value == null && showRemind.value == null && checkingGame.value == null

    private fun expandHeldPreview(start: Long, now: Long, timeout: Int) {
        if (previewBack.takeHold(start, now, timeout) && canExpandPreview())
            livePlayback.presentation.showFullscreen()
    }

    private fun handlePreviewBack(event: KeyEvent): Boolean {
        val start = event.downTime
        val timeout = android.view.ViewConfiguration.getLongPressTimeout()
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                previewBack.down(start, event.repeatCount, event.isLongPress)
                if (event.repeatCount == 0) {
                    backTimer.removeCallbacksAndMessages(null)
                    backTimer.postAtTime({
                        expandHeldPreview(start, android.os.SystemClock.uptimeMillis(), timeout)
                    }, start + timeout)
                }
                expandHeldPreview(start, event.eventTime, timeout)
            }
            KeyEvent.ACTION_UP -> {
                backTimer.removeCallbacksAndMessages(null)
                when (previewBack.release(start, event.eventTime, timeout, event.isCanceled || !canExpandPreview())) {
                    true -> livePlayback.presentation.showFullscreen()
                    false -> onBackPressedDispatcher.onBackPressed()
                    null -> Unit
                }
            }
        }
        return true
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val k = event.keyCode
        if (k == KeyEvent.KEYCODE_BACK) {
            if (previewBack.active && (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0))
                return handlePreviewBack(event)
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) consumedGameBack = cancelGameCheck()
            if (consumedGameBack) {
                if (event.action == KeyEvent.ACTION_UP) consumedGameBack = false
                return true
            }
        }
        if (checkingGame.value != null && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            when (k) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN,
                KeyEvent.KEYCODE_LAST_CHANNEL, KeyEvent.KEYCODE_GUIDE, KeyEvent.KEYCODE_MENU,
                KeyEvent.KEYCODE_SEARCH, in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> cancelGameCheck()
            }
        }
        showRemind.value?.let { (_, ch) ->
            val ok = k == android.view.KeyEvent.KEYCODE_DPAD_CENTER || k == android.view.KeyEvent.KEYCODE_ENTER
            if (ok || k == android.view.KeyEvent.KEYCODE_BACK) {
                if (event.action == android.view.KeyEvent.ACTION_UP) { showRemind.value = null; if (ok) play(ch) }
                return true
            }
        }
        // Previous-channel button in the guide: back to the last channel watched.
        if (k == android.view.KeyEvent.KEYCODE_LAST_CHANNEL && livePlayback.presentation.mode != LivePresentation.Mode.Fullscreen) {
            if (event.action == android.view.KeyEvent.ACTION_UP) livePlayback.showPrevious()
            return true
        }
        kickoff.value?.let { (game, ch) ->
            val ok = k == android.view.KeyEvent.KEYCODE_DPAD_CENTER || k == android.view.KeyEvent.KEYCODE_ENTER
            if (ok || k == android.view.KeyEvent.KEYCODE_BACK) {
                if (event.action == android.view.KeyEvent.ACTION_UP) { kickoff.value = null; if (ok) play(ch, game = game) }
                return true
            }
        }
        if (adultPinAction.value != null) return super.dispatchKeyEvent(event)
        if (k == KeyEvent.KEYCODE_BACK && canExpandPreview()) return handlePreviewBack(event)
        if (livePlayback.presentation.mode == LivePresentation.Mode.Fullscreen && streamPickerGame.value == null) {
            return livePlayback.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)
        }
        if (k == android.view.KeyEvent.KEYCODE_SEARCH && pinFor.value == null && !showPicker.value) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN) searchNow.intValue++
            return true
        }
        if (!searching && pinFor.value == null && k in android.view.KeyEvent.KEYCODE_0..android.view.KeyEvent.KEYCODE_9) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                typed.value = (typed.value + (k - android.view.KeyEvent.KEYCODE_0)).takeLast(5)
                window.decorView.removeCallbacks(commitTyped)
                window.decorView.postDelayed(commitTyped, 1_800)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    val recordTo = mutableStateOf("box")
    val recTick = mutableIntStateOf(0)
    fun setRecordDrive(path: String) { settings.recordDrive = path; recTick.intValue++ }

    fun setRecordTo(v: String) { recordTo.value = if (v == "server") "server" else "box"; settings.recordTo = recordTo.value }
    fun isRecording(ch: Channel, p: Programme) = Recorder.isScheduled(this, ch, p)
    fun toggleRecord(ch: Channel, p: Programme) {
        val dvr = config.value?.dvr
        val now = System.currentTimeMillis()
        if (recordTo.value == "server" && dvr != null && !Recorder.isScheduled(this, ch, p)) {
            val id = Catchup.channelId(ch) ?: run { Toast.makeText(this, "The server DVR doesn't list ${ch.name}", Toast.LENGTH_SHORT).show(); return }
            lifecycleScope.launch {
                val r = withContext(Dispatchers.IO) { runCatching { dvr.schedule(id, ch.name, p) } }
                Toast.makeText(this@MainActivity, if (r.isSuccess) "The server DVR will record ${p.title}" else "Couldn't schedule: ${r.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
                recTick.intValue++
            }
            return
        }
        val on = !Recorder.isScheduled(this, ch, p)
        if (on) Recorder.schedule(this, ch, p) else Recorder.cancel(this, p.start, ch.url)
        Toast.makeText(this, if (!on) "Recording cancelled" else if (p.start <= now) "Recording ${p.title} on this TV" else "Will record ${p.title} at ${fmtTime(p.start)}", Toast.LENGTH_SHORT).show()
        recTick.intValue++
    }

    fun setResumeLast(v: Boolean) { resumeLast.value = v; settings.resumeLast = v }

    fun cycleProfile() { showPicker.value = true }

    fun profileIndex() = (config.value?.profiles ?: DEFAULT_PROFILES).indexOfFirst { it.name == profile.value.name }

    fun requestProfile(p: Profile) {
        if (p.pin.isNotBlank() && p.name != profile.value.name) { pinFor.value = p; return }
        setProfile(p)
        showPicker.value = false
    }

    fun unlock(pin: String): Boolean {
        val p = pinFor.value ?: return false
        if (pin != p.pin) return false
        pinFor.value = null
        showPicker.value = false
        setProfile(p)
        return true
    }

    private fun setProfile(p: Profile) {
        if (profile.value != p) cancelGameCheck()
        if (profile.value.name != p.name) {
            livePlayback.close()
            adultUnlocked.value = false
        }
        profile.value = p
        settings.profile = p.name
        favorites.value = settings.favoritesFor(p.name)
        recents.value = settings.recentsFor(p.name)
        resume.value = ResumeStore.all(this, p.name)
    }

    val resume = mutableStateOf<List<Resume>>(emptyList())

    fun playVod(url: String, title: String, subtitle: String, poster: String, key: String, who: String = profile.value.name, apiKey: String? = null) {
        cancelGameCheck()
        livePlayback.close()
        startActivity(
            Intent(this, VodPlayerActivity::class.java)
                .putExtra("url", url).putExtra("title", title).putExtra("subtitle", subtitle)
                .putExtra("poster", poster).putExtra("key", key).putExtra("profile", who).putExtra("apikey", apiKey)
        )
    }

    /** Refreshes the snapshot the home screen widgets read. */
    fun writeGlance() {
        val p = profile.value.name
        val ch = shownChannels.value.filterNot { isAdultGroup(it.group) }; val g = epg.value; val f = favorites.value; val r = recents.value; val gm = games.value
        if (channels.value.isEmpty()) return
        val appearance = look.value
        lifecycleScope.launch(Dispatchers.IO) { Glance.write(this@MainActivity, p, ch, g, f, r, gm, Repo.favTeams, appearance.onNow, appearance.channelNumbers) }
        if (Glance.teamsAge(this) > 30 * 60_000L && Repo.favTeams.isNotEmpty()) lifecycleScope.launch(Dispatchers.IO) {
            Glance.writeTeams(this@MainActivity, fetchTeamSchedules(Repo.leagues, Repo.favTeams))
        }
    }

    override fun onStop() {
        cancelGameCheck()
        consumedGameBack = false
        super.onStop()
        backTimer.removeCallbacksAndMessages(null)
        previewBack.reset()
        livePlayback.onStop()
        writeGlance()
    }

    override fun onStart() {
        super.onStart()
        livePlayback.onStart()
    }

    override fun onDestroy() {
        livePlayback.release()
        window.decorView.removeCallbacks(commitTyped)
        super.onDestroy()
    }

    private var baseLook = Look()
    private fun applyAppearance(base: Look) {
        baseLook = base
        look.value = homeLook(base)
        Palette.apply(look.value)
    }

    override fun onResume() {
        super.onResume()
        resumeTick.intValue++
        if (::settings.isInitialized) recents.value = settings.recentsFor(profile.value.name)
        // Downloads fail while the TV sleeps; coming back with a missing or old guide fetches it again.
        val hasGuide = config.value?.feeds()?.any { it.epg.isNotBlank() } == true
        if (resumed && channels.value.isNotEmpty() && (hasGuide && Repo.epgAgeMs(this) > 2 * 3_600_000L || Repo.playlistAgeMs(this) > 3_600_000L)) reload()
        if (SharedPrefs.changed && ::settings.isInitialized) {
            SharedPrefs.changed = false
            favorites.value = settings.favoritesFor(profile.value.name)
            Look.load(this)?.let { baseLook = it }
        }
        applyAppearance(baseLook)
        resume.value = ResumeStore.all(this, profile.value.name)
    }


    /** True while the Home screen's theme is styling the player. */
    fun homeThemed() = getSharedPreferences("home_style", MODE_PRIVATE).contains("palette")

    fun setLook(l: Look) {
        if (l.design != look.value.design || l.accent != look.value.accent || l.background != look.value.background) {
            getSharedPreferences("home_style", MODE_PRIVATE).edit().clear().apply()
            baseLook = l.copy(scene = null)
        } else {
            baseLook = l.copy(accent = baseLook.accent, background = baseLook.background, scene = null, design = baseLook.design)
        }
        look.value = homeLook(baseLook)
        if (!showAdult && livePlayback.channel?.let { isAdultGroup(it.group) } == true) livePlayback.close()
        Palette.apply(look.value)
        baseLook.save(this)
    }

    fun toggleAdult() {
        if (profile.value.kids) return
        if (showAdult) {
            adultUnlocked.value = false
            setLook(look.value.copy(adult = false))
        } else if (adultPin.value.isNotBlank()) adultPinAction.value = AdultPinAction.Unlock
        else setLook(look.value.copy(adult = true))
        writeGlance()
    }

    fun submitAdultPin(pin: String): Boolean {
        if (profile.value.kids) return false
        when (adultPinAction.value) {
            AdultPinAction.Set -> {
                settings.adultPin = pin
                adultPin.value = pin
                adultUnlocked.value = false
                setLook(look.value.copy(adult = false))
            }
            AdultPinAction.Unlock -> {
                if (pin != adultPin.value) return false
                adultUnlocked.value = true
                setLook(look.value.copy(adult = true))
            }
            AdultPinAction.Remove -> {
                if (pin != adultPin.value) return false
                settings.adultPin = ""
                adultPin.value = ""
                setLook(look.value.copy(adult = false))
            }
            null -> return false
        }
        adultPinAction.value = null
        writeGlance()
        return true
    }
    /** "xtream" or "m3u" while the add-source form is open. */
    val sourceForm = mutableStateOf<String?>(null)

    fun addSource(src: Source) {
        settings.sources = settings.sources.filter { it.m3u() != src.m3u() } + src
        reload(true)
    }

    fun removeSource(src: Source) {
        settings.sources = settings.sources.filter { it.m3u() != src.m3u() }
        reload(true)
    }
    private var pendingTune: String? = null
    /** Wall-clock time a Rooms "start together" tune should begin playing (0 = right away). */
    private var pendingStartAt = 0L
    private var pendingVod: String? = null
    private val reloadLock = Mutex()

    internal suspend fun refreshLiveLineup(): List<Channel>? = reloadLock.withLock {
        val feeds = config.value?.feeds().orEmpty()
        if (feeds.isEmpty()) return@withLock null
        withContext(Dispatchers.IO) { runCatching { Repo.loadPlaylist(this@MainActivity, feeds) }.getOrNull() }
            ?.also { channels.value = it }
    }
    val openSeries = mutableStateOf<VodItem?>(null)

    /** "m:<id>" plays a movie, "s:<id>" opens a series; both come from the home screen's "New on" widget. */
    private fun openPendingVod() {
        val v = pendingVod ?: return
        val xc = config.value?.let { it.xc ?: it.vodSources.firstOrNull()?.second } ?: return
        pendingVod = null
        val item = runCatching { org.json.JSONObject(Glance.file(this).readText()).optJSONArray("newVod") }.getOrNull()?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.firstOrNull { (if (it.optBoolean("series")) "s:" else "m:") + it.optString("id") == v }
        }
        val id = v.drop(2)
        val title = item?.optString("title") ?: ""
        val poster = item?.optString("poster") ?: ""
        if (v.startsWith("m:")) playVod(xc.movieUrl(id, item?.optString("ext") ?: ""), title, item?.optString("year") ?: "", poster, "movie:$id")
        else openSeries.value = VodItem(id, title, poster, "", "", item?.optString("year") ?: "", "", true, false)
    }

    private fun refreshNewVod(xc: Xc) {
        if (Glance.newVodAge(this) < 6 * 3600_000L) return
        lifecycleScope.launch(Dispatchers.IO) {
            val items = org.json.JSONArray()
            val movies = runCatching { Vod.newest(this@MainActivity, xc, false) }.getOrNull()
            val shows = runCatching { Vod.newest(this@MainActivity, xc, true) }.getOrNull()
            if (movies == null && shows == null) return@launch
            val m = movies ?: org.json.JSONArray(); val sh = shows ?: org.json.JSONArray()
            for (i in 0 until maxOf(m.length(), sh.length())) {
                m.optJSONObject(i)?.let { items.put(it) }; sh.optJSONObject(i)?.let { items.put(it) }
            }
            Glance.writeNewVod(this@MainActivity, items)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        adultPin.value = settings.adultPin
        favorites.value = settings.favoritesFor(settings.profile)
        resumeLast.value = settings.resumeLast
        recordTo.value = settings.recordTo
        if (Recorder.scheduled(this).isNotEmpty()) RecordService.kick(this)
        reminders.value = settings.reminders
        wrongFeeds.value = parseWrongFeeds(settings.wrongFeeds, System.currentTimeMillis())
        ticker.intValue = settings.ticker
        sportsOrder.intValue = settings.sportsOrder
        val fresh = applyIntent(intent)
        setContent { LiveApp(this) }
        reload(fresh)
        lifecycleScope.launch {
            while (true) {
                config.value?.let { c -> games.value = withContext(Dispatchers.IO) { fetchGames(c.leagues) }; Repo.games = games.value }
                writeGlance()
                config.value?.xc?.let { x -> withContext(Dispatchers.IO) { runCatching { Catchup.load(x) } } }
                checkKickoff()
                checkShowReminder()
                delay(30_000)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        cancelGameCheck()
        super.onNewIntent(intent)
        if (applyIntent(intent)) reload(true) else { pendingTune?.let { tryTune() }; openPendingVod() }
    }

    /**
     * Extras: config_url, config_b64, prefs_b64, m3u_url, epg_url, xc_url, xc_user, xc_pass, tune (channel name or "game:<team abbr>").
     * Returns true when the source settings changed.
     */
    private fun applyIntent(i: Intent?): Boolean {
        if (i == null) return false
        var changed = false
        i.getStringExtra("config_url")?.let { settings.configUrl = it; changed = true }
        i.getStringExtra("config_b64")?.let { b64 ->
            runCatching { File(filesDir, "config.json").writeText(String(android.util.Base64.decode(b64, android.util.Base64.DEFAULT))) }
            changed = true
        }
        i.getStringExtra("prefs_b64")?.let { b64 ->
            runCatching {
                val json = org.json.JSONObject(String(android.util.Base64.decode(b64, android.util.Base64.DEFAULT)))
                SharedPrefs.import(this, json)
                changed = true
            }
        }
        i.getStringExtra("m3u_url")?.let { settings.m3uOverride = it; changed = true }
        i.getStringExtra("epg_url")?.let { settings.epgOverride = it; changed = true }
        val xcUrl = i.getStringExtra("xc_url")
        val xcUser = i.getStringExtra("xc_user")
        val xcPass = i.getStringExtra("xc_pass")
        if (xcUrl != null && xcUser != null && xcPass != null) {
            val xc = xtreamOverride(xcUrl, xcUser, xcPass)
            if (xc != null || (xcUrl.isBlank() && xcUser.isBlank() && xcPass.isBlank())) {
                settings.xcOverride = xc
                changed = true
            }
        }
        pendingTune = i.getStringExtra("tune")
        pendingStartAt = i.getStringExtra("start_in")?.toLongOrNull()?.let { System.currentTimeMillis() + it } ?: 0L
        i.getStringExtra("tab")?.let { openTab.value = it }
        i.getStringExtra("vod_id")?.let { pendingVod = it }
        i.getStringExtra("vod_key")?.let { key ->
            ResumeStore.get(this, settings.profile, key)?.let { r -> playVod(r.url, r.title, r.subtitle, r.poster, r.key, settings.profile) }
        }
        return changed
    }

    /** [force] skips the cached lineup and guide, e.g. after new settings or a manual reload. */
    fun reload(force: Boolean = false) {
        lifecycleScope.launch { reloadLock.withLock {
            guideLoading.value = true
            try {
            status.value = "Loading…"
            val cfgFile = File(filesDir, "config.json")
            val cfgText = withContext(Dispatchers.IO) {
                settings.configUrl.takeIf { it.isNotBlank() }?.let { url ->
                    runCatching { httpGet(url).also { cfgFile.writeText(it) } }.getOrNull()
                } ?: cfgFile.takeIf { it.exists() }?.readText()
            }
            val c = parseLiveConfig(cfgText, settings)
            config.value = c
            openPendingVod()
            (c.xc ?: c.vodSources.firstOrNull()?.second)?.let { refreshNewVod(it) }
            Repo.leagues = c.leagues; Repo.favTeams = c.favoriteTeams; Repo.aliases = c.networkAliases
            setProfile(c.profiles.firstOrNull { it.name == settings.profile } ?: c.profiles.first())
            if (!askedProfile && c.askProfile && c.profiles.size > 1) { askedProfile = true; showPicker.value = true }
            val l = Look.load(this@MainActivity) ?: Look.fromJson(runCatching { org.json.JSONObject(cfgText ?: "{}").optJSONObject("livetv")?.optJSONObject("look") }.getOrNull())
            applyAppearance(l)
            val feeds = c.feeds()
            guideLoading.value = feeds.any { it.epg.isNotBlank() }
            val feedsKey = Repo.feedsKey(feeds)
            Repo.selectFeeds(feedsKey)
            channels.value = Repo.channels
            epg.value = Repo.epg
            if (feeds.isEmpty()) {
                status.value = "setup"
                return@withLock
            }
            // Show the last lineup and guide right away, then refresh from the server.
            val t0 = System.currentTimeMillis()
            fun mark(what: String) = android.util.Log.i("VanillaLive", "$what at ${System.currentTimeMillis() - t0} ms")
            val cached = withContext(Dispatchers.IO) { Repo.loadCachedPlaylist(this@MainActivity, feedsKey); Repo.channels }
            if (cached.isNotEmpty()) { channels.value = cached; status.value = ""; mark("cached playlist ${cached.size}") }
            if (cached.isNotEmpty() && Repo.epg.isEmpty()) {
                withContext(Dispatchers.IO) { Repo.loadCachedEpg(this@MainActivity, feedsKey) }
                epg.value = Repo.epg
                mark("cached guide ${Repo.epg.size}")
            }
            launch { games.value = withContext(Dispatchers.IO) { fetchGames(c.leagues) } }
            // A lineup saved by an older version of the app is refreshed right away.
            val updatedAgo = System.currentTimeMillis() - runCatching { packageManager.getPackageInfo(packageName, 0).lastUpdateTime }.getOrDefault(0L)
            val age = Repo.playlistAgeMs(this@MainActivity)
            val stale = force || cached.isEmpty() || age > 3_600_000L || age > updatedAgo
            val refresh = if (!stale) null else withContext(Dispatchers.IO) { runCatching { Repo.loadPlaylist(this@MainActivity, feeds) } }
            val list = refresh?.getOrNull()
            if (list == null && cached.isEmpty()) {
                status.value = "Can't load playlist: ${sourceError(refresh?.exceptionOrNull())}"
                return@withLock
            }
            mark("playlist ${list?.size}")
            if (list != null) {
                channels.value = list
                status.value = if (list.isEmpty()) "Playlist is empty — check your source or device lineup" else ""
            }
            val chans = channels.value
            val epgUrls = feeds.map { it.epg }
            if (epgUrls.any { it.isNotBlank() } && (force || Repo.epgAgeMs(this@MainActivity) > 2 * 3_600_000L || (list != null && guideLineupChanged(cached, list)))) {
                withContext(Dispatchers.IO) { Repo.loadEpg(this@MainActivity, feedsKey, epgUrls, chans) }
                epg.value = Repo.epg
                writeGlance()
                mark("guide ${Repo.epg.size}")
            }
            guideLoading.value = false
            if (!resumed && pendingTune == null && settings.resumeLast) {
                shownChannels.value.firstOrNull { it.url == settings.lastChannel }?.let { preview(it) }
            }
            resumed = true
            tryTune()
            } finally { guideLoading.value = false }
        } }
    }

    private fun tryTune() {
        val q = pendingTune ?: return
        val list = channels.value
        if (list.isEmpty()) return
        pendingTune = null
        val startAt = pendingStartAt.also { pendingStartAt = 0L }
        lifecycleScope.launch {
            val ch = withContext(Dispatchers.Default) {
                if (q.startsWith("game:")) {
                    val abbr = q.removePrefix("game:").uppercase()
                    games.value.firstOrNull { it.home.abbr == abbr || it.away.abbr == abbr }
                        ?.let { findChannelForGame(it, gamePool(it), epg.value, config.value?.networkAliases.orEmpty()) }
                } else {
                    list.firstOrNull { it.name.equals(q, true) } ?: list.firstOrNull { it.name.contains(q, true) }
                }
            }
            if (ch != null) play(ch, startAt) else Toast.makeText(this@MainActivity, "No channel for \"$q\"", Toast.LENGTH_SHORT).show()
        }
    }

    fun gameOptions(g: Game) = toggleReminder(g)
    val cellMenu = mutableStateOf<Pair<Channel, Programme?>?>(null)
    val resumeTick = mutableIntStateOf(0)
    fun lastChannelUrl() = livePlayback.channel?.url ?: if (::settings.isInitialized) settings.lastChannel else ""

    val showRemind = mutableStateOf<Pair<String, Channel>?>(null)
    fun hasShowReminder(ch: Channel, p: Programme) = remindKey(ch, p) in settings.showReminders
    fun toggleShowReminder(ch: Channel, p: Programme) {
        val k = remindKey(ch, p)
        val now = System.currentTimeMillis()
        val cur = settings.showReminders.filter { (it.substringBefore('\t').toLongOrNull() ?: 0L) > now - 3_600_000L }.toSet()
        val on = k !in cur
        settings.showReminders = if (on) cur + k else cur - k
        Toast.makeText(this, if (on) "We'll pop up when ${p.title} starts at ${fmtTime(p.start)}" else "Reminder off", Toast.LENGTH_SHORT).show()
    }
    private fun checkShowReminder() {
        if (showRemind.value != null || kickoff.value != null || !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return
        val visible = shownChannels.value
        val eligible = settings.showReminders.filterTo(mutableSetOf()) { reminder ->
            val url = reminder.substringAfter('\t', "").substringBefore('\t')
            visible.any { it.url == url }
        }
        val (k, url, title) = dueShowReminder(eligible) ?: return
        val ch = visible.firstOrNull { it.url == url } ?: return
        Repo.notified += k
        val prompt = title to ch
        showRemind.value = prompt
        window.decorView.postDelayed({ if (showRemind.value === prompt) showRemind.value = null }, 60_000)
    }

    /** Past or current show from the start, when the source exposes an archive. */
    fun playCatchup(ch: Channel, p: Programme) {
        val url = Catchup.url(ch, p) ?: return play(ch)
        playVod(url, p.title, "${ch.name}  ·  ${fmtTime(p.start)}", ch.logo, "catchup:${ch.url}:${p.start}")
    }

    fun play(ch: Channel, startAt: Long = 0L, sourceUrl: String? = null, game: Game? = null, gameOrder: List<GameStreamCandidate>? = null) {
        cancelGameCheck()
        if (game != null) returnGame.value = gameKey(game)
        livePlayback.play(ch, preview = false, startAt = startAt, sourceUrl = sourceUrl, game = game, gameOrder = gameOrder)
    }

    fun preview(ch: Channel) {
        cancelGameCheck()
        livePlayback.play(ch, preview = true)
    }

    internal fun recordLiveTune(ch: Channel) {
        settings.lastChannel = ch.url
        settings.pushRecent(profile.value.name, ch.name)
        recents.value = settings.recentsFor(profile.value.name)
        Glance.writePlaying(this, ch.takeUnless { isAdultGroup(it.group) }, look.value.channelNumbers)
    }

    val sourceChannel = mutableStateOf<Channel?>(null)
    /** Incremented when Back leaves fullscreen playback, telling the guide to restore the playing channel at the current time. */
    val guideRestore = mutableIntStateOf(0)

    fun channelAction(ch: Channel) {
        if (ch.sourceRequest() == null) toggleFavorite(ch) else sourceChannel.value = ch
    }

    val mvPicker = mutableStateOf(false)
    /** Set by the visible tab: handles Back first (e.g. guide grid → group chips); false lets Back go to the tab bar. */
    var tabBack: (() -> Boolean)? = null
    val tabDown = mutableStateOf<FocusRequester?>(null)

    /** Up to 4 channels side by side; each uses one provider stream. */
    fun startMultiview(picks: List<Pair<Channel, String>>) {
        if (picks.size > MultiviewActivity.MAX || picks.distinctBy { it.first.tileKey() }.size != picks.size ||
            picks.any { Repo.channels.getOrNull(it.first.index) != it.first || it.first !in shownChannels.value }) {
            Toast.makeText(this, "Choose different channels from the current lineup", Toast.LENGTH_SHORT).show()
            return
        }
        if (!showAdult && picks.any { isAdultGroup(it.first.group) }) return
        if (picks.size < 2) { Toast.makeText(this, "Pick at least 2 channels", Toast.LENGTH_SHORT).show(); return }
        mvPicker.value = false
        livePlayback.close()
        multiviewResult.launch(
            Intent(this, MultiviewActivity::class.java)
                .putExtra("indices", picks.map { it.first.index }.toIntArray())
                .putExtra("accent", look.value.accent)
                .putExtra("square", look.value.scene?.shape == "tile")
                .putExtra("labels", picks.map { it.second }.toTypedArray())
                .putExtra("profile", profile.value.name)
                .putExtra("kids", profile.value.kids)
                .putExtra("showAdult", showAdult)
        )
    }

    suspend fun liveGameChannels(): List<Pair<Channel, String>> {
        val c = config.value ?: return emptyList()
        val live = games.value.filter { it.state == "in" }.sortedBy { if (isFavGame(it, c.favoriteTeams)) 0 else 1 }
        val pools = live.associateWith(::gamePool)
        return withContext(Dispatchers.Default) {
            live.mapNotNull { g ->
                findChannelForGame(g, pools.getValue(g), epg.value, c.networkAliases)
                    ?.let { it to listOfNotNull("${g.away.abbr} @ ${g.home.abbr}", g.networks.firstOrNull()).joinToString(" · ") }
            }.distinctBy { it.first.index }
        }
    }

    /** Every match for the stream list, including feeds a viewer reported; automatic picks use [confirmedGameOrder]. */
    suspend fun gameStreamCandidates(g: Game, reported: Boolean = false): List<GameStreamCandidate> {
        val pool = if (reported) shownChannels.value else gamePool(g)
        val guide = epg.value
        val aliases = config.value?.networkAliases.orEmpty()
        return withContext(Dispatchers.Default) { findChannelsForGame(g, pool, guide, aliases) }
    }

    /** Guide-confirmed broadcasts in the order they should be tried: the relay says which is readiest. */
    private suspend fun confirmedGameOrder(g: Game): List<GameStreamCandidate> {
        val lineup = shownChannels.value
        val guide = epg.value
        val candidates = gameStreamCandidates(g)
        val now = System.currentTimeMillis()
        val confirmed = candidates.filter { it.confirmedUntil > now }
        val ordered = if (confirmed.size > 1) orderByReadiness(confirmed, gameReadiness(confirmed)) else confirmed
        if (lineup !== shownChannels.value || guide !== epg.value) return emptyList()
        return checkedFeeds(ordered, reportedFeeds(g), System.currentTimeMillis())
    }

    fun playGame(g: Game) {
        checkGame(g) { order ->
            val best = order.firstOrNull()
            if (best != null) play(best.channel, game = g, gameOrder = order) else streamPickerGame.value = g
        }
    }

    fun toggleFavorite(ch: Channel) {
        val set = favorites.value.toMutableSet()
        if (!set.add(ch.name)) set.remove(ch.name)
        favorites.value = set
        settings.setFavorites(profile.value.name, set)
        Toast.makeText(this, if (ch.name in set) "Added ${ch.name} to favorites" else "Removed ${ch.name}", Toast.LENGTH_SHORT).show()
    }
}

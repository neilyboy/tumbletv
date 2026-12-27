@file:OptIn(ExperimentalTvMaterial3Api::class)

package tv.vanilla.live

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn as AndroidXOptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.tv.material3.*
import coil.compose.AsyncImage
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun liveStartupMs(liveWindow: Boolean, rebuffering: Boolean): Int = when {
    rebuffering -> 5_000
    liveWindow -> 3_000
    else -> 10_000
}

@AndroidXOptIn(UnstableApi::class)
private class LiveLoadControl(private val cushion: LiveCushion) : DefaultLoadControl(
    DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE),
    20_000, 50_000, liveStartupMs(true, false), liveStartupMs(true, true), C.LENGTH_UNSET, true, 0, false,
) {
    private val period = Timeline.Period()
    private val window = Timeline.Window()

    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
        val timeline = parameters.timeline
        val liveWindow = !timeline.isEmpty &&
            timeline.getWindow(timeline.getPeriodByUid(parameters.mediaPeriodId.periodUid, period).windowIndex, window).isLive
        val base = liveStartupMs(liveWindow, parameters.rebuffering)
        val extra = if (parameters.rebuffering) cushion.extra(liveWindow, SystemClock.elapsedRealtime()) else 0
        return parameters.bufferedDurationUs >= (base + extra) * 1_000L
    }
}

@AndroidXOptIn(UnstableApi::class)
internal class LivePlayback(private val host: MainActivity) {
    private lateinit var player: ExoPlayer
    private var videoView: PlayerView? = null
    val presentation = LivePresentation()
    var channel by mutableStateOf<Channel?>(null)
        private set
    private val index = mutableIntStateOf(0)
    private var previousUrl: String? = null
    private val overlayTick = mutableIntStateOf(0)
    private val showList = mutableStateOf(false)
    private val look get() = host.look.value
    private val window get() = host.window
    private val lifecycleScope get() = host.lifecycleScope
    private fun allowed(ch: Channel) = host.showAdult || !isAdultGroup(ch.group)
    fun showPrevious() {
        val target = previousUrl ?: host.lastChannelUrl()
        Repo.channels.firstOrNull { it.url == target && allowed(it) }?.let { play(it, preview = false) }
    }
    private val error = mutableStateOf<String?>(null)
    private val typed = mutableStateOf("")
    private val commitTyped = Runnable {
        val i = findByNumber(Repo.channels, typed.value)
        if (i >= 0 && allowed(Repo.channels[i])) tune(i) else error.value = "No channel ${typed.value}"
        typed.value = ""
    }
    private val buffering = mutableStateOf(true)
    private val retries = LiveRetryBudget()
    private var relistJob: Job? = null
    private var relisted = false
    private val audioRecovery = LiveAudioRecovery()
    private val cushion = LiveCushion()
    private var gameBackupJob: Job? = null
    private var gameBackups = ArrayDeque<GameStreamCandidate>()
    /** The matchup this channel was opened for, so a viewer can say it is the wrong game. */
    private val activeGame = mutableStateOf<Game?>(null)
    private val holdOk = HoldOk()
    val game: Game? get() = activeGame.value
    private var audioDecoder: String? = null
    private val playedOnce = mutableStateOf(false)
    private val recovery = Handler(Looper.getMainLooper())
    private var foreground = false
    private var liveUrl: String? = null
    private var qualityRequest: ChannelSourceRequest? = null
    private var qualityJob: Job? = null
    private var quality = ""
    private var previousQuality = ""
    private var tryingAdaptive = false
    private val struggle = LiveStruggle()
    private val stallWatchdog = LiveStallWatchdog()
    private var bufferingSince: Long? = null
    private val tryRaw = Runnable {
        if (foreground && player.isPlaying) {
            quality = ""
            previousQuality = ""
            struggle.clear()
            liveUrl?.let { loadStream(it, 0L) }
        }
    }
    private var stalledAt: ProgressMark? = null
    private var recovering = false
    private var freshDecoderJoin = false
    private fun progress(): ProgressMark {
        val frames = if (videoView?.isAttachedToWindow == true && player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) {
            player.videoDecoderCounters?.let {
                it.ensureUpdated()
                it.renderedOutputBufferCount
            } ?: 0
        } else null
        return ProgressMark(player.currentPosition, frames)
    }
    private val resetRetries = Runnable {
        if (foreground && player.isPlaying && !retries.pending) retries.reset()
    }
    private val reconnect = Runnable {
        val mark = stalledAt
        stalledAt = null
        if (!foreground || !player.playWhenReady ||
            (mark != null && player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE)) {
            retries.withdraw()
            error.value = null
        } else if (mark != null && player.isPlaying && mark.resumed(progress())) {
            retries.withdraw()
            error.value = null
            Log.i("TumbleHealth", "retry_avoided")
            recovery.postDelayed(resetRetries, 30_000L)
            updateStallCheck()
        } else {
            retries.cancelPending()
            struggle.reconnected(SystemClock.elapsedRealtime())
            if ((playedOnce.value && retries.attempt < 2) || !tryGameBackup()) {
                recovering = true
                reconnectStream()
            }
        }
    }
    private val stallCheck = object : Runnable {
        override fun run() {
            if (!canCheckStall()) return
            val ready = player.playbackState == Player.STATE_READY
            val mark = progress()
            val gameStart = !playedOnce.value && gameBackups.any { it.confirmedUntil > System.currentTimeMillis() }
            if (stallWatchdog.sample(SystemClock.elapsedRealtime(), ready, mark.position, mark.frames, gameStart)) {
                scheduleReconnect("This channel isn't responding. Try another.", mark)
            } else {
                recovery.postDelayed(this, 1_000L)
            }
        }
    }

    private fun canCheckStall() = foreground && player.playWhenReady &&
        player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
        (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING)

    private fun updateStallCheck() {
        recovery.removeCallbacks(stallCheck)
        if (canCheckStall()) recovery.post(stallCheck) else stallWatchdog.reset()
    }

    private fun scheduleReconnect(message: String, mark: ProgressMark? = null) {
        if (!foreground) return
        qualityJob?.cancel()
        if (retries.pending) {
            if (mark == null) stalledAt = null
            return
        }
        recovery.removeCallbacks(stallCheck)
        stallWatchdog.reset()
        recovery.removeCallbacks(resetRetries)
        recovery.removeCallbacks(reconnect)
        recovery.removeCallbacks(tryRaw)
        val now = SystemClock.elapsedRealtime()
        bufferingSince?.let { struggle.buffered(now, now - it) }
        bufferingSince = null
        val delayMs = retries.schedule()
        if (delayMs == null) {
            Log.i("TumbleHealth", "retry_limit")
            error.value = message
            return
        }
        stalledAt = mark
        error.value = when {
            !playedOnce.value && gameBackups.isNotEmpty() -> "Checking another broadcast…"
            mark != null -> "Waiting for video…"
            else -> "Reconnecting · attempt ${retries.attempt} of 3"
        }
        recovery.postDelayed(reconnect, delayMs)
    }

    private fun tryGameBackup(): Boolean {
        while (gameBackups.isNotEmpty()) {
            val candidate = gameBackups.removeFirst()
            if (candidate.confirmedUntil <= System.currentTimeMillis()) continue
            val target = Repo.channels.indexOfFirst { it == candidate.channel && allowed(it) }
            if (target < 0 || candidate.channel.url == channel?.url || candidate.channel !in host.shownChannels.value) continue
            Log.i("TumbleHealth", "game_alternate")
            tune(target, gameFailover = true)
            error.value = "Trying ${channel?.name}"
            return true
        }
        return false
    }

    private fun reconnectStream(force: Boolean = true) {
        val url = liveUrl ?: return
        val request = qualityRequest
        val from = quality
        if (request == null || !struggle.needsHelp(SystemClock.elapsedRealtime())) {
            if (force) loadStream(qualityStream(url, request, from), 0L, from.isNotEmpty())
            return
        }
        qualityJob?.cancel()
        qualityJob = lifecycleScope.launch {
            val next = withContext(Dispatchers.IO) {
                runCatching {
                    org.json.JSONObject(httpGet(request.qualityUrl(from), 2_000)).optString("quality")
                        .takeIf { it in listOf("1080p", "720p", "480p") }
                }.getOrNull()
            }
            if (!foreground || liveUrl != url) return@launch
            if (next != null && next != from) {
                previousQuality = from
                quality = next
                struggle.clear()
                tryingAdaptive = true
                loadStream(request.adaptiveUrl(url, next, from), 0L, true)
            } else if (force) {
                loadStream(qualityStream(url, request, from), 0L, from.isNotEmpty())
            }
        }
    }

    private fun qualityStream(url: String, request: ChannelSourceRequest?, profile: String): String =
        if (profile.isEmpty() || request == null) url else request.adaptiveUrl(url, profile, previousQuality)

    private fun createPlayer() {
        player = ExoPlayer.Builder(host)
            .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(slowStartHttp()))
            .setLoadControl(LiveLoadControl(cushion))
            .build()
        player.setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT, true)
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioDecoderInitialized(
                eventTime: AnalyticsListener.EventTime, decoderName: String,
                initializedTimestampMs: Long, initializationDurationMs: Long,
            ) {
                audioDecoder = decoderName
            }

            override fun onAudioSinkError(eventTime: AnalyticsListener.EventTime, audioSinkError: Exception) {
                if (!foreground || !player.playWhenReady || eventTime.mediaPeriodId == null ||
                    eventTime.mediaPeriodId != eventTime.currentMediaPeriodId) return
                val item = player.currentMediaItem ?: return
                val media = item.localConfiguration ?: return
                if (!audioRecovery.shouldReconnect(SystemClock.elapsedRealtime(), audioSinkError)) return
                val decoder = audioDecoder ?: "unknown"
                recovery.post {
                    if (!foreground || !player.playWhenReady || player.currentMediaItem !== item || !retries.take()) return@post
                    qualityJob?.cancel()
                    recovering = true
                    Log.w("LiveTV", "Reconnecting after live audio sink error: ${audioSinkError.javaClass.simpleName} (decoder: $decoder)")
                    error.value = "Reconnecting…"
                    loadStream(media.uri.toString(), 0L, media.mimeType == MimeTypes.APPLICATION_M3U8)
                }
            }
        })
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                buffering.value = state == Player.STATE_BUFFERING
                recovery.removeCallbacks(resetRetries)
                if (!foreground) return
                when (state) {
                    Player.STATE_BUFFERING -> {
                        if (playedOnce.value && bufferingSince == null) cushion.interrupted(SystemClock.elapsedRealtime())
                        recovery.removeCallbacks(tryRaw)
                        bufferingSince = SystemClock.elapsedRealtime()
                    }
                    Player.STATE_READY -> {
                        if (retries.pending) {
                            retries.withdraw()
                            stalledAt = null
                            Log.i("TumbleHealth", "retry_avoided")
                        }
                        if (recovering) {
                            recovering = false
                            Log.i("TumbleHealth", "retry_ready")
                        }
                        tryingAdaptive = false
                        freshDecoderJoin = false
                        val now = SystemClock.elapsedRealtime()
                        bufferingSince?.let { struggle.buffered(now, now - it) }
                        bufferingSince = null
                        if (struggle.needsHelp(now) && qualityRequest != null) {
                            recovery.removeCallbacks(reconnect)
                            reconnectStream(force = false)
                        }
                        recovery.removeCallbacks(reconnect)
                        recovery.postDelayed(resetRetries, 30_000L)
                        error.value = null
                        playedOnce.value = true
                    }
                    Player.STATE_ENDED -> scheduleReconnect("This channel stopped. Try another.")
                }
                updateStallCheck()
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = updateStallCheck()
            override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) = updateStallCheck()
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                recovery.removeCallbacks(tryRaw)
                if (foreground && isPlaying && quality.isNotEmpty()) recovery.postDelayed(tryRaw, 600_000L)
            }
            override fun onPlayerError(e: PlaybackException) {
                if (!foreground || liveUrl == null) return
                if (qualityRequest != null && quality.isEmpty() &&
                    (e.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
                        decoderBoundsFailure(e))) freshDecoderJoin = true
                qualityJob?.cancel()
                recovery.removeCallbacks(reconnect)
                retries.withdraw()
                stalledAt = null
                if (tryingAdaptive) {
                    tryingAdaptive = false
                    quality = ""
                    previousQuality = ""
                    recovery.post { if (foreground) liveUrl?.let { loadStream(it, 0L) } }
                    return
                }
                val message = playbackPolicyMessage(e)
                if ((e.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode == 404 &&
                    !relisted && foreground && channel != null && liveUrl == channel?.url) {
                    relisted = true
                    val current = channel ?: return
                    error.value = "Updating channel list…"
                    relistJob = lifecycleScope.launch {
                        val list = host.refreshLiveLineup().orEmpty()
                        if (!foreground || channel !== current) return@launch
                        val target = list.firstOrNull { it.name == current.name && it.group == current.group && allowed(it) }
                            ?: list.firstOrNull { it.name == current.name && it.number == current.number && allowed(it) }
                        if (target != null && target.url != current.url) {
                            relistJob = null
                            tune(target.index, gameFailover = true)
                            relisted = true
                        } else scheduleReconnect("Stream unavailable (${e.errorCodeName})")
                    }
                } else if (message == null) scheduleReconnect("Stream unavailable (${e.errorCodeName})")
                else {
                    recovery.removeCallbacksAndMessages(null)
                    stalledAt = null
                    retries.withdraw()
                    error.value = message
                }
            }
        })
    }

    fun play(ch: Channel, preview: Boolean, startAt: Long = 0L, sourceUrl: String? = null, game: Game? = null, gameOrder: List<GameStreamCandidate>? = null) {
        if (!allowed(ch)) return
        val target = Repo.channels.indexOfFirst { it.url == ch.url }
        if (target < 0) return
        if (presentation.select(ch.url, sourceUrl ?: ch.url, preview, startAt > 0L)) {
            tune(target, sourceUrl, startAt)
        } else overlayTick.intValue++
        if (game != null) {
            activeGame.value = game
            gameBackupJob?.cancel()
            gameBackups.clear()
            gameBackupJob = lifecycleScope.launch {
                val matches = gameOrder ?: host.gameStreamCandidates(game)
                if (liveUrl == ch.url && game.state == "in")
                    gameBackups = ArrayDeque(gameAlternates(ch, matches, System.currentTimeMillis()))
            }
        }
    }

    private fun tune(i: Int, sourceUrl: String? = null, startAt: Long = 0L, gameFailover: Boolean = false) {
        val list = Repo.channels
        if (list.isEmpty()) return
        fun wrap(x: Int) = ((x % list.size) + list.size) % list.size
        var target = wrap(i)
        if (!host.showAdult) {
            val dir = if (i < index.intValue) -1 else 1
            var n = 0
            while (!allowed(list[target]) && n++ < list.size) target = wrap(target + dir)
            if (!allowed(list[target])) return
        }
        channel?.url?.takeIf { it != list[target].url }?.let { previousUrl = it }
        if (!gameFailover) {
            gameBackupJob?.cancel()
            gameBackups.clear()
            activeGame.value = null
        }
        relistJob?.cancel()
        relistJob = null
        relisted = false
        if (!gameFailover) retries.reset()
        recovering = false
        freshDecoderJoin = false
        audioRecovery.reset()
        cushion.reset()
        playedOnce.value = false
        index.intValue = target
        channel = list[target]
        error.value = null
        host.recordLiveTune(list[target])
        val selectedUrl = sourceUrl ?: list[target].url
        presentation.tuned(list[target].url, selectedUrl)
        qualityJob?.cancel()
        qualityRequest = list[target].sourceRequest()
        quality = ""
        previousQuality = ""
        tryingAdaptive = false
        struggle.clear()
        liveUrl = selectedUrl
        if (!::player.isInitialized) createPlayer()
        if (foreground) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        loadStream(selectedUrl, startAt - System.currentTimeMillis())
        overlayTick.intValue++
    }

    private fun loadStream(url: String, wait: Long, hls: Boolean = false) {
        stalledAt = null
        if (recovering) Log.i("TumbleHealth", "retry_started")
        retries.cancelPending()
        recovery.removeCallbacksAndMessages(null)
        stallWatchdog.reset()
        bufferingSince = null
        audioDecoder = null
        player.stop()
        val selected = if (recovering && freshDecoderJoin && !hls)
            qualityRequest?.decoderRetry(url) ?: url else url
        player.setMediaItem(MediaItem.Builder().setUri(selected).setMimeType(if (hls) MimeTypes.APPLICATION_M3U8 else null)
            .setLiveConfiguration(MediaItem.LiveConfiguration.Builder()
                .setTargetOffsetMs(11_000).setMinPlaybackSpeed(1f).setMaxPlaybackSpeed(1f).build())
            .build())
        player.prepare()
        if (wait in 1..15_000) {
            player.playWhenReady = false
            recovery.postDelayed({ player.playWhenReady = true }, wait)
        } else player.playWhenReady = true
    }

    fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (showList.value || event.action != KeyEvent.ACTION_DOWN) return false
        if (event.keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) {
            typed.value = (typed.value + (event.keyCode - KeyEvent.KEYCODE_0)).takeLast(5)
            window.decorView.removeCallbacks(commitTyped)
            window.decorView.postDelayed(commitTyped, 1_800)
            return true
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> { tune(currentIndex() - 1); return true }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> { tune(currentIndex() + 1); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                val held = holdOk.sample(event.downTime, event.eventTime, event.repeatCount, event.isLongPress)
                val game = activeGame.value
                val ch = channel
                if (held && game != null && ch != null) host.reportWrongGame(game, ch) else overlayTick.intValue++
                return true
            }
            KeyEvent.KEYCODE_INFO -> { overlayTick.intValue++; return true }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_GUIDE, KeyEvent.KEYCODE_MENU -> { showList.value = true; return true }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_LAST_CHANNEL -> {
                Repo.channels.indexOfFirst { it.url == previousUrl && allowed(it) }.takeIf { it >= 0 }?.let { tune(it) }
                return true
            }
        }
        return false
    }

    private fun currentIndex() = Repo.channels.indexOfFirst { it.url == channel?.url }.takeIf { it >= 0 } ?: index.intValue

    fun onStop() {
        foreground = false
        suspendPlayback()
    }

    private fun suspendPlayback() {
        stalledAt = null
        recovering = false
        freshDecoderJoin = false
        retries.withdraw()
        relistJob?.cancel()
        qualityJob?.cancel()
        recovery.removeCallbacksAndMessages(null)
        stallWatchdog.reset()
        window.decorView.removeCallbacks(commitTyped)
        typed.value = ""
        if (::player.isInitialized) player.stop()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Glance.writePlaying(host, null)
    }

    fun onStart() {
        foreground = true
        val url = liveUrl ?: return
        val ch = channel ?: return
        if (!allowed(ch)) { close(); return }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Glance.writePlaying(host, ch.takeUnless { isAdultGroup(it.group) }, look.channelNumbers)
        retries.reset()
        audioRecovery.reset()
        quality = ""
        previousQuality = ""
        tryingAdaptive = false
        struggle.clear()
        loadStream(url, 0L)
    }

    fun close() {
        if (channel == null) return
        presentation.clear()
        liveUrl = null
        channel = null
        showList.value = false
        previousUrl = null
        gameBackupJob?.cancel()
        gameBackups.clear()
        activeGame.value = null
        holdOk.reset()
        suspendPlayback()
    }

    fun release() {
        foreground = false
        qualityJob?.cancel()
        gameBackupJob?.cancel()
        relistJob?.cancel()
        recovery.removeCallbacksAndMessages(null)
        window.decorView.removeCallbacks(commitTyped)
        if (::player.isInitialized) player.release()
    }

    @Composable
    fun Video(modifier: Modifier) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setKeepContentOnPlayerReset(false)
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    player = this@LivePlayback.player
                    isFocusable = false
                    videoView = this
                }
            },
            modifier = modifier.background(Color.Black),
            onReset = null,
            onRelease = {
                if (videoView === it) videoView = null
                it.player = null
            },
        )
    }

    @Composable
    fun Status(modifier: Modifier) {
        if (buffering.value || error.value != null) Text(
            error.value ?: if (playedOnce.value) "Buffering…" else "Tuning…", color = Color.White, fontSize = 20.sp,
            modifier = modifier.clip(RoundedCornerShape(12.dp)).background(Palette.card.copy(alpha = 0.94f)).padding(horizontal = 22.dp, vertical = 12.dp),
        )
    }

    @Composable
    fun FullscreenControls() {
        val ch = channel ?: return
        var overlay by remember { mutableStateOf(true) }
        val tick = overlayTick.intValue
        LaunchedEffect(tick) { overlay = true; delay(5_000); overlay = false }
        BackHandler(enabled = showList.value) { showList.value = false }

        Box(Modifier.fillMaxSize()) {
            Status(Modifier.align(Alignment.Center))

            if (typed.value.isNotEmpty()) {
                Text(
                    typed.value, color = Color.White, fontSize = 44.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.TopEnd).padding(40.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xAA000000)).padding(horizontal = 24.dp, vertical = 10.dp),
                )
            }

            val tickerMode = host.ticker.intValue
            if (tickerMode > 0 && !showList.value) ScoreBar(host.games.value, tickerMode, Modifier.align(Alignment.TopCenter).padding(top = 24.dp))

            AnimatedVisibility(overlay && !showList.value, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
                InfoBar(ch)
            }

            AnimatedVisibility(showList.value, enter = slideInHorizontally { -it } + fadeIn(), exit = slideOutHorizontally { -it } + fadeOut()) {
                ChannelList()
            }
        }
    }

    @Composable
    private fun ScoreBar(all: List<Game>, mode: Int, modifier: Modifier) {
        val favs = Repo.favTeams
        val live = all.filter { it.state == "in" && (mode == 2 || isFavGame(it, favs)) }.sortedByDescending { isFavGame(it, favs) }
        if (live.isEmpty()) return
        val perPage = 4
        val pages = (live.size + perPage - 1) / perPage
        var i by remember { mutableIntStateOf(0) }
        LaunchedEffect(pages) { while (true) { delay(10_000); i++ } }
        val page = i % pages
        Row(
            modifier.clip(RoundedCornerShape(50)).background(Color(0xB3000000)).padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            live.drop(page * perPage).take(perPage).forEachIndexed { n, g ->
                if (n > 0) Box(Modifier.padding(horizontal = 14.dp).size(width = 1.dp, height = 18.dp).background(Color(0x40FFFFFF)))
                listOf(g.away, g.home).forEachIndexed { k, t ->
                    if (k == 1) Spacer(Modifier.width(8.dp))
                    AsyncImage(t.logo, null, Modifier.size(18.dp))
                    val fav = t.abbr.uppercase() in favs
                    Text(" ${t.abbr} ", color = if (fav) Color.White else Color(0xCCFFFFFF), fontSize = 13.sp, fontWeight = if (fav) FontWeight.Bold else FontWeight.Medium)
                    Text(t.score, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
                Text("  ${g.detail}", color = Palette.sub, fontSize = 12.sp, maxLines = 1)
            }
            if (pages > 1) Text("   ${page + 1}/$pages", color = Color(0x66FFFFFF), fontSize = 11.sp)
        }
    }

    @Composable
    private fun InfoBar(ch: Channel) {
        val (now, next) = nowNext(Repo.epg[ch.tvgId])
        val fmt = DateTimeFormatter.ofPattern("h:mm a")
        fun t(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(fmt)
        Column(
            Modifier.fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))))
                .padding(start = 56.dp, end = 56.dp, top = 80.dp, bottom = 40.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (ch.logo.isNotBlank()) {
                    AsyncImage(ch.logo, null, Modifier.size(width = 96.dp, height = 56.dp), contentScale = ContentScale.Fit)
                    Spacer(Modifier.width(18.dp))
                }
                if (look.channelNumbers && ch.number.isNotBlank()) Text(ch.number, color = Palette.sub, fontSize = 28.sp, modifier = Modifier.padding(end = 14.dp))
                Text(ch.name, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
            }
            if (now != null) {
                Spacer(Modifier.height(10.dp))
                Text("${t(now.start)} – ${t(now.stop)}   ${now.title}", color = Color.White, fontSize = 20.sp)
                val frac = ((System.currentTimeMillis() - now.start).toFloat() / (now.stop - now.start).coerceAtLeast(1)).coerceIn(0f, 1f)
                Box(Modifier.padding(vertical = 8.dp).width(520.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x33FFFFFF))) {
                    Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(parseColor(look.accent, Palette.live)))
                }
                if (now.desc.isNotBlank()) Text(now.desc, color = Palette.sub, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 900.dp))
            }
            if (next != null) Text("Next  ${t(next.start)}   ${next.title}", color = Palette.sub, fontSize = 16.sp, modifier = Modifier.padding(top = 6.dp))
            val game = activeGame.value
            if (game != null) Text("Opened for ${game.away.shortName.ifBlank { game.away.abbr }} at ${game.home.shortName.ifBlank { game.home.abbr }}  ·  hold OK if this is the wrong game",
                color = Color.White, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp))
            Text("▲▼ channel   0–9 go to number   ◀ channel list   ▶ last channel   OK info   Back guide", color = Color(0x66FFFFFF), fontSize = 12.sp, modifier = Modifier.padding(top = 12.dp))
        }
    }

    @Composable
    private fun ChannelList() {
        val list = Repo.channels
        val selected = currentIndex()
        val shown = remember(list, host.showAdult) { list.withIndex().filter { allowed(it.value) } }
        val visibleIndex = shown.indexOfFirst { it.index == selected }.coerceAtLeast(0)
        val state = rememberLazyListState(initialFirstVisibleItemIndex = (visibleIndex - 4).coerceAtLeast(0))
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { delay(50); runCatching { focus.requestFocus() } }
        LazyColumn(
            state = state,
            modifier = Modifier.width(460.dp).fillMaxHeight().background(Palette.bg.copy(alpha = 0.96f)),
            contentPadding = PaddingValues(vertical = 32.dp, horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(shown, key = { it.value.index }) { (i, c) ->
                val (now, _) = nowNext(Repo.epg[c.tvgId])
                Surface(
                    onClick = { showList.value = false; tune(i) },
                    modifier = Modifier.fillMaxWidth().then(if (i == selected) Modifier.focusRequester(focus) else Modifier),
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
                    colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = Palette.selected),
                    border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Palette.focus))),
                ) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (look.channelNumbers) Text(c.number.ifBlank { "${i + 1}" }, color = Palette.sub, fontSize = 15.sp, modifier = Modifier.width(52.dp))
                        Column {
                            Text(c.name, color = if (i == selected) Palette.focus else Color.White, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (now != null) Text(now.title, color = Palette.sub, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

internal fun decoderBoundsFailure(error: Throwable): Boolean =
    generateSequence(error) { it.cause }.take(8).any { it is ArrayIndexOutOfBoundsException }

internal class LiveRetryBudget {
    private var used = 0
    val attempt get() = used
    var pending = false
        private set

    fun schedule(): Long? {
        if (!take()) return null
        pending = true
        return 1_000L shl (used - 1)
    }

    fun cancelPending() { pending = false }

    fun withdraw() {
        if (pending) used--
        pending = false
    }

    fun take(): Boolean {
        if (pending || used >= 3) return false
        used++
        return true
    }

    fun reset() { used = 0; pending = false }
}

internal class LiveStallWatchdog {
    private var position: Long? = null
    private var videoFrames: Int? = null
    private var positionProgressAt = 0L
    private var videoProgressAt = 0L
    private var started = false

    fun sample(now: Long, ready: Boolean, currentPosition: Long, renderedFrames: Int?, gameStart: Boolean = false): Boolean {
        val firstReady = ready && !started
        if (ready) started = true
        val previousPosition = position
        if (firstReady || previousPosition == null || currentPosition > previousPosition) positionProgressAt = now
        if (firstReady || renderedFrames != videoFrames) videoProgressAt = now
        position = currentPosition
        videoFrames = renderedFrames
        val timeout = if (started) 10_000L else if (gameStart) 8_000L else 20_000L
        return now - positionProgressAt >= timeout || (renderedFrames != null && now - videoProgressAt >= timeout)
    }

    fun reset() {
        position = null
        videoFrames = null
        started = false
    }
}

internal class LivePresentation {
    enum class Mode { Closed, Preview, Fullscreen }

    var mode by mutableStateOf(Mode.Closed)
        private set
    private var channelUrl: String? = null
    private var streamUrl: String? = null

    fun select(channel: String, stream: String, preview: Boolean, scheduled: Boolean = false): Boolean {
        val sameChannel = channel == channelUrl
        val reuse = sameChannel && (preview || stream == streamUrl) && !scheduled
        mode = if (preview && !reuse) Mode.Preview else Mode.Fullscreen
        return !reuse
    }

    fun tuned(channel: String, stream: String) {
        channelUrl = channel
        streamUrl = stream
    }

    fun showGuide() {
        if (mode == Mode.Fullscreen) mode = Mode.Preview
    }

    fun showFullscreen() {
        if (mode == Mode.Preview) mode = Mode.Fullscreen
    }

    fun clear() {
        mode = Mode.Closed
        channelUrl = null
        streamUrl = null
    }
}

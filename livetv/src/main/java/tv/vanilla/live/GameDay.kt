package tv.vanilla.live

internal fun Channel.tileKey(): String = if (sourceRequest() == null) url else
    url.substringBefore('?').removeSuffix(".ts").removeSuffix(".m3u8")

internal fun tileRetryDelay(status: Int?, used: Int): Long? {
    if (status != null || used !in 0..1) return null
    return if (used == 0) 4_000L else 12_000L
}

internal enum class GameLane(val label: String) {
    All("All games"), Live("Live"), Guide("From Guide"), Teams("My teams"), Close("Close games"),
    Upcoming("Upcoming"), Alerts("Reminders"), Finals("Finals")
}

internal fun closeGame(game: Game): Boolean {
    if (game.state != "in") return false
    val margin = when (game.league) {
        "nfl", "college-football" -> 8
        "nba", "wnba", "mens-college-basketball" -> 5
        "nhl", "mlb", "epl", "mls" -> 1
        else -> return false
    }
    val away = game.away.score.toIntOrNull()?.takeIf { it >= 0 } ?: return false
    val home = game.home.score.toIntOrNull()?.takeIf { it >= 0 } ?: return false
    return kotlin.math.abs(away - home) <= margin
}

internal fun gameBoard(games: List<Game>, order: List<String>, favorites: Set<String>,
                       reminders: Set<String>, lane: GameLane): Map<String, List<Game>> {
    val visible = games.distinctBy(::gameKey).filter {
        when (lane) {
            GameLane.All -> true
            GameLane.Live -> it.state == "in"
            GameLane.Guide -> false
            GameLane.Teams -> isFavGame(it, favorites)
            GameLane.Close -> closeGame(it)
            GameLane.Upcoming -> it.state == "pre"
            GameLane.Alerts -> gameKey(it) in reminders
            GameLane.Finals -> it.state == "post"
        }
    }
    val groups = visible.groupBy { it.league }
    return groups.keys.sortedWith(compareBy<String>(
        { if (groups.getValue(it).any { game -> game.state == "in" }) 0 else 1 },
        { order.indexOf(it).takeIf { index -> index >= 0 } ?: Int.MAX_VALUE }, { it }
    )).associateWith { league ->
        groups.getValue(league).sortedWith(compareBy<Game>(
            { when (it.state) { "in" -> 0; "pre" -> 1; else -> 2 } },
            { !isFavGame(it, favorites) }, { it.start }, { it.id }
        ))
    }
}

internal data class LocalEvent(val channel: Channel, val show: Programme)

private val sportsTitle = Regex("""\b(NFL|NBA|WNBA|NHL|MLB|NCAA|UFC|MLS|PGA|NASCAR|football|basketball|baseball|soccer|tennis|hockey|golf|boxing|wrestling|rugby|cricket|volleyball|motorsport|formula 1|premier league|champions league)\b""", RegexOption.IGNORE_CASE)

internal fun localSports(channels: List<Channel>, guide: Map<String, List<Programme>>,
                         keywords: List<String>, now: Long): List<LocalEvent> {
    val until = now + 6 * 3_600_000L
    val result = mutableListOf<LocalEvent>()
    val words = keywords.filter { it.isNotBlank() }
    for (ch in channels) {
        if (ch.idleEventSlot || isAdultGroup(ch.group) || ch.tvgId.isBlank()) continue
        val schedule = guide[ch.tvgId] ?: continue
        val sport = words.any { ch.group.contains(it, true) }
        for (p in schedule) {
            if (p.stop <= now || p.start >= until || p.stop <= p.start || p.title.isBlank()) continue
            if (sport || sportsTitle.containsMatchIn(p.title)) result += LocalEvent(ch, p)
        }
    }
    return result.distinctBy { Triple(it.channel.index, it.show.start, it.show.title) }
        .sortedWith(compareBy<LocalEvent>({ maxOf(now, it.show.start) }, { it.channel.index }))
}

internal fun guideOffset(now: Long, hour: Int): Long {
    val slot = 1_800_000L
    val base = now - now % slot
    val local = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault())
    val target = local.toLocalDate().atTime(hour, 0).atZone(local.zone).toInstant().toEpochMilli()
    return ((target - base) / slot * slot).coerceIn(-7 * 86_400_000L, 12 * 3_600_000L)
}

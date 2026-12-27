package tv.vanilla.live

/** How long a "wrong game" report keeps one feed away from one matchup. Long enough for the game, short enough to heal itself. */
internal const val WRONG_GAME_HOLD_MS = 5 * 3_600_000L
private const val WRONG_GAME_LIMIT = 60

/** One viewer report: this feed showed something else while [game] was on. Kept on the TV only. */
internal data class WrongFeed(val game: String, val feed: String, val until: Long)

internal fun parseWrongFeeds(raw: String?, now: Long): List<WrongFeed> = raw.orEmpty().lineSequence().mapNotNull { line ->
    val parts = line.split('\t')
    val until = parts.getOrNull(2)?.toLongOrNull() ?: return@mapNotNull null
    if (parts.size != 3 || parts[0].isBlank() || parts[1].isBlank() || until <= now || until > now + WRONG_GAME_HOLD_MS) null
    else WrongFeed(parts[0], parts[1], until)
}.toList()

internal fun encodeWrongFeeds(reports: List<WrongFeed>) = reports.joinToString("\n") { "${it.game}\t${it.feed}\t${it.until}" }

internal fun markWrongFeed(reports: List<WrongFeed>, game: String, feed: String, now: Long): List<WrongFeed> =
    (reports.filter { it.until > now && !(it.game == game && it.feed == feed) } + WrongFeed(game, feed, now + WRONG_GAME_HOLD_MS))
        .takeLast(WRONG_GAME_LIMIT)

internal fun clearWrongFeed(reports: List<WrongFeed>, game: String, feed: String, now: Long) =
    reports.filter { it.until > now && !(it.game == game && it.feed == feed) }

internal fun wrongFeedsFor(reports: List<WrongFeed>, game: String, now: Long): Set<String> =
    reports.asSequence().filter { it.game == game && it.until > now }.map { it.feed }.toSet()

/** Reported feeds stay reachable in the stream list (at the end) but are never picked automatically. */
internal fun splitWrongFeeds(candidates: List<GameStreamCandidate>, wrong: Set<String>): Pair<List<GameStreamCandidate>, List<GameStreamCandidate>> =
    if (wrong.isEmpty()) candidates to emptyList() else candidates.partition { it.channel.tileKey() !in wrong }

/** What a Game Day card may promise: one named feed only when there is exactly one the guide confirms. */
internal fun gameRouteLabel(networks: List<String>, confirmed: List<GameStreamCandidate>): String? {
    val first = confirmed.firstOrNull() ?: return null
    val network = networks.firstOrNull { it.isNotBlank() }
    val feeds = confirmed.distinctBy { it.channel.tileKey() }.size
    val detail = if (feeds == 1) first.channel.name else "$feeds guide-checked feeds"
    return if (network == null || (feeds == 1 && first.channel.name.contains(network, ignoreCase = true))) detail else "$network  ·  $detail"
}

internal fun checkedFeeds(rows: List<GameStreamCandidate>, reported: Set<String>, now: Long) =
    rows.filter { it.confirmedUntil > now && it.channel.tileKey() !in reported }.distinctBy { it.channel.tileKey() }

/** OK held in full screen. Counts only when the press began in the player, once per press. */
internal class HoldOk(private val holdMs: Long = 650L) {
    private var down = -1L
    private var fired = false
    /** @return true exactly once per held press. */
    fun sample(downTime: Long, eventTime: Long, repeat: Int, longPress: Boolean): Boolean {
        if (repeat == 0) { down = downTime; fired = false; return false }
        if (downTime != down || fired || !(longPress || eventTime - downTime >= holdMs)) return false
        fired = true
        return true
    }
    fun reset() { down = -1L; fired = false }
}

package tv.vanilla.live

internal fun guideNotice(loading: Boolean, empty: Boolean): String? = when {
    !empty -> null
    loading -> "Guide loading"
    else -> "Guide unavailable"
}

internal class GameScan(val rows: List<GameStreamCandidate>, val at: Long, val until: Long)

/** Activity-local display results. One immutable lineup/guide generation, never an automatic tune decision. */
internal class GameScans {
    private var lineup: List<Channel>? = null
    private var guide: Map<String, List<Programme>>? = null
    private var networks: Map<String, List<String>>? = null
    private val entries = LinkedHashMap<Game, GameScan>(24, .75f, true)

    // A scoreboard tick is not a change of matchup.
    private fun key(g: Game) = g.copy(detail = "", away = g.away.copy(score = ""), home = g.home.copy(score = ""))

    fun results(g: Game, channels: List<Channel>, epg: Map<String, List<Programme>>,
                aliases: Map<String, List<String>>, now: Long = System.currentTimeMillis()): GameScan {
        val k = key(g)
        synchronized(this) {
            if (lineup !== channels || guide !== epg || networks !== aliases) {
                entries.clear()
                lineup = channels
                guide = epg
                networks = aliases
            }
            entries[k]?.let { if (now >= it.at && now < it.until) return it }
        }
        // Never block other cards on a long scan.
        val scan = scanGame(g, channels, epg, aliases, now)
        synchronized(this) {
            if (lineup === channels && guide === epg && networks === aliases && (entries[k]?.at ?: Long.MIN_VALUE) <= now) {
                entries[k] = scan
                if (entries.size > 24) entries.remove(entries.keys.first())
            }
        }
        return scan
    }
}

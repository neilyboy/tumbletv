package tv.vanilla.live

import android.content.Context
import android.util.Xml
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.InputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.MalformedURLException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.PriorityQueue
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

data class Channel(
    val index: Int,
    val name: String,
    val number: String,
    val tvgId: String,
    val logo: String,
    val group: String,
    val url: String,
    val idleEventSlot: Boolean = false,
    val archiveDays: Int = 0,
    val archiveTemplate: String = "",
)

internal fun guideLineupChanged(previous: List<Channel>, current: List<Channel>): Boolean =
    previous.size != current.size || current.indices.any { i ->
        val before = previous[i]
        val after = current[i]
        before.tvgId != after.tvgId || before.name != after.name || before.idleEventSlot != after.idleEventSlot
    }

data class Programme(val start: Long, val stop: Long, val title: String, val desc: String, val episode: String = "")

data class Team(val abbr: String, val name: String, val shortName: String, val logo: String, val color: String, val score: String)

data class Game(
    val league: String,
    val id: String,
    val name: String,
    val state: String, // pre | in | post
    val detail: String,
    val start: Long,
    val away: Team,
    val home: Team,
    val networks: List<String>,
)

/** Who's watching: preferred groups come first, keywords become "on now" rows from the guide. */
data class Profile(
    val name: String,
    val sports: Boolean,
    val groups: List<String>,
    val keywords: List<String>,
    val color: String = "",
    /** Hides adult channels everywhere, including the guide and channel surfing. */
    val kids: Boolean = false,
    /** Digits required to switch to this profile; blank means no lock. */
    val pin: String = "",
)

val DEFAULT_PROFILES = listOf(
    Profile("Everyone", true, emptyList(), emptyList()),
    Profile("Sports", true, listOf("Sports", "NFL", "College Football", "NBA", "NHL", "MLB", "Soccer", "Fights & PPV"), emptyList()),
    Profile("Movies", false, listOf("Movies", "24/7 Channels"), listOf("Western", "Comedy", "Action", "Thriller")),
    Profile("TV & Game Shows", false, listOf("Entertainment", "Free TV"), listOf("Game Show", "Jeopardy", "Wheel of Fortune", "Family Feud", "Price Is Right")),
    Profile("News", false, listOf("News", "Locals"), emptyList()),
    Profile("Kids", false, listOf("Kids"), emptyList(), kids = true),
)

private val ADULT = Regex("""adult|xxx|18\+|porn""", RegexOption.IGNORE_CASE)
fun isAdultGroup(g: String) = ADULT.containsMatchIn(g)

private fun groupKey(value: String) = value.lowercase().filter { it.isLetterOrDigit() }

private fun sameGroup(configured: String, actual: String): Boolean {
    val a = groupKey(configured)
    val b = groupKey(actual)
    return a.isNotBlank() && b.isNotBlank() && (a == b || a.length >= 3 && b.endsWith(a) || b.length >= 3 && a.endsWith(b))
}

/** Configured profile groups resolved against the source's actual names, without requiring exact punctuation or emoji. */
fun matchingGroups(configured: List<String>, actual: List<String>): List<String> {
    val out = mutableListOf<String>()
    configured.forEach { wanted ->
        val key = groupKey(wanted)
        val match = actual.firstOrNull { it !in out && groupKey(it) == key }
            ?: actual.firstOrNull { it !in out && sameGroup(wanted, it) }
        match?.let { out += it }
    }
    return out
}

/** Channel-group ordering. The source playlist order is the default; sports groups are promoted only by the explicit setting. */
fun orderedChannelGroups(all: List<String>, configuredPreferred: List<String>, sportsKeys: List<String>, sportsOrder: Int, liveGames: Boolean): List<String> {
    val preferred = matchingGroups(configuredPreferred, all)
    val rest = all.filter { it !in preferred }
    if (sportsOrder <= 0) return preferred + rest
    val sports = rest.filter { g -> sportsKeys.any { g.contains(it, true) } }
    val general = rest - sports.toSet()
    val promote = sportsOrder == 2 || liveGames
    return preferred + if (promote) sports + general else rest
}

// Event slots with nothing on right now ("NBA 12: NO EVENT", "NCAAF 82:"); providers rename them when a game starts.
private val EMPTY_SLOT = Regex("""no events?\b|no games?\b|off ?air|^[^:]*:\s*$|\(209\d""", RegexOption.IGNORE_CASE)
fun isEmptySlot(name: String) = EMPTY_SLOT.containsMatchIn(name)

/** Channels whose programme airing now mentions [keyword], one per guide id. */
fun onNowMatching(chans: List<Channel>, epg: Map<String, List<Programme>>, keyword: String, limit: Int = 40): List<Channel> {
    val now = System.currentTimeMillis()
    val seen = HashSet<String>()
    val out = ArrayList<Channel>()
    for (ch in chans) {
        if (ch.tvgId.isBlank() || isAdultGroup(ch.group) || ch.tvgId in seen) continue
        val p = epg[ch.tvgId]?.firstOrNull { it.start <= now && it.stop > now } ?: continue
        if (!containsToken(p.title + " " + p.desc, keyword)) continue
        seen += ch.tvgId
        out += ch
        if (out.size >= limit) break
    }
    return out
}

data class LiveConfig(
    val m3uUrl: String,
    val epgUrl: String,
    val leagues: List<String>,
    val favoriteTeams: Set<String>,
    val sportsGroupKeywords: List<String>,
    val networkAliases: Map<String, List<String>>,
    val accent: String,
    val profiles: List<Profile> = DEFAULT_PROFILES,
    val askProfile: Boolean = false,
    val xc: Xc? = null,
    val dvr: Dvr? = null,
    /** Extra IPTV sources: added on the TV or sent by the setup app. */
    val sources: List<Source> = emptyList(),
) {
    /** If live feeds are already configured, a separate Xtream login is for VOD only. */
    fun feeds(): List<Feed> {
        val configured = listOfNotNull(
            m3uUrl.takeIf { it.isNotBlank() }?.let { Feed("M3U playlist", it, epgUrl.ifBlank { it.replace("/output/m3u", "/output/epg").takeIf { guide -> guide != it }.orEmpty() }, null) }
        ) + sources.map { Feed(it.name, it.m3u(), it.epgUrl(), it.name) }
        if (configured.isNotEmpty()) return configured
        return xc?.let {
            val source = Source("Xtream", "xtream", it.base, it.user, it.pass, epgUrl)
            listOf(Feed(source.name, source.m3u(), source.epgUrl(), null))
        }.orEmpty()
    }

    val vodSources: List<Pair<String, Xc>> get() =
        (listOfNotNull(xc?.let { "Xtream" to it }) + sources.mapNotNull { s -> s.xc()?.let { s.name to it } }).distinctBy { it.second }
}

/** One playlist + guide. [prefix] labels its groups when channels from several sources are mixed. */
data class Feed(val name: String, val m3u: String, val epg: String, val prefix: String?)

data class Source(val name: String, val kind: String, val url: String, val user: String = "", val pass: String = "", val epg: String = "", val fromSetup: Boolean = false) {
    private fun enc(v: String) = java.net.URLEncoder.encode(v, "UTF-8")
    private val base get() = url.trim().trimEnd('/')
    fun xc(): Xc? = if (kind == "xtream") Xc(base, user, pass) else null
    fun m3u() = if (kind == "xtream") "$base/get.php?username=${enc(user)}&password=${enc(pass)}&type=m3u_plus&output=ts" else url.trim()
    fun epgUrl() = epg.trim().ifBlank { if (kind == "xtream") "$base/xmltv.php?username=${enc(user)}&password=${enc(pass)}" else "" }
    fun toJson(): JSONObject = JSONObject().put("name", name).put("type", kind).put("url", url).put("username", user).put("password", pass).put("epg", epg)

    companion object {
        fun fromJson(o: JSONObject, fromSetup: Boolean = false): Source? {
            val kind = if (o.optString("type").equals("m3u", true)) "m3u" else "xtream"
            val url = o.optString("url").trim()
            if (url.isBlank() || (kind == "xtream" && (o.optString("username").isBlank() || o.optString("password").isBlank()))) return null
            val name = o.optString("name").trim().ifBlank { Regex("^https?://([^/:]+)").find(url)?.groupValues?.get(1) ?: "IPTV" }
            return Source(name, kind, url, o.optString("username").trim(), o.optString("password").trim(), o.optString("epg").trim(), fromSetup)
        }
        fun list(a: org.json.JSONArray?, fromSetup: Boolean = false) =
            a?.let { (0 until it.length()).mapNotNull { i -> it.optJSONObject(i)?.let { o -> fromJson(o, fromSetup) } } } ?: emptyList()
    }
}

val LEAGUE_PATHS = mapOf(
    "nfl" to "football/nfl",
    "college-football" to "football/college-football",
    "nba" to "basketball/nba",
    "mens-college-basketball" to "basketball/mens-college-basketball",
    "wnba" to "basketball/wnba",
    "nhl" to "hockey/nhl",
    "mlb" to "baseball/mlb",
    "mls" to "soccer/usa.1",
    "epl" to "soccer/eng.1",
)

val LEAGUE_LABELS = mapOf(
    "nfl" to "NFL", "college-football" to "NCAAF", "nba" to "NBA", "mens-college-basketball" to "NCAAM",
    "wnba" to "WNBA", "nhl" to "NHL", "mlb" to "MLB", "mls" to "MLS", "epl" to "EPL",
)

fun httpOpen(url: String, timeoutMs: Int = 15000): Pair<HttpURLConnection, InputStream> {
    val endpoint = URL(url.trim().removeSurrounding("<", ">").trim())
    if ((endpoint.protocol != "http" && endpoint.protocol != "https") || endpoint.host.isBlank()) throw MalformedURLException()
    val conn = endpoint.openConnection() as HttpURLConnection
    conn.connectTimeout = timeoutMs
    conn.readTimeout = timeoutMs * 4
    conn.setRequestProperty("User-Agent", "VanillaLiveTV/1.0")
    conn.setRequestProperty("Accept-Encoding", "gzip")
    try {
        val code = conn.responseCode
        if (code !in 200..299) throw HttpStatusException(code)
        val raw = conn.inputStream.buffered()
        raw.mark(2)
        val gzip = raw.read() == 0x1f && raw.read() == 0x8b
        raw.reset()
        return conn to if (gzip) GZIPInputStream(raw).buffered() else raw
    } catch (e: Exception) {
        conn.disconnect()
        throw e
    }
}

private class HttpStatusException(val code: Int) : java.io.IOException("HTTP $code")

fun sourceError(error: Throwable?): String = when (error) {
    is HttpStatusException -> when (error.code) {
        401, 403 -> "HTTP ${error.code} — check the device credentials and the full URL"
        else -> "HTTP ${error.code}"
    }
    is MalformedURLException -> "Enter a complete HTTP or HTTPS URL"
    is UnknownHostException -> "Server name could not be resolved"
    is SocketTimeoutException -> "Connection timed out"
    is ConnectException -> "Could not connect to the server"
    else -> "Check that the TV can reach the server"
}

internal fun readPlaylist(url: String): List<Channel> {
    val (conn, stream) = httpOpen(url, 20000)
    return try { stream.bufferedReader().useLines { parseM3u(it) } } finally { conn.disconnect() }
}

fun httpGet(url: String, timeoutMs: Int = 10000): String {
    val (conn, s) = httpOpen(url, timeoutMs)
    try { return s.bufferedReader().use { it.readText() } } finally { conn.disconnect() }
}


fun parseM3u(text: String): List<Channel> = parseM3u(text.lineSequence())

fun parseM3u(lines: Sequence<String>): List<Channel> {
    val out = ArrayList<Channel>()
    var pending: String? = null
    for (raw in lines) {
        val line = raw.trim()
        when {
            line.startsWith("#EXTINF") -> pending = line
            line.isEmpty() || line.startsWith("#") -> Unit
            pending != null -> {
                val info = pending
                val header = if (info.contains("\",")) info.substringBeforeLast("\",") + "\"" else info.substringBefore(",")
                fun attr(k: String): String? {
                    val i = header.indexOf(" $k=\"").takeIf { it >= 0 } ?: return null
                    val from = i + k.length + 3
                    val end = header.indexOf('"', from)
                    return if (end < 0) null else header.substring(from, end)
                }
                val title = info.substringAfterLast("\",", info.substringAfter(",")).trim()
                out += Channel(
                    index = out.size,
                    name = attr("tvg-name")?.takeIf { it.isNotBlank() && title.isBlank() } ?: title,
                    number = attr("tvg-chno") ?: attr("channel-number") ?: "",
                    tvgId = attr("tvg-id") ?: "",
                    logo = attr("tvg-logo") ?: "",
                    group = attr("group-title") ?: "Channels",
                    url = line,
                    idleEventSlot = attr("chanmesh-idle") == "1",
                    archiveDays = attr("catchup-days")?.toIntOrNull()?.coerceIn(0, 366) ?: 0,
                    archiveTemplate = attr("catchup-source").orEmpty(),
                )
                pending = null
            }
        }
    }
    return out
}

private val xmltvFmt = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z")

private fun parseXmltvTime(s: String): Long = runCatching {
    val t = s.trim()
    val norm = if (t.length > 14 && t[14] != ' ') t.substring(0, 14) + " " + t.substring(14) else if (t.length == 14) "$t +0000" else t
    ZonedDateTime.parse(norm, xmltvFmt).toInstant().toEpochMilli()
}.getOrDefault(0L)

// Covers the end of tomorrow even with a two-hour-old cache and a fall-back clock change.
internal const val GUIDE_AHEAD_HOURS = 54

/** Stream the existing XMLTV response once. Moving the guide never requests another feed. */
fun parseEpg(input: InputStream, wanted: Set<String>, windowHours: Int = GUIDE_AHEAD_HOURS, historyHours: Int = 1): Map<String, List<Programme>> =
    parseEpg(Xml.newPullParser(), input, wanted, System.currentTimeMillis(), windowHours, historyHours)

internal fun parseEpg(p: XmlPullParser, input: InputStream, wanted: Set<String>, now: Long, windowHours: Int, historyHours: Int = 1): Map<String, List<Programme>> {
    val from = now - historyHours * 3_600_000L
    val to = now + windowHours * 3_600_000L
    val result = HashMap<String, MutableList<Programme>>()
    val times = object : LinkedHashMap<String, Long>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > 4096
    }
    fun time(value: String?): Long = if (value == null) 0 else times.getOrPut(value) { parseXmltvTime(value) }
    p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    p.setInput(input, null)
    var ev = p.eventType
    var chan: String? = null
    var start = 0L
    var stop = 0L
    var title = ""
    var desc = ""
    var episode = ""
    var keep = false
    while (ev != XmlPullParser.END_DOCUMENT) {
        if (ev == XmlPullParser.START_TAG) {
            when (p.name) {
                "programme" -> {
                    chan = p.getAttributeValue(null, "channel")
                    keep = chan != null && (wanted.isEmpty() || chan in wanted)
                    if (keep) {
                        start = time(p.getAttributeValue(null, "start"))
                        stop = time(p.getAttributeValue(null, "stop"))
                        keep = start > 0 && stop > start && stop > from && start < to
                    }
                    title = ""; desc = ""; episode = ""
                }
                "title" -> if (keep && title.isEmpty()) title = p.nextText()
                "sub-title" -> if (keep && episode.isEmpty()) episode = p.nextText().trim()
                "desc" -> if (keep && desc.isEmpty()) desc = p.nextText()
            }
        } else if (ev == XmlPullParser.END_TAG && p.name == "programme") {
            if (keep) result.getOrPut(chan!!) { mutableListOf() }.add(Programme(start, stop, title, desc, episode))
            keep = false
        }
        ev = p.next()
    }
    result.values.forEach { it.sortBy { pr -> pr.start } }
    return result
}

fun fetchGames(leagues: List<String>): List<Game> = leagues.flatMap { league ->
    val path = LEAGUE_PATHS[league] ?: return@flatMap emptyList()
    runCatching {
        val root = JSONObject(httpGet("https://site.api.espn.com/apis/site/v2/sports/$path/scoreboard"))
        val events = root.optJSONArray("events") ?: return@runCatching emptyList()
        (0 until events.length()).mapNotNull { i ->
            val e = events.getJSONObject(i)
            val comp = e.getJSONArray("competitions").getJSONObject(0)
            val competitors = comp.getJSONArray("competitors")
            var home: Team? = null
            var away: Team? = null
            for (j in 0 until competitors.length()) {
                val c = competitors.getJSONObject(j)
                val t = c.getJSONObject("team")
                val team = Team(
                    abbr = t.optString("abbreviation"),
                    name = t.optString("displayName"),
                    shortName = t.optString("shortDisplayName", t.optString("name")),
                    logo = t.optString("logo"),
                    color = t.optString("color"),
                    score = c.optString("score"),
                )
                if (c.optString("homeAway") == "home") home = team else away = team
            }
            val nets = buildList {
                comp.optJSONArray("broadcasts")?.let { b ->
                    for (k in 0 until b.length()) b.getJSONObject(k).optJSONArray("names")?.let { n ->
                        for (m in 0 until n.length()) add(n.getString(m))
                    }
                }
            }.distinct()
            val status = e.getJSONObject("status").getJSONObject("type")
            Game(
                league = league,
                id = e.optString("id"),
                name = e.optString("shortName", e.optString("name")),
                state = status.optString("state"),
                detail = status.optString("shortDetail"),
                start = runCatching { Instant.parse(e.optString("date").let { if (it.length == 17) it.dropLast(1) + ":00Z" else it }).toEpochMilli() }.getOrDefault(0L),
                away = away ?: return@mapNotNull null,
                home = home ?: return@mapNotNull null,
                networks = nets,
            )
        }
    }.getOrDefault(emptyList())
}

/**
 * Last 3 results and next 3 games for each favorite team, in every followed league that has that team.
 * Teams with nothing in the last 3 weeks or next 2 weeks (off season) are left out.
 */
fun fetchTeamSchedules(leagues: List<String>, teams: Set<String>): org.json.JSONArray {
    val out = ArrayList<JSONObject>()
    val now = System.currentTimeMillis(); val day = 86_400_000L
    // Abbreviations repeat across levels (CHI is the Bears and Chicago State), so a pro match wins over college.
    val pro = HashSet<String>()
    for (league in leagues.sortedBy { "college" in it }) for (abbr in teams) {
        val path = LEAGUE_PATHS[league] ?: continue
        if ("college" in league && abbr in pro) continue
        runCatching {
            val root = JSONObject(httpGet("https://site.api.espn.com/apis/site/v2/sports/$path/teams/${abbr.lowercase()}/schedule"))
            val team = root.optJSONObject("team") ?: return@runCatching
            if (!team.optString("abbreviation").equals(abbr, true)) return@runCatching
            val events = root.optJSONArray("events") ?: return@runCatching
            val recent = ArrayList<JSONObject>(); val next = ArrayList<JSONObject>()
            for (i in 0 until events.length()) {
                val e = events.getJSONObject(i)
                val comp = e.optJSONArray("competitions")?.optJSONObject(0) ?: continue
                val start = runCatching { Instant.parse(e.optString("date").let { if (it.length == 17) it.dropLast(1) + ":00Z" else it }).toEpochMilli() }.getOrDefault(0L)
                val cs = comp.optJSONArray("competitors") ?: continue
                val list = (0 until cs.length()).map { cs.getJSONObject(it) }
                val us = list.firstOrNull { it.optJSONObject("team")?.optString("abbreviation").equals(abbr, true) } ?: continue
                val them = list.firstOrNull { it !== us } ?: continue
                val ot = them.optJSONObject("team") ?: continue
                val logo = ot.optJSONArray("logos")?.optJSONObject(0)?.optString("href") ?: ot.optString("logo")
                val score = { c: JSONObject -> c.optJSONObject("score")?.optString("displayValue") ?: c.optString("score") }
                val state = comp.optJSONObject("status")?.optJSONObject("type")?.optString("state") ?: e.optJSONObject("status")?.optJSONObject("type")?.optString("state") ?: ""
                val g = JSONObject().put("opp", ot.optString("abbreviation")).put("oppLogo", logo).put("home", us.optString("homeAway") == "home").put("start", start)
                if (state == "post") {
                    val a = score(us); val b = score(them)
                    val res = when { us.optBoolean("winner") -> "W"; them.optBoolean("winner") -> "L"; else -> "T" }
                    recent += g.put("us", a).put("them", b).put("result", res)
                } else if (start > now - 4 * 3600_000L) {
                    val net = comp.optJSONArray("broadcasts")?.optJSONObject(0)?.let { it.optJSONObject("media")?.optString("shortName") ?: it.optJSONArray("names")?.optString(0) } ?: ""
                    next += g.put("network", net).put("live", state == "in")
                }
            }
            val last = recent.sortedBy { it.optLong("start") }.takeLast(3).reversed()
            val upcoming = next.sortedBy { it.optLong("start") }.take(3)
            val active = last.any { it.optLong("start") > now - 21 * day } || upcoming.any { it.optLong("start") < now + 14 * day }
            if (!active) return@runCatching
            if ("college" !in league) pro += abbr
            out.add(JSONObject().put("league", league).put("abbr", team.optString("abbreviation")).put("name", team.optString("displayName"))
                .put("logo", team.optString("logo").ifBlank { team.optJSONArray("logos")?.optJSONObject(0)?.optString("href") ?: "" })
                .put("color", team.optString("color")).put("recent", org.json.JSONArray(last)).put("next", org.json.JSONArray(upcoming)))
        }
    }
    return org.json.JSONArray(out.sortedBy { it.optJSONArray("next")?.optJSONObject(0)?.optLong("start") ?: Long.MAX_VALUE })
}

private val nonWord = Regex("[^a-z0-9]+")
private fun norm(s: String) = s.lowercase().replace("+", " plus ").replace(nonWord, " ").trim()

private fun containsToken(haystack: String, needle: String): Boolean {
    val h = " ${norm(haystack)} "
    val n = norm(needle)
    if (n.isEmpty()) return false
    return h.contains(" $n ")
}

/**
 * Match current listings before broadcaster hints. Retain playlist order within an evidence tier.
 */
@Volatile private var normNames: Pair<List<Channel>, Array<String>>? = null

private fun normalizedNames(channels: List<Channel>): Array<String> {
    normNames?.let { (list, names) -> if (list === channels) return names }
    return Array(channels.size) { norm(channels[it].name) }.also { normNames = channels to it }
}

// Team names that aren't their TV market's city.
private val MARKETS = mapOf("new england" to "boston", "carolina" to "charlotte", "arizona" to "phoenix", "tampa bay" to "tampa",
    "minnesota" to "minneapolis", "tennessee" to "nashville", "golden state" to "san francisco", "utah" to "salt lake",
    "colorado" to "denver", "florida" to "miami", "indiana" to "indianapolis", "texas" to "dallas", "la" to "los angeles")

private fun market(t: Team) = norm(t.name).removeSuffix(norm(t.shortName)).trim().let { MARKETS[it] ?: it }

data class GameStreamCandidate(val channel: Channel, val score: Int, val reason: String,
                               val confirmedUntil: Long = 0L)

internal fun gameAlternates(chosen: Channel, candidates: List<GameStreamCandidate>, now: Long) =
    candidates.asSequence().filter { it.confirmedUntil > now && it.channel.tileKey() != chosen.tileKey() }
        .distinctBy { it.channel.tileKey() }.take(2).toList()

private val nonLiveGame = Regex("""\b(replay|encore|highlights?|recap|preview|pre[- ]?game|post[- ]?game|condensed|classic|re-air|black[- ]?out|in[- ]game game ?day|studio show|documentary)\b""", RegexOption.IGNORE_CASE)
private val matchSeparator = Regex("""\s(?:at|vs\.?|versus|@|v\.?)\s""", RegexOption.IGNORE_CASE)

private val languagePrefix = Regex("""(?:^|[\s\[(|/-])(?:FRCAN|FR|ES|ESP|MX|LATAM|LAT|DE|IT|PT|BR|AR|NL|PL|TR|RU|GR|RO)\s*[:|\]]""")
private val languageWord = Regex("""\b(?:espa[nñ]ol|spanish|french|fran[cç]ais|deportes|latino|latam|tudn|univision|telemundo|rds|tva sports)\b|\((?:ESP|SPA|ES|FR|FRE)\)""", RegexOption.IGNORE_CASE)

/** Feeds labelled by the provider as another language. A naming hint only, so it reorders and never hides. */
internal fun otherLanguageFeed(ch: Channel): Boolean =
    languagePrefix.containsMatchIn(ch.name) || languagePrefix.containsMatchIn(ch.group) ||
        languageWord.containsMatchIn(ch.name) || languageWord.containsMatchIn(ch.group)

/** Heavy on big lineups (tens of thousands of channels): call off the main thread. */
fun findChannelsForGame(game: Game, channels: List<Channel>, epg: Map<String, List<Programme>>, aliases: Map<String, List<String>>) =
    scanGame(game, channels, epg, aliases, System.currentTimeMillis()).rows

internal fun scanGame(game: Game, channels: List<Channel>, epg: Map<String, List<Programme>>, aliases: Map<String, List<String>>, now: Long): GameScan {
    var until = now + 60_000L
    val names = normalizedNames(channels)
    val teamsA = listOf(game.away.shortName, game.away.name).map(::norm).filter { it.isNotBlank() }
    val teamsH = listOf(game.home.shortName, game.home.name).map(::norm).filter { it.isNotBlank() }
    val abbrA = norm(game.away.abbr)
    val abbrH = norm(game.home.abbr)
    val cuesA = (teamsA.map { it.substringAfterLast(' ') } + abbrA).filter { it.length >= 2 }
    val cuesH = (teamsH.map { it.substringAfterLast(' ') } + abbrH).filter { it.length >= 2 }
    fun matchup(raw: String): Boolean {
        val lower = raw.lowercase()
        if (cuesA.none { it in lower } || cuesH.none { it in lower }) return false
        val h = " ${norm(lower)} "
        if (teamsA.any { " $it " in h } && teamsH.any { " $it " in h }) return true
        return abbrA.length >= 2 && abbrH.length >= 2 && abbrA != abbrH &&
            (" $abbrA at $abbrH " in h || " $abbrA vs $abbrH " in h ||
                " $abbrH vs $abbrA " in h || " $abbrH at $abbrA " in h ||
                (raw.contains('@') && " $abbrA $abbrH " in h))
    }
    val current = LongArray(channels.size)
    val upcoming = BooleanArray(channels.size)
    val named = BooleanArray(channels.size)
    val replay = BooleanArray(channels.size)
    for ((i, ch) in channels.withIndex()) {
        if (ch.idleEventSlot) continue
        if (game.state == "in" && nonLiveGame.containsMatchIn(ch.name)) {
            replay[i] = true
            continue
        }
        var activeRows = 0
        named[i] = matchup(ch.name) && !nonLiveGame.containsMatchIn(ch.name)
        for (pr in epg[ch.tvgId].orEmpty()) {
            // Even an unrelated listing can introduce a conflicting overlap or enter the upcoming window.
            if (pr.start > now) until = minOf(until, pr.start)
            if (pr.start > now + 1_800_000L) until = minOf(until, pr.start - 1_800_000L)
            if (pr.stop > now) until = minOf(until, pr.stop)
            if (pr.stop <= now || pr.start > now + 30 * 60_000 || pr.stop <= pr.start) continue
            if (pr.start <= now) activeRows++
            if (game.state == "in" && nonLiveGame.containsMatchIn(pr.title)) {
                if (pr.start <= now) replay[i] = true
                continue
            }
            if (!matchup(pr.title) && (game.state == "in" || matchSeparator.containsMatchIn(pr.title) || !matchup(pr.desc))) continue
            if (pr.start <= now) current[i] = pr.stop else upcoming[i] = true
        }
        if (activeRows > 1 && game.state == "in") current[i] = 0L
    }
    fun tok(i: Int, n: String) = n.isNotEmpty() && " ${names[i]} ".contains(" $n ")
    val versus = Regex("""\b(vs\.?|versus)\b""", RegexOption.IGNORE_CASE)
    val atMatch = Regex("""\bat\s+(?!(?:\d{1,2}:\d{2}|\d{1,2}\s*[ap]\.?m\.?|\d{1,2}\.(?=\s*$)|\d{1,2}(?=\s|$)|noon\b|midnight\b))[A-Z0-9][A-Za-z0-9.&'-]*""", RegexOption.IGNORE_CASE)
    fun guideConflict(ch: Channel): Boolean {
        val p = epg[ch.tvgId]?.firstOrNull { it.start <= now && it.stop > now } ?: return false
        val text = p.title + " " + p.desc
        val h = " ${norm(text)} "
        val awayHit = teamsA.any { h.contains(" $it ") }
        val homeHit = teamsH.any { h.contains(" $it ") }
        if (awayHit && homeHit) return false
        return versus.containsMatchIn(p.title) || atMatch.containsMatchIn(p.title) || " @ " in p.title
    }
    // Only fallback candidates need a conflict check. Avoid normalizing every unrelated
    // programme description, and share each verdict across network aliases.
    val verdict = ByteArray(channels.size)
    fun eligible(i: Int): Boolean {
        if (verdict[i].toInt() == 0) {
            verdict[i] = if (!channels[i].idleEventSlot && !replay[i] && !guideConflict(channels[i])) 1 else -1
        }
        return verdict[i].toInt() == 1
    }
    // Streaming-only networks ("ESPN+", "Peacock") would otherwise match the linear channel of a similar name.
    val linear = game.networks.filter { !it.trim().endsWith("+") }.flatMap { listOf(it) + (aliases[it] ?: emptyList()) }.map(::norm).toSet()
    val out = LinkedHashMap<Int, GameStreamCandidate>()
    fun add(i: Int, base: Int, why: String) {
        val ch = channels[i]
        // A broadcast in another language is still the right game, but it should not be the first one opened.
        val other = base < 140 && otherLanguageFeed(ch)
        val score = if (other) base - 12 else base
        val prev = out[ch.index]
        if (prev == null || score > prev.score)
            out[ch.index] = GameStreamCandidate(ch, score, if (other) "$why · other language" else why, current[i])
    }
    channels.indices.forEach { if (current[it] > now && names[it] in linear) add(it, 140, "network + guide") }
    channels.indices.forEach { if (current[it] > now) add(it, 130, "guide matchup") }
    if (game.state != "post") {
        channels.indices.forEach {
            if (named[it] && eligible(it)) add(it, 110, "event name")
            if (upcoming[it]) add(it, 105, "starts soon")
            if (names[it] in linear && eligible(it)) add(it, 100, "network")
        }
        val junk = Regex("""\b(4k|uhd|backup)\b""", RegexOption.IGNORE_CASE)
        for (net in game.networks) {
            for (n in (listOf(net) + (aliases[net] ?: emptyList())).map(::norm)) {
                channels.indices.forEach { if (names[it] == n && eligible(it)) add(it, 80, "network alias") }
                channels.indices.forEach { if (tok(it, n) && eligible(it) && !junk.containsMatchIn(channels[it].name)) add(it, 70, "network match") }
                channels.indices.forEach { if (tok(it, n) && eligible(it)) add(it, 50, "backup network") }
            }
        }
    }
    return GameScan(out.values.sortedByDescending { it.score }, now, until)
}

fun findChannelForGame(game: Game, channels: List<Channel>, epg: Map<String, List<Programme>>, aliases: Map<String, List<String>>): Channel? =
    findChannelsForGame(game, channels, epg, aliases).firstOrNull { candidate ->
        val now = System.currentTimeMillis()
        candidate.confirmedUntil > now
    }?.channel

fun nowNext(list: List<Programme>?): Pair<Programme?, Programme?> {
    if (list.isNullOrEmpty()) return null to null
    val now = System.currentTimeMillis()
    val i = list.indexOfFirst { it.start <= now && it.stop > now }
    if (i < 0) return null to list.firstOrNull { it.start > now }
    return list[i] to list.getOrNull(i + 1)
}

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("live", Context.MODE_PRIVATE)
    var adultPin: String
        get() = prefs.getString("adult_pin", "").orEmpty()
        set(v) = prefs.edit().putString("adult_pin", v).apply()
    var configUrl: String
        get() = prefs.getString("config_url", "") ?: ""
        set(v) = prefs.edit().putString("config_url", v.trim()).apply()
    var m3uOverride: String
        get() = prefs.getString("m3u_url", "") ?: ""
        set(v) = prefs.edit().putString("m3u_url", v.trim()).apply()
    var epgOverride: String
        get() = prefs.getString("epg_url", "") ?: ""
        set(v) = prefs.edit().putString("epg_url", v.trim()).apply()
    var xcOverride: Xc?
        get() = xtreamOverride(prefs.getString("xc_url", null), prefs.getString("xc_user", null), prefs.getString("xc_pass", null))
        set(v) = prefs.edit().putString("xc_url", v?.base).putString("xc_user", v?.user).putString("xc_pass", v?.pass).apply()
    var lastChannel: String
        get() = prefs.getString("last_channel", "") ?: ""
        set(v) = prefs.edit().putString("last_channel", v).apply()
    var profile: String
        get() = prefs.getString("profile", "") ?: ""
        set(v) = prefs.edit().putString("profile", v).apply()
    var favorites: Set<String>
        get() = prefs.getStringSet("fav_channels", emptySet()) ?: emptySet()
        set(v) = prefs.edit().putStringSet("fav_channels", v).apply()

    /** Per-profile favorites; profiles that never saved any start from the shared pre-profile list. */
    fun favoritesFor(p: String): Set<String> =
        if (prefs.contains("fav:$p")) prefs.getStringSet("fav:$p", emptySet()) ?: emptySet() else favorites
    fun setFavorites(p: String, v: Set<String>) = prefs.edit().putStringSet("fav:$p", v).apply()

    /** Score bar while watching: 0 off, 1 favorite teams, 2 all live games. */
    var ticker: Int
        get() = prefs.getInt("ticker", 1)
        set(v) = prefs.edit().putInt("ticker", v).apply()

    /** Channel groups: 0 source playlist order, 1 promote sports while games are live, 2 always put sports first. */
    var sportsOrder: Int
        get() = prefs.getInt("sports_order", 0)
        set(v) = prefs.edit().putInt("sports_order", v).apply()

    /** Show reminders as "start\turl\ttitle". */
    var showReminders: Set<String>
        get() = prefs.getStringSet("show_reminders", emptySet()) ?: emptySet()
        set(v) = prefs.edit().putStringSet("show_reminders", v).apply()

    /** Folder of the drive recordings on this TV go to; blank picks the one with the most space. */
    var recordDrive: String
        get() = prefs.getString("record_drive", "") ?: ""
        set(v) = prefs.edit().putString("record_drive", v).apply()

    /** Where new recordings go: "box" or "server". The legacy value is migrated in place. */
    var recordTo: String
        get() = when (val value = prefs.getString("record_to", "box") ?: "box") {
            "dispatcharr" -> "server"
            else -> value
        }
        set(v) = prefs.edit().putString("record_to", v).apply()

    /** Recordings scheduled on this TV, see [Recorder.Rec]. */
    var recordings: Set<String>
        get() = prefs.getStringSet("box_recordings", emptySet()) ?: emptySet()
        set(v) = prefs.edit().putStringSet("box_recordings", v).commit().let { }

    var reminders: Set<String>
        get() = prefs.getStringSet("reminders", emptySet()) ?: emptySet()
        set(v) = prefs.edit().putStringSet("reminders", v).apply()
    /** "Wrong game" reports, kept on this TV only: game, feed and expiry per line. */
    var wrongFeeds: String
        get() = prefs.getString("wrong_game_feeds", "").orEmpty()
        set(v) = prefs.edit().putString("wrong_game_feeds", v).apply()

    var resumeLast: Boolean
        get() = prefs.getBoolean("resume_last", false)
        set(v) = prefs.edit().putBoolean("resume_last", v).apply()

    /** IPTV sources added on this TV. */
    var sources: List<Source>
        get() = Source.list(runCatching { org.json.JSONArray(prefs.getString("sources", "[]")) }.getOrNull())
        set(v) = prefs.edit().putString("sources", org.json.JSONArray(v.map { it.toJson() }).toString()).apply()

    fun recentsFor(p: String): List<String> = (prefs.getString("recent:$p", "") ?: "").split('\n').filter { it.isNotBlank() }
    fun pushRecent(p: String, name: String) {
        val l = (listOf(name) + recentsFor(p).filter { it != name }).take(15)
        prefs.edit().putString("recent:$p", l.joinToString("\n")).apply()
    }
}

internal fun xtreamOverride(url: String?, user: String?, pass: String?): Xc? {
    if (url.isNullOrBlank() || user.isNullOrBlank() || pass.isNullOrBlank()) return null
    val base = url.trim().trimEnd('/')
    val endpoint = runCatching { URL(base) }.getOrNull() ?: return null
    if (endpoint.protocol !in listOf("http", "https") || endpoint.host.isBlank() ||
        endpoint.userInfo != null || endpoint.query != null || endpoint.ref != null) return null
    return Xc(base, user, pass)
}

fun parseLiveConfig(text: String?, settings: Settings): LiveConfig {
    val live = text?.let { runCatching { JSONObject(it).optJSONObject("livetv") }.getOrNull() } ?: JSONObject()
    fun list(key: String, def: List<String>) = live.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: def
    val aliases = DEFAULT_ALIASES + (live.optJSONObject("network_aliases")?.let { o ->
        o.keys().asSequence().associateWith { k -> o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList<String>() }
    } ?: emptyMap<String, List<String>>())
    return LiveConfig(
        m3uUrl = settings.m3uOverride.ifBlank { live.optString("m3u_url", "") },
        epgUrl = settings.epgOverride.ifBlank { live.optString("epg_url", "") },
        leagues = list("leagues", listOf("nfl", "college-football", "nba", "nhl")),
        favoriteTeams = list("favorite_teams", emptyList()).map { it.uppercase() }.toSet(),
        sportsGroupKeywords = list("sports_group_keywords", listOf("sport", "espn", "nfl", "nba", "nhl", "mlb", "ncaa", "football", "fox sports", "dazn")),
        networkAliases = aliases,
        accent = live.optString("accent", ""),
        askProfile = live.optBoolean("ask_profile", false),
        xc = settings.xcOverride ?: live.optJSONObject("xc")?.let { o ->
            val base = o.optString("url").ifBlank { Regex("^https?://[^/]+").find(settings.m3uOverride.ifBlank { live.optString("m3u_url", "") })?.value ?: "" }
            val u = o.optString("username"); val p = o.optString("password")
            if (base.isBlank() || u.isBlank() || p.isBlank()) null else Xc(base.trimEnd('/'), u, p)
        },
        dvr = live.optJSONObject("dvr")?.let { o ->
            val u = o.optString("url").trimEnd('/'); val k = o.optString("api_key")
            if (u.isBlank() || k.isBlank()) null else Dvr(u, k)
        },
        sources = (Source.list(live.optJSONArray("sources"), fromSetup = true) + settings.sources).distinctBy { it.m3u() },
        profiles = live.optJSONArray("profiles")?.let { a ->
            (0 until a.length()).mapNotNull { i -> a.optJSONObject(i) }.map { o ->
                fun arr(k: String) = o.optJSONArray(k)?.let { x -> (0 until x.length()).map { x.getString(it) } } ?: emptyList()
                Profile(
                    o.optString("name", "Profile"), o.optBoolean("sports", false), arr("groups"), arr("keywords"),
                    o.optString("color", ""), o.optBoolean("kids", false), o.optString("pin", "").filter { it.isDigit() },
                )
            }.takeIf { it.isNotEmpty() }
        } ?: DEFAULT_PROFILES,
    )
}

/** Process-wide cache so the player can page channels without reloading. */
object Repo {
    @Volatile var channels: List<Channel> = emptyList()
    @Volatile var epg: Map<String, List<Programme>> = emptyMap()
    @Volatile var games: List<Game> = emptyList()
    @Volatile var leagues: List<String> = emptyList()
    @Volatile var favTeams: Set<String> = emptySet()
    @Volatile var aliases: Map<String, List<String>> = emptyMap()
    /** Other feeds of the game being watched (stream URLs, best first), so the player can switch when one dies. */
    /** Games already announced this session, so Home and the player don't both prompt. */
    val notified: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

    fun cacheDir(ctx: Context) = File(ctx.filesDir, "cache").apply { mkdirs() }

    private fun chanCache(ctx: Context) = File(cacheDir(ctx), "channels.tsv")
    private var currentFeeds = ""
    private var loadedGuide = false

    fun playlistAgeMs(ctx: Context) = chanCache(ctx).let { if (it.exists()) System.currentTimeMillis() - it.lastModified() else Long.MAX_VALUE }

    fun feedsKey(feeds: List<Feed>): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest(feeds.joinToString("\u0000") { "${it.m3u}\u0000${it.epg}" }.toByteArray())
        .joinToString("") { "%02x".format(it) }

    fun selectFeeds(key: String) {
        if (key == currentFeeds) return
        currentFeeds = key
        loadedGuide = false
        channels = emptyList()
        epg = emptyMap()
    }

    /** Loads every feed and merges them; a feed that fails is skipped unless all of them do. */
    fun loadPlaylist(ctx: Context, feeds: List<Feed>): List<Channel> {
        val mixed = feeds.size > 1
        val parts = feeds.map { f -> runCatching {
            val list = readPlaylist(f.m3u)
            if (mixed && f.prefix != null) list.map { it.copy(group = "${f.prefix} · ${it.group}") } else list
        } }
        if (parts.all { it.isFailure }) throw parts.first().exceptionOrNull()!!
        val list = parts.mapNotNull { it.getOrNull() }.flatten().mapIndexed { i, c -> c.copy(index = i) }
        val url = feedsKey(feeds)
        runCatching {
            val tmp = File(cacheDir(ctx), "channels.tsv.tmp")
            tmp.bufferedWriter().use { w ->
                w.append("#url\t").append(clean(url)).append('\n')
                list.forEach { c -> w.append(listOf(c.name, c.number, c.tvgId, c.logo, c.group, c.url, if (c.idleEventSlot) "1" else "0", c.archiveDays.toString(), c.archiveTemplate).joinToString("\t") { clean(it) }).append('\n') }
            }
            tmp.renameTo(chanCache(ctx))
        }
        return list.also { channels = it }
    }

    private fun epgCache(ctx: Context) = File(cacheDir(ctx), "epg.tsv")

    fun epgAgeMs(ctx: Context) = epgCache(ctx).let { if (loadedGuide && it.exists()) System.currentTimeMillis() - it.lastModified() else Long.MAX_VALUE }

    fun loadEpg(ctx: Context, key: String, urls: List<String>, chans: List<Channel>) {
        val wanted = chans.map { it.tvgId }.filter { it.isNotBlank() }.toSet()
        val merged = HashMap<String, List<Programme>>()
        var any = false
        urls.filter { it.isNotBlank() }.distinct().forEach { url ->
            runCatching {
                val (conn, s) = httpOpen(url, 20000)
                val fresh = try { s.use { parseEpg(it, wanted, historyHours = 7 * 24) } } finally { conn.disconnect() }
                fresh.forEach { (k, v) -> merged.putIfAbsent(k, v) }
                any = true
            }
        }
        if (!any) return
        epg = merged
        loadedGuide = true
        runCatching { saveEpg(ctx, key, merged) }
    }

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')

    /** The parsed guide window, so the next launch shows it without re-downloading the full XMLTV. */
    private fun saveEpg(ctx: Context, key: String, m: Map<String, List<Programme>>) {
        val tmp = File(cacheDir(ctx), "epg.tsv.tmp")
        tmp.bufferedWriter().use { w ->
            w.append("#episodes54\t").append(key).append('\n')
            m.forEach { (id, list) ->
                list.forEach { p ->
                    w.append(clean(id)).append('\t').append(p.start.toString()).append('\t').append(p.stop.toString())
                        .append('\t').append(clean(p.title)).append('\t').append(clean(p.desc.take(300)))
                        .append('\t').append(clean(p.episode)).append('\n')
                }
            }
        }
        tmp.renameTo(epgCache(ctx))
    }

    fun loadCachedEpg(ctx: Context, key: String) {
        if (loadedGuide) return
        val f = epgCache(ctx)
        if (!f.exists()) return
        val now = System.currentTimeMillis()
        runCatching {
            val m = HashMap<String, ArrayList<Programme>>()
            f.bufferedReader().useLines { lines ->
                val it = lines.iterator()
                if (!it.hasNext()) return@runCatching
                val header = it.next()
                val currentWindow = header == "#episodes54\t$key"
                if (!currentWindow && header != "#guide54\t$key" && header != "#key\t$key") return@runCatching
                it.forEach { l ->
                    val p = l.split('\t', limit = 6)
                    val stop = p.getOrNull(2)?.toLongOrNull() ?: return@forEach
                    if (p.size < 5 || stop < now - 7 * 86_400_000L) return@forEach
                    m.getOrPut(p[0]) { ArrayList() } += Programme(p[1].toLongOrNull() ?: return@forEach, stop, p[3], p[4], p.getOrNull(5).orEmpty())
                }
                epg = m
                loadedGuide = currentWindow
            }
        }
    }

    /** [url] skips the cache when it was saved for a different playlist. */
    fun loadCachedPlaylist(ctx: Context, url: String? = null) {
        if (channels.isNotEmpty()) return
        val f = chanCache(ctx)
        if (!f.exists()) return
        runCatching {
            val out = ArrayList<Channel>(50_000)
            f.bufferedReader().useLines { lines ->
                lines.forEach { l ->
                    if (l.startsWith("#url\t")) { if (url != null && l.substring(5) != clean(url)) return@runCatching; return@forEach }
                    val p = l.split('\t')
                    if (p.size in 6..9) out += Channel(index = out.size, name = p[0], number = p[1], tvgId = p[2], logo = p[3], group = p[4], url = p[5], idleEventSlot = p.getOrNull(6) == "1",
                        archiveDays = p.getOrNull(7)?.toIntOrNull() ?: 0, archiveTemplate = p.getOrNull(8).orEmpty())
                }
            }
            channels = out
        }
    }
}

data class SearchResults(val channels: List<Channel> = emptyList(), val shows: List<Pair<Channel, Programme>> = emptyList())

/** Exact stations first; event slots stay below regular channels. */
private val numberedSearchEvent = Regex("""\bevents?\s*[-#:]?\s*\d+\b""", RegexOption.IGNORE_CASE)

suspend fun search(chans: List<Channel>, epg: Map<String, List<Programme>>, q: String, adult: Boolean): SearchResults {
    val exact = ArrayList<Channel>(40)
    val prefix = ArrayList<Channel>(40)
    val other = ArrayList<Channel>(40)
    val events = ArrayList<Channel>(40)
    val now = System.currentTimeMillis()
    val seen = HashSet<String>()
    data class Match(val channel: Channel, val programme: Programme, val order: Int)
    val order = compareBy<Match> { it.programme.start }.thenBy { it.order }
    val shows = PriorityQueue(80, order.reversed())
    var position = 0
    val adultGroups = HashMap<String, Boolean>()
    for ((index, ch) in chans.withIndex()) {
        if (index % 256 == 0) coroutineContext.ensureActive()
        if (!adult && adultGroups.getOrPut(ch.group) { isAdultGroup(ch.group) }) continue
        if (ch.name.contains(q, true) || ch.number == q) {
            val bucket = when {
                ch.name.equals(q, true) || ch.number == q -> exact
                numberedSearchEvent.containsMatchIn(ch.name) -> events
                ch.name.startsWith(q, true) -> prefix
                else -> other
            }
            if (bucket.size < 40) bucket += ch
        }
        if (ch.tvgId.isBlank() || !seen.add(ch.tvgId)) continue
        epg[ch.tvgId]?.forEach { p ->
            if (p.stop > now && (p.title.contains(q, true) || p.episode.contains(q, true))) {
                if (shows.size < 80 || p.start < shows.peek()!!.programme.start) {
                    if (shows.size == 80) shows.poll()
                    shows += Match(ch, p, position)
                }
                position++
            }
        }
    }
    return SearchResults((exact + prefix + other + events).take(40), shows.sortedWith(order).map { it.channel to it.programme })
}

/** Index of the channel whose guide number matches what was typed on the remote ("7" matches "7" and "7.0"). */
fun findByNumber(list: List<Channel>, typed: String): Int {
    val n = typed.toDoubleOrNull() ?: return -1
    return list.indexOfFirst { it.number == typed || it.number.toDoubleOrNull() == n }
}

fun gameKey(g: Game) = "${g.league}:${g.id}"

fun isFavGame(g: Game, favs: Set<String>) = g.home.abbr.uppercase() in favs || g.away.abbr.uppercase() in favs

/** A favorite-team or reminded game starting now (2 minutes before to 20 minutes after kickoff) that hasn't been announced. */
fun dueKickoffs(games: List<Game>, favs: Set<String>, reminders: Set<String>): List<Game> {
    val now = System.currentTimeMillis()
    return games.filter { g ->
        val k = gameKey(g)
        k !in Repo.notified && g.state != "post" && (isFavGame(g, favs) || k in reminders) &&
            g.start in (now - 20 * 60_000)..(now + 2 * 60_000)
    }
}

/** ESPN's short network names → how IPTV playlists usually name the channel. */
val DEFAULT_ALIASES = mapOf(
    "USA Net" to listOf("USA Network", "USA"),
    "CBSSN" to listOf("CBS Sports Network"),
    "FS1" to listOf("Fox Sports 1"),
    "FS2" to listOf("Fox Sports 2"),
    "BTN" to listOf("Big Ten Network"),
    "SECN" to listOf("SEC Network"),
    "ACCN" to listOf("ACC Network"),
    "NBA TV" to listOf("NBATV"),
    "MLBN" to listOf("MLB Network"),
    "NHLN" to listOf("NHL Network"),
    "NFL Net" to listOf("NFL Network"),
    "TruTV" to listOf("truTV", "Tru TV"),
)

/** Camera and transcoded feeds can take 15+ s to send their first bytes through a proxying playlist service. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
fun slowStartHttp() = androidx.media3.datasource.DefaultHttpDataSource.Factory()
    .setConnectTimeoutMs(15_000)
    .setReadTimeoutMs(30_000)
    .setAllowCrossProtocolRedirects(true)

fun remindKey(ch: Channel, p: Programme) = "${p.start}\t${ch.url}\t${p.title}"

/** A show reminder starting now (2 minutes before to 10 minutes after): (key, url, title). */
fun dueShowReminder(set: Set<String>, now: Long = System.currentTimeMillis()): Triple<String, String, String>? =
    set.firstNotNullOfOrNull { k ->
        val parts = k.split('\t')
        val start = parts.getOrNull(0)?.toLongOrNull() ?: return@firstNotNullOfOrNull null
        if (k !in Repo.notified && now in (start - 120_000)..(start + 600_000) && parts.size >= 3) Triple(k, parts[1], parts[2]) else null
    }

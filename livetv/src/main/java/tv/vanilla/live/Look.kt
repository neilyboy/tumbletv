package tv.vanilla.live

import android.content.Context
import androidx.compose.ui.graphics.Color

/** On-TV appearance settings. Stored per box; the setup app can seed them via livetv.look. */
data class Look(
    val scale: Float = 1f,
    val text: Float = 1f,
    val rows: Int = 1,
    val guideHours: Int = 3,
    val accent: String = "",
    val background: String = "midnight",
    val guideLogos: Boolean = true,
    val hero: Int = 1,
    val adult: Boolean = false,
    val emptySlots: Boolean = false,
    val layout: String = "classic",
    /** Home screen "On now": "" recent + favorites, "fav" favorites only, "group:<name>" a guide group. */
    val onNow: String = "",
    val channelNumbers: Boolean = false,
    /** Retained for importing old wallpaper preferences. */
    val wallOpacity: Int = 50,
    val scene: SceneStyle? = null,
    /** Guide row height in dp once fine-tuned on the TV; 0 follows the [rows] preset. */
    val rowDp: Int = 0,
    /** Width of the guide's channel column, in percent of its standard width. */
    val channelColumn: Int = 100,
    val design: ThemeDesign? = null,
    val primeHour: Int = 19,
) {
    /** Slate rows carry a progress rail, so its presets above Compact sit a little taller. */
    fun guideRowDp(): Int = if (rowDp > 0) rowDp else listOf(50, 62, 80)[rows.coerceIn(0, 2)] + if (background == "gander slate" && rows > 0) 14 else 0

    fun channelNumber(number: String): String = if (channelNumbers) number else ""

    fun save(context: Context) {
        context.getSharedPreferences("look", Context.MODE_PRIVATE).edit()
            .putFloat("scale", scale).putFloat("text", text).putInt("rows", rows).putInt("hours", guideHours)
            .putString("accent", accent).putString("background", background).putBoolean("logos", guideLogos)
            .putInt("hero", hero).putBoolean("show_adult", adult).putBoolean("empty", emptySlots).putString("layout", layout).putString("onnow", onNow)
            .putBoolean("channel_numbers", channelNumbers).putInt("wall", wallOpacity).putInt("row_dp", rowDp).putInt("chan_col", channelColumn)
            .putString("studio_v1", design?.encode()).putInt("prime_hour", primeHour).apply()
    }

    companion object {
        val HEROES = listOf("Off", "Compact", "Large")
        val LAYOUTS = linkedMapOf("classic" to "Classic grid", "river" to "River: what's on now, by topic", "surf" to "Surf: full-screen channel flipping")
        val ACCENTS = listOf(
            "" to "From config", "#72EDAF" to "ChanMesh green", "#E5484D" to "Red", "#E93D82" to "Crimson", "#D6409F" to "Pink", "#AB4ABA" to "Magenta",
            "#8E4EC6" to "Purple", "#6E56CF" to "Violet", "#3E63DD" to "Indigo", "#3E8BFF" to "Blue", "#68DDFD" to "Sky",
            "#00A2C7" to "Cyan", "#12A594" to "Teal", "#4CC38A" to "Mint", "#30A46C" to "Green", "#99D52A" to "Lime",
            "#FFE629" to "Yellow", "#FFC53D" to "Gold", "#FFB224" to "Amber", "#F76B15" to "Orange", "#E54D2E" to "Tomato",
            "#AD7F58" to "Brown", "#A18072" to "Bronze", "#BCBBB5" to "Sand", "#9BA1A6" to "Silver", "#EDEDED" to "White",
        )
        val BACKGROUNDS = linkedMapOf(
            "gander midnight" to Triple(Color(0xFF081116), Color(0xFF12222B), Color(0xFF1C3940)),
            "gander glacier" to Triple(Color(0xFF090F20), Color(0xFF161E3E), Color(0xFF253862)),
            "gander ember" to Triple(Color(0xFF150E14), Color(0xFF341A20), Color(0xFF503030)),
            "gander slate" to Triple(Color(0xFF111820), Color(0xFF1C2530), Color(0xFF2A3644)),
            "midnight" to Triple(Color(0xFF0B100E), Color(0xFF111816), Color(0xFF26322D)),
            "oled" to Triple(Color(0xFF000000), Color(0xFF111111), Color(0xFF222222)),
            "navy" to Triple(Color(0xFF0A1428), Color(0xFF14213D), Color(0xFF22345C)),
            "graphite" to Triple(Color(0xFF161616), Color(0xFF222222), Color(0xFF333333)),
            "slate" to Triple(Color(0xFF111820), Color(0xFF1C2530), Color(0xFF2A3644)),
            "plum" to Triple(Color(0xFF160F1E), Color(0xFF221A2E), Color(0xFF332742)),
            "wine" to Triple(Color(0xFF1A0C10), Color(0xFF28151B), Color(0xFF3A2129)),
            "forest" to Triple(Color(0xFF0C1610), Color(0xFF15231A), Color(0xFF213528)),
            "teal" to Triple(Color(0xFF08171A), Color(0xFF112428), Color(0xFF1C363B)),
            "espresso" to Triple(Color(0xFF17110D), Color(0xFF231B15), Color(0xFF342920)),
            "accent glow" to Triple(Color(0xFF0B0D12), Color(0xFF171A22), Color(0xFF262B38)),
            "aurora" to Triple(Color(0xFF0B1A2A), Color(0xFF15263A), Color(0xFF223A52)),
            "northern lights" to Triple(Color(0xFF0A1B22), Color(0xFF142A30), Color(0xFF203E46)),
            "ocean" to Triple(Color(0xFF0A1628), Color(0xFF13233A), Color(0xFF1F3552)),
            "sunset" to Triple(Color(0xFF1A0E1E), Color(0xFF28182E), Color(0xFF3A2542)),
            "ember" to Triple(Color(0xFF180C0A), Color(0xFF261613), Color(0xFF38221D)),
            "dusk" to Triple(Color(0xFF131226), Color(0xFF1E1C36), Color(0xFF2C2A4C)),
        )
        /** Backgrounds drawn as a diagonal gradient; "accent glow" is built from the accent color at draw time. */
        val GRADIENTS = mapOf(
            "gander midnight" to listOf(Color(0xFF0F2127), Color(0xFF070A10), Color(0xFF12332F)),
            "gander glacier" to listOf(Color(0xFF161E3E), Color(0xFF070A10), Color(0xFF152F50)),
            "gander ember" to listOf(Color(0xFF341A20), Color(0xFF070A10), Color(0xFF3D271B)),
            "gander slate" to listOf(Color(0xFF111820), Color(0xFF111820), Color(0xFF10171F)),
            "aurora" to listOf(Color(0xFF0B1A2A), Color(0xFF0E2B2E), Color(0xFF1A1033)),
            "northern lights" to listOf(Color(0xFF0A2A22), Color(0xFF0B1B2A), Color(0xFF120B24)),
            "ocean" to listOf(Color(0xFF06223A), Color(0xFF0A1628), Color(0xFF05090F)),
            "sunset" to listOf(Color(0xFF2A1022), Color(0xFF1A0E1E), Color(0xFF0D0B14)),
            "ember" to listOf(Color(0xFF2B1208), Color(0xFF180C0A), Color(0xFF0B0909)),
            "dusk" to listOf(Color(0xFF1E1B3A), Color(0xFF131226), Color(0xFF0A0A12)),
        )

        fun load(context: Context): Look? {
            val p = context.getSharedPreferences("look", Context.MODE_PRIVATE)
            if (!p.contains("scale")) return null
            return Look(
                p.getFloat("scale", 1f), p.getFloat("text", 1f), p.getInt("rows", 1), p.getInt("hours", 3),
                p.getString("accent", "") ?: "", p.getString("background", "midnight") ?: "midnight", p.getBoolean("logos", true),
                p.getInt("hero", 1), p.getBoolean("show_adult", false), p.getBoolean("empty", false), p.getString("layout", "classic") ?: "classic", p.getString("onnow", "") ?: "",
                p.getBoolean("channel_numbers", false), p.getInt("wall", 50),
                rowDp = p.getInt("row_dp", 0), channelColumn = p.getInt("chan_col", 100),
                design = ThemeDesign.decode(p.getString("studio_v1", null)),
                primeHour = p.getInt("prime_hour", 19).coerceIn(16, 23),
            )
        }

        fun fromJson(o: org.json.JSONObject?): Look = if (o == null) Look() else Look(
            o.optDouble("scale", 1.0).toFloat(), o.optDouble("text", 1.0).toFloat(), o.optInt("rows", 1),
            o.optInt("guide_hours", 3), o.optString("accent", ""), o.optString("background", "midnight"),
            o.optBoolean("guide_logos", true), o.optInt("hero", 1), o.optBoolean("adult_channels", false),
            o.optBoolean("empty_event_slots", false), o.optString("guide_layout", "classic"),
            channelNumbers = o.optBoolean("channel_numbers", false),
        )
    }
}

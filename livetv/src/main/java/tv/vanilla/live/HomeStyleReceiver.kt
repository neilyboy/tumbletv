package tv.vanilla.live

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

data class SceneStyle(val scene: String, val tone: String, val shape: String, val size: String, val clock: String) {
    val art get() = when (scene) {
        "ridge" -> R.drawable.slate_ridge
        "valley" -> R.drawable.slate_valley
        "shore" -> R.drawable.slate_shore
        "boreal" -> R.drawable.slate_boreal
        "sienna" -> R.drawable.slate_sienna
        "orbit" -> R.drawable.slate_orbit
        else -> 0
    }
    fun valid() = art != 0 && tone in listOf("dark","light","color") &&
        shape in listOf("circle","tile") && size in listOf("s","m","l") && clock in listOf("left","right")
    fun encode() = listOf(scene,tone,shape,size,clock).joinToString(":")
    companion object {
        fun decode(raw: String?): SceneStyle? {
            val parts = raw?.split(':') ?: return null
            if (parts.size != 5) return null
            return SceneStyle(parts[0],parts[1],parts[2],parts[3],parts[4]).takeIf { it.valid() }
        }
    }
}

/** Appearance-only command from the Android shell. No activities, URLs or playback. */
class HomeStyleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "tv.vanilla.live.HOME_STYLE") return
        val palette = intent.getStringExtra("palette") ?: return
        val rgb = intent.getStringExtra("rgb") ?: return
        val raw = intent.getStringExtra("sceneStyle")
        if (raw != null && (palette != "slate" || SceneStyle.decode(raw) == null)) return
        val edit = context.getSharedPreferences("home_style", Context.MODE_PRIVATE).edit().putString("sceneStyle", raw)
        when {
            palette == "reset" -> edit.clear()
            palette in listOf("midnight", "glacier", "ember", "slate") && rgb.matches(Regex("[0-9a-fA-F]{6}")) ->
                edit.putString("palette", "gander $palette").putString("accent", "#$rgb")
            else -> return
        }
        if (edit.commit() && isOrderedBroadcast) setResult(1, if (raw == null) "GANDER_STYLE_OK" else "GANDER_SCENE_OK", null)
    }
}

fun Context.homeLook(base: Look): Look {
    val prefs = getSharedPreferences("home_style", Context.MODE_PRIVATE)
    val palette = prefs.getString("palette", null) ?: return base.migrateWallpaper()
    return base.copy(background = palette, design = null, accent = prefs.getString("accent", null) ?: base.accent,
        scene = SceneStyle.decode(prefs.getString("sceneStyle", null)))
}

package tv.vanilla.live

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Appearance-only command from the Android shell. No activities, URLs or playback. */
class HomeStyleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "tv.vanilla.live.HOME_STYLE") return
        val palette = intent.getStringExtra("palette") ?: return
        val rgb = intent.getStringExtra("rgb") ?: return
        val edit = context.getSharedPreferences("home_style", Context.MODE_PRIVATE).edit()
        when {
            palette == "reset" -> edit.clear()
            palette in listOf("midnight", "glacier", "ember", "slate") && rgb.matches(Regex("[0-9a-fA-F]{6}")) ->
                edit.putString("palette", "gander $palette").putString("accent", "#$rgb")
            else -> return
        }
        if (edit.commit() && isOrderedBroadcast) setResult(1, "GANDER_STYLE_OK", null)
    }
}

fun Context.homeLook(base: Look): Look {
    val prefs = getSharedPreferences("home_style", Context.MODE_PRIVATE)
    val palette = prefs.getString("palette", null) ?: return base
    return base.copy(background = palette, accent = prefs.getString("accent", null) ?: base.accent)
}

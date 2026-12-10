package tv.vanilla.live

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Recordings saved on this TV: a schedule in prefs, .ts files plus a .json sidecar. */
object Recorder {
    const val PAD_MS = 60_000L

    data class Rec(val start: Long, val stop: Long, val url: String, val title: String, val channel: String, val logo: String) {
        fun line() = listOf(start, stop, url, title.replace('\t', ' '), channel.replace('\t', ' '), logo).joinToString("\t")
        val key get() = "$start\t$url"
    }

    data class Saved(val file: File, val title: String, val channel: String, val start: Long, val stop: Long, val logo: String) {
        val recording get() = System.currentTimeMillis() < stop + PAD_MS && file.lastModified() > System.currentTimeMillis() - 60_000
    }

    private fun parse(s: String) = s.split('\t').takeIf { it.size >= 6 }?.let {
        Rec(it[0].toLongOrNull() ?: 0L, it[1].toLongOrNull() ?: 0L, it[2], it[3], it[4], it[5])
    }

    fun scheduled(ctx: Context): List<Rec> {
        val now = System.currentTimeMillis()
        return Settings(ctx).recordings.mapNotNull(::parse).filter { it.stop + PAD_MS > now }.sortedBy { it.start }
    }

    fun isScheduled(ctx: Context, ch: Channel, p: Programme) = scheduled(ctx).any { it.start == p.start && it.url == ch.url }

    fun schedule(ctx: Context, ch: Channel, p: Programme) {
        val s = Settings(ctx)
        s.recordings = scheduled(ctx).map { it.line() }.toSet() + Rec(p.start, p.stop, ch.url, p.title, ch.name, ch.logo).line()
        RecordService.kick(ctx)
    }

    fun cancel(ctx: Context, start: Long, url: String) {
        Settings(ctx).recordings = scheduled(ctx).filterNot { it.start == start && it.url == url }.map { it.line() }.toSet()
        RecordService.kick(ctx)
    }

    private fun dirs(ctx: Context) = (ctx.getExternalFilesDirs(null).filterNotNull() + ctx.filesDir).map { File(it, "recordings") }

    /** The mounted storage with the most free space, so a USB drive wins over the box's own storage. */
    fun dir(ctx: Context): File {
        val ds = drives(ctx); val pick = Settings(ctx).recordDrive
        return (ds.firstOrNull { it.path == pick } ?: ds.maxByOrNull { it.usableSpace } ?: ctx.filesDir).let { File(it, "recordings") }
    }

    fun drives(ctx: Context): List<File> = ctx.getExternalFilesDirs(null).filterNotNull()
        .filter { Environment.getExternalStorageState(it) == Environment.MEDIA_MOUNTED }

    fun driveName(f: File) = (if (runCatching { Environment.isExternalStorageRemovable(f) }.getOrDefault(false)) "USB drive" else "This TV") +
        " · ${size(f.usableSpace)} free"

    fun saved(ctx: Context): List<Saved> = dirs(ctx).flatMap { d -> d.listFiles { f -> f.extension == "ts" }?.toList() ?: emptyList() }
        .map { f ->
            val m = runCatching { JSONObject(File(f.path.removeSuffix(".ts") + ".json").readText()) }.getOrNull()
            Saved(f, m?.optString("title") ?: f.nameWithoutExtension, m?.optString("channel") ?: "", m?.optLong("start") ?: f.lastModified(),
                m?.optLong("stop") ?: 0L, m?.optString("logo") ?: "")
        }.sortedByDescending { it.start }

    fun delete(ctx: Context, s: Saved) {
        val live = scheduled(ctx).filter { it.start == s.start && it.channel == s.channel }
        if (live.isNotEmpty()) {
            Settings(ctx).recordings = scheduled(ctx).filterNot { it in live }.map { it.line() }.toSet()
            RecordService.kick(ctx)
        }
        s.file.delete(); File(s.file.path.removeSuffix(".ts") + ".json").delete()
    }

    fun size(bytes: Long) = if (bytes >= 1_000_000_000) "%.1f GB".format(bytes / 1e9) else "${bytes / 1_000_000} MB"
}

class RecordService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = HashMap<String, Job>()
    private var loop: Job? = null

    companion object {
        fun kick(ctx: Context) { runCatching { ctx.startForegroundService(Intent(ctx, RecordService::class.java)) } }
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        notify("Recordings scheduled")
        if (loop?.isActive != true) loop = scope.launch {
            while (isActive) {
                tick()
                if (Recorder.scheduled(this@RecordService).isEmpty() && synchronized(jobs) { jobs.values.none { it.isActive } }) { stopSelf(); break }
                delay(15_000)
            }
        } else scope.launch { tick() }
        return START_STICKY
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private fun tick() = synchronized(jobs) {
        val now = System.currentTimeMillis()
        val due = Recorder.scheduled(this)
        val keys = due.map { it.key }.toSet()
        jobs.entries.removeAll { (k, j) -> if (k !in keys) { j.cancel(); true } else false }
        for (r in due) if (r.start - 30_000 <= now && r.key !in jobs) jobs[r.key] = scope.launch { record(r) }
        val on = due.filter { jobs[it.key]?.isActive == true }
        notify(if (on.isEmpty()) "${due.size} recording(s) scheduled" else "Recording " + on.joinToString { it.title })
    }

    private suspend fun record(r: Recorder.Rec) {
        val dir = Recorder.dir(this).apply { mkdirs() }
        fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().take(40).ifBlank { "show" }
        val base = "${safe(r.channel)} - ${SimpleDateFormat("yyyy-MM-dd HHmm", Locale.US).format(Date(r.start))} - ${safe(r.title)}"
        File(dir, "$base.json").writeText(JSONObject().put("title", r.title).put("channel", r.channel).put("start", r.start)
            .put("stop", r.stop).put("logo", r.logo).toString())
        val end = r.stop + Recorder.PAD_MS
        val buf = ByteArray(64 * 1024)
        FileOutputStream(File(dir, "$base.ts"), true).use { out ->
            while (currentCoroutineContext().isActive && System.currentTimeMillis() < end) {
                runCatching {
                    val c = URL(r.url).openConnection() as HttpURLConnection
                    c.connectTimeout = 15_000; c.readTimeout = 20_000
                    try {
                        c.inputStream.use { ins ->
                            while (currentCoroutineContext().isActive && System.currentTimeMillis() < end) {
                                val n = ins.read(buf); if (n < 0) break; out.write(buf, 0, n)
                            }
                        }
                    } finally { c.disconnect() }
                }
                if (System.currentTimeMillis() < end) delay(2_000)
            }
        }
    }

    private fun notify(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("rec", "Recordings", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "rec").setSmallIcon(R.mipmap.ic_launcher).setContentTitle(getString(R.string.app_name)).setContentText(text).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(1, n)
    }
}

/** Picks up scheduled recordings after the TV restarts. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Recorder.scheduled(context).isNotEmpty()) RecordService.kick(context)
    }
}

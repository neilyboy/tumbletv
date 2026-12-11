package tv.vanilla.live

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant

/** A Dispatcharr-compatible server DVR, used only when the setup configuration supplies its URL and API key. */
data class Dvr(val base: String, val key: String) {
    data class Item(val id: Int, val title: String, val channel: String, val start: Long, val stop: Long, val status: String, val file: String = "")

    private fun req(method: String, path: String, body: JSONObject? = null): String {
        val c = URL(base + path).openConnection() as HttpURLConnection
        c.requestMethod = method; c.connectTimeout = 10_000; c.readTimeout = 30_000
        c.setRequestProperty("X-API-Key", key); c.setRequestProperty("Accept", "application/json")
        if (body != null) {
            c.doOutput = true; c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        try {
            val code = c.responseCode
            val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (code >= 300) error("Server DVR said $code ${text.take(100)}")
            return text
        } finally { c.disconnect() }
    }

    fun schedule(channelId: Int, channelName: String, p: Programme) {
        req("POST", "/api/channels/recordings/", JSONObject().put("channel", channelId)
            .put("start_time", Instant.ofEpochMilli(p.start).toString()).put("end_time", Instant.ofEpochMilli(p.stop).toString())
            .put("custom_properties", JSONObject().put("program", JSONObject().put("title", p.title).put("description", p.desc)).put("vanilla_channel", channelName)))
    }

    fun list(): List<Item> {
        val t = req("GET", "/api/channels/recordings/").trim()
        val arr = if (t.startsWith("[")) JSONArray(t) else JSONObject(t).optJSONArray("results") ?: JSONArray()
        fun ms(s: String) = runCatching { Instant.parse(s).toEpochMilli() }.getOrDefault(0L)
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map { o ->
            val cp = o.optJSONObject("custom_properties") ?: JSONObject()
            Item(o.optInt("id"), cp.optJSONObject("program")?.optString("title")?.takeIf { it.isNotBlank() } ?: "Recording",
                cp.optString("vanilla_channel").ifBlank { "Channel ${o.opt("channel")}" }, ms(o.optString("start_time")), ms(o.optString("end_time")), cp.optString("status"),
                cp.optString("file_url").ifBlank { cp.optString("output_file_url") })
        }.sortedByDescending { it.start }
    }

    fun delete(id: Int) { req("DELETE", "/api/channels/recordings/$id/") }

    fun fileUrl(d: Item) = if (d.file.startsWith("/")) base + d.file else "$base/api/channels/recordings/${d.id}/file/"
}

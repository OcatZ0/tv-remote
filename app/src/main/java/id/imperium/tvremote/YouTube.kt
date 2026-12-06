package id.imperium.tvremote

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class Video(val id: String, val title: String, val channel: String, val duration: String)

// Search runs on the phone against the YouTube results page, so the projector only receives the final video id.
// shortcut: scrapes ytInitialData from the HTML, breaks if YouTube changes that page; then switch to the Data API.
const val MAX_QUEUE = 50
private const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36"

object YouTube {
    // ~230 KB per decoded thumbnail, so only the latest few searches stay in memory.
    private val thumbs = LruCache<String, ImageBitmap>(60)
    private val videoId = Regex("(?:v=|youtu\\.be/|shorts/|live/|embed/)([\\w-]{11})")

    fun videoIdIn(text: String): String? = videoId.find(text)?.groupValues?.get(1)

    /** Blocking. */
    fun search(query: String): List<Video> {
        val html = get("https://www.youtube.com/results?hl=id&search_query=" + URLEncoder.encode(query, "UTF-8"))
        val start = html.indexOf("var ytInitialData = ").takeIf { it >= 0 } ?: return emptyList()
        val json = html.substring(start + 20, html.indexOf(";</script>", start))
        val out = mutableListOf<Video>()
        collect(JSONObject(json), out)
        return out.distinctBy { it.id }.take(20)
    }

    /** Blocking. Title and channel for a bare video id, e.g. from a shared link. */
    fun info(id: String): Video? = runCatching {
        val o = JSONObject(get("https://www.youtube.com/oembed?format=json&url=https://www.youtube.com/watch?v=$id"))
        Video(id, o.optString("title"), o.optString("author_name"), "")
    }.getOrNull()

    /** Blocking; kept in memory for the app session, thumbnails are small (~10 KB). */
    fun thumbnail(id: String): ImageBitmap? = thumbs[id] ?: runCatching {
        val bytes = download("https://i.ytimg.com/vi/$id/mqdefault.jpg")
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }.getOrNull()?.also { thumbs.put(id, it) }

    private fun collect(node: Any?, out: MutableList<Video>) {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("videoRenderer")?.let { v ->
                    val id = v.optString("videoId")
                    if (id.isNotEmpty()) out += Video(id, text(v.optJSONObject("title")), text(v.optJSONObject("ownerText")), text(v.optJSONObject("lengthText")))
                    return
                }
                node.keys().forEach { collect(node.opt(it), out) }
            }
            is JSONArray -> for (i in 0 until node.length()) collect(node.opt(i), out)
        }
    }

    private fun text(o: JSONObject?): String =
        o?.optString("simpleText")?.takeIf { it.isNotEmpty() }
            ?: o?.optJSONArray("runs")?.let { runs -> (0 until runs.length()).joinToString("") { runs.getJSONObject(it).optString("text") } }
            ?: ""

    private fun get(url: String): String = download(url).toString(Charsets.UTF_8)

    /** Blocking. A temporary YouTube playlist that plays [ids] in order (YouTube takes up to 50), or null. */
    fun queue(ids: List<String>): String? {
        val c = URL("https://www.youtube.com/watch_videos?video_ids=" + ids.take(MAX_QUEUE).joinToString(",")).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false
        c.setRequestProperty("User-Agent", USER_AGENT)
        c.connectTimeout = 8000
        c.readTimeout = 10000
        return try {
            Regex("[?&]list=([\\w-]+)").find(c.getHeaderField("Location") ?: "")?.groupValues?.get(1)
        } finally {
            c.disconnect()
        }
    }

    fun download(url: String): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", USER_AGENT)
        c.setRequestProperty("Accept-Language", "id,en;q=0.8")
        c.connectTimeout = 8000
        c.readTimeout = 10000
        return c.inputStream.use { it.readBytes() }
    }
}

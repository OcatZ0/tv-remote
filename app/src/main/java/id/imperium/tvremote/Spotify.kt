package id.imperium.tvremote

import android.content.res.Resources
import org.json.JSONObject

data class SpotifyTrack(val title: String, val artists: String)

// The public embed page carries the name and track list without a login or API key.
// shortcut: scrapes __NEXT_DATA__ from open.spotify.com/embed, breaks if Spotify changes that page; then switch to the Web API.
object Spotify {
    private val link = Regex("open\\.spotify\\.com/(?:intl-[\\w-]+/)?(track|album|playlist)/([A-Za-z0-9]{22})")
    private val shortLink = Regex("https://spotify\\.link/\\w+")

    fun linkIn(text: String) = link.containsMatchIn(text) || shortLink.containsMatchIn(text)

    /** Blocking. The shared item's name and its tracks in order. */
    fun tracks(text: String, res: Resources): Pair<String, List<SpotifyTrack>> {
        // A short link ends on the full open.spotify.com page, whose HTML contains its own address.
        val match = link.find(text)
            ?: shortLink.find(text)?.let { link.find(YouTube.download(it.value).toString(Charsets.UTF_8)) }
            ?: error(res.getString(R.string.spotify_unrecognized))
        val (type, id) = match.destructured
        val html = YouTube.download("https://open.spotify.com/embed/$type/$id").toString(Charsets.UTF_8)
        val json = html.substringAfter("<script id=\"__NEXT_DATA__\" type=\"application/json\">").substringBefore("</script>")
        val entity = JSONObject(json).getJSONObject("props").getJSONObject("pageProps")
            .getJSONObject("state").getJSONObject("data").getJSONObject("entity")
        val name = entity.optString("name")
        val list = entity.optJSONArray("trackList")
        if (list == null) {
            val artists = entity.optJSONArray("artists")
            val names = (0 until (artists?.length() ?: 0)).joinToString(", ") { artists!!.getJSONObject(it).optString("name") }
            return name to listOf(SpotifyTrack(name, names))
        }
        return name to (0 until list.length()).map { list.getJSONObject(it) }
            .map { SpotifyTrack(it.optString("title"), it.optString("subtitle").replace('\u00a0', ' ')) }
    }
}

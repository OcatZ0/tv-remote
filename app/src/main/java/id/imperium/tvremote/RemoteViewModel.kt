package id.imperium.tvremote

import androidx.annotation.StringRes
import android.app.Application
import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import java.io.File

data class TvApp(val component: String, val label: String = guessLabel(component), val icon: ImageBitmap? = null)

// Placeholder until the real label arrives from the projector.
private fun guessLabel(component: String): String {
    val generic = setOf("com", "org", "net", "id", "android", "google", "tv", "stable", "apps", "app", "activity")
    val pkg = component.substringBefore('/')
    return (pkg.split('.').lastOrNull { it !in generic } ?: pkg).replaceFirstChar { it.uppercase() }
}

data class SavedTv(val name: String, val address: String)

data class NowPlaying(val title: String, val subtitle: String, val playing: Boolean)

private const val SMARTTUBE = "org.smarttube.stable"
private const val YOUTUBE_TV = "com.google.android.youtube.tv"
private const val SMARTTUBE_MAIN = "$SMARTTUBE/com.liskovsoft.smartyoutubetv2.tv.ui.main.SplashActivity"
private const val PLAYER_DATA = "/data/data/$SMARTTUBE/files/app_prefs/video_player_data"
private const val PLAYER_FIELD = "%OB%"
private const val PLAYBACK_MODE_INDEX = 51 // PlayerData.mPlaybackMode in SmartTube's video_player_data
private const val TIMER_END = "/data/local/tmp/tvremote-timer.end"
private const val TOP_MARKER = "==top=="
private val VIDEO_ID = Regex("[\\w-]{11}")
private val PLAYLIST_ID = Regex("[\\w-]+")
private const val SEARCH_PARALLEL = 6
private const val MODE_REPEAT_ONE = 3
private const val MODE_SHUFFLE = 4
const val PLAYER_SMARTTUBE = "smarttube"
const val PLAYER_YOUTUBE = "youtube"
private fun favoritesKey(address: String) = "favorites:$address"

private const val PICTURE_SETTINGS_PKG = "com.hisilicon.tvsetting"
private const val POWER_OFF = "reboot -p || su 0 reboot -p"

data class ProcessStat(val cpuPercent: Double, val memory: String, val name: String)

data class Stats(val cpuPercent: Int, val memUsedMb: Long, val memTotalMb: Long, val top: List<ProcessStat>)

class RemoteViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("remote", Context.MODE_PRIVATE)
    private val labelCache = app.getSharedPreferences("app_labels", Context.MODE_PRIVATE)
    private val iconDir = File(app.filesDir, "icons").apply { mkdirs() }

    var tvs by mutableStateOf(loadTvs())
        private set
    var address by mutableStateOf(prefs.getString("address", "")!!)
        private set
    val activeTv get() = tvs.firstOrNull { it.address == address }
    var status by mutableStateOf(app.getString(R.string.status_not_connected))
    private fun str(@StringRes id: Int, vararg args: Any?) = getApplication<Application>().getString(id, *args)
    var connected by mutableStateOf(false)
    var latency by mutableStateOf<Long?>(null)
    var busy by mutableStateOf(false)
    var apps by mutableStateOf<List<TvApp>>(emptyList())
    var favorites by mutableStateOf(prefs.getStringSet(favoritesKey(address), emptySet())!!.toSet())
    var stats by mutableStateOf<Stats?>(null)
    var tab by mutableIntStateOf(0)
    var nowPlaying by mutableStateOf<NowPlaying?>(null)
    var volume by mutableStateOf<Int?>(null)
    var volumeMax by mutableIntStateOf(100)
    var playbackMode by mutableStateOf<Int?>(null)
    var brightness by mutableStateOf<Int?>(null)
    var sleepUntil by mutableStateOf<Long?>(null)
    var rotation by mutableStateOf<Int?>(null)
    var screenshot by mutableStateOf<ImageBitmap?>(null)
    var shooting by mutableStateOf(false)
    var searchResults by mutableStateOf<List<Video>>(emptyList())
    var searching by mutableStateOf(false)
    private var pendingVideo: String? = null
    private var pendingList: String? = null
    private var latencyShownAt = 0L
    var player by mutableStateOf(prefs.getString("player", PLAYER_SMARTTUBE)!!)
        private set
    var hasSmartTube by mutableStateOf<Boolean?>(null)
        private set
    var hasPictureSettings by mutableStateOf(false)
        private set
    var hasRoot by mutableStateOf(false)
        private set
    var hasBrightness by mutableStateOf(false)
        private set
    // Unknown counts as present so the HY300 setup keeps working before the check returns.
    val usesSmartTube get() = player == PLAYER_SMARTTUBE && hasSmartTube != false
    var lastSent by mutableStateOf<Video?>(null)
        private set

    val client = RemoteClient(app.resources, app.filesDir) { app.assets.open("tvremote-server.jar").use { it.readBytes() } }.apply {
        // Every mouse move is acked, so showing each one would redraw the status bar ~120 times a second.
        onLatency = {
            val now = android.os.SystemClock.uptimeMillis()
            if (now - latencyShownAt >= 500) {
                latencyShownAt = now
                latency = it
            }
        }
        onDisconnect = {
            connected = false
            status = str(R.string.status_disconnected, it.message ?: it.javaClass.simpleName)
        }
    }

    fun connect(newAddress: String = address) {
        if (busy || newAddress.isBlank()) return
        if (newAddress != address) switchTo(newAddress)
        val host = address.substringBefore(':')
        val port = address.substringAfter(':', "5555").toIntOrNull() ?: 5555
        busy = true
        status = str(R.string.status_connecting)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                try {
                    client.connect(host, port)
                } catch (e: java.net.ConnectException) {
                    // Wireless debugging picks a new port after every TV restart; the TV announces it over mDNS.
                    val moved = findTlsPort(host)?.takeIf { it != port } ?: throw e
                    movePort("$host:$moved")
                    client.connect(host, moved)
                }
                connected = true
                // One round trip for what this TV offers; su is only looked up, never run, so no root prompt appears.
                val features = runCatching {
                    client.shell("pm path $SMARTTUBE >/dev/null 2>&1 && echo smarttube; pm path $PICTURE_SETTINGS_PKG >/dev/null 2>&1 && echo picture; command -v su >/dev/null && echo su")
                }.getOrNull()
                hasSmartTube = features?.contains("smarttube")
                hasPictureSettings = features?.contains("picture") == true
                hasRoot = features?.contains("su") == true
                status = str(R.string.status_connected)
                pendingVideo?.let { pendingVideo = null; playVideo(it, list = pendingList) }
            } catch (e: Exception) {
                connected = false
                // A link shared while the projector was off must not start playing at some later connect.
                pendingVideo = null
                pendingList = null
                status = str(R.string.status_failed, e.message ?: e.javaClass.simpleName)
            }
            busy = false
        }
    }

    // Everything read from the previous TV is dropped, so no screen shows its apps or state as if they were this one's.
    private fun switchTo(newAddress: String) {
        client.close()
        connected = false
        address = newAddress
        prefs.edit().putString("address", address).apply()
        favorites = prefs.getStringSet(favoritesKey(address), emptySet())!!.toSet()
        apps = emptyList()
        stats = null
        nowPlaying = null
        volume = null
        playbackMode = null
        brightness = null
        rotation = null
        screenshot = null
        hasSmartTube = null
        hasPictureSettings = false
        hasRoot = false
        hasBrightness = false
        latency = null
    }

    /** Adds [tv], or replaces [old] with it, then connects to it. One entry per address. */
    fun saveTv(old: SavedTv?, tv: SavedTv) {
        tvs = (if (old != null && old in tvs) tvs.map { if (it == old) tv else it } else tvs.filterNot { it.address == tv.address } + tv)
            .distinctBy { it.address }
        storeTvs()
        if (old != null && old.address != tv.address) moveFavorites(old.address, tv.address)
        // Only a rename of the TV in use needs no new connection.
        if (!(tv.address == address && connected)) connect(tv.address)
    }

    /** Wireless debugging: pairs with the code the TV shows, then saves and connects like [saveTv]. */
    fun pairAndSave(old: SavedTv?, tv: SavedTv, pairingPort: Int, code: String) {
        if (busy) return
        busy = true
        status = str(R.string.status_pairing)
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching { client.pair(tv.address.substringBefore(':'), pairingPort, code) }
            withContext(Dispatchers.Main) {
                busy = false
                result.onSuccess { saveTv(old, tv) }.onFailure { status = str(R.string.status_failed, it.message ?: it.javaClass.simpleName) }
            }
        }
    }

    private fun movePort(newAddress: String) {
        tvs = tvs.map { if (it.address == address) it.copy(address = newAddress) else it }
        storeTvs()
        moveFavorites(address, newAddress)
        address = newAddress
        prefs.edit().putString("address", address).apply()
    }

    /** Blocking, up to 5 s. The current wireless debugging port of the TV at [host], if it announces one. */
    private fun findTlsPort(host: String): Int? {
        val nsd = getApplication<Application>().getSystemService(android.net.nsd.NsdManager::class.java)
        val found = java.util.concurrent.LinkedBlockingQueue<Int>()
        val listener = object : android.net.nsd.NsdManager.DiscoveryListener {
            override fun onServiceFound(info: android.net.nsd.NsdServiceInfo) {
                @Suppress("DEPRECATION")
                nsd.resolveService(info, object : android.net.nsd.NsdManager.ResolveListener {
                    override fun onServiceResolved(resolved: android.net.nsd.NsdServiceInfo) {
                        @Suppress("DEPRECATION")
                        if (resolved.host?.hostAddress == host) found.offer(resolved.port)
                    }
                    override fun onResolveFailed(info: android.net.nsd.NsdServiceInfo, error: Int) {}
                })
            }
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onServiceLost(info: android.net.nsd.NsdServiceInfo) {}
            override fun onStartDiscoveryFailed(type: String, error: Int) {}
            override fun onStopDiscoveryFailed(type: String, error: Int) {}
        }
        nsd.discoverServices("_adb-tls-connect._tcp", android.net.nsd.NsdManager.PROTOCOL_DNS_SD, listener)
        return try {
            found.poll(5, java.util.concurrent.TimeUnit.SECONDS)
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
    }

    fun deleteTv(tv: SavedTv) {
        tvs = tvs - tv
        storeTvs()
        prefs.edit().remove(favoritesKey(tv.address)).apply()
        if (tv.address == address) {
            switchTo("")
            status = str(R.string.status_not_connected)
        }
    }

    private fun moveFavorites(from: String, to: String) {
        val set = prefs.getStringSet(favoritesKey(from), null) ?: return
        prefs.edit().putStringSet(favoritesKey(to), set).remove(favoritesKey(from)).apply()
    }

    private fun storeTvs() {
        val json = org.json.JSONArray(tvs.map { org.json.JSONObject().put("name", it.name).put("address", it.address) })
        prefs.edit().putString("tvs", json.toString()).apply()
    }

    private fun loadTvs(): List<SavedTv> {
        prefs.getString("tvs", null)?.let { raw ->
            val json = org.json.JSONArray(raw)
            return (0 until json.length()).map { json.getJSONObject(it) }.map { SavedTv(it.getString("name"), it.getString("address")) }
        }
        // Before the list existed there was one saved address and one favorites set; they become the first TV.
        val old = prefs.getString("address", null) ?: return emptyList()
        val list = listOf(SavedTv("TV 1", old))
        val edit = prefs.edit().putString("tvs", org.json.JSONArray(listOf(org.json.JSONObject().put("name", "TV 1").put("address", old))).toString())
        prefs.getStringSet("favorites", null)?.let { edit.putStringSet(favoritesKey(old), it).remove("favorites") }
        edit.apply()
        return list
    }

    fun reconnectIfNeeded() {
        if (!client.isConnected && !busy && address.isNotBlank()) connect()
    }

    fun key(action: Int, keyCode: Int, repeat: Int = 0) = client.key(action, keyCode, repeat)

    fun tap(keyCode: Int) {
        client.key(android.view.KeyEvent.ACTION_DOWN, keyCode)
        client.key(android.view.KeyEvent.ACTION_UP, keyCode)
    }

    fun text(value: String) = client.text(value)

    fun moveCursor(dx: Int, dy: Int) = client.mouse(0, dx, dy)

    fun scroll(notches: Int) = client.mouse(0, 0, 0, notches)

    fun click() {
        client.mouse(1, 0, 0)
        client.mouse(0, 0, 0)
    }

    fun launch(app: TvApp) = shell("am start -n ${app.component}")

    fun openPictureSettings() = shell("am start -n $PICTURE_SETTINGS_PKG/.main.SettingActivity")

    fun powerOff() = viewModelScope.launch(Dispatchers.IO) {
        // A TV that powers off just drops the connection; one that refuses answers with an error line.
        val out = runCatching { client.shell(POWER_OFF) }.getOrNull() ?: return@launch
        if (Regex("denied|not permitted|not found", RegexOption.IGNORE_CASE).containsMatchIn(out)) {
            status = str(R.string.power_off_denied)
        }
    }

    /** Shared links arrive before the connection may be up, so the video waits for it. */
    fun playVideo(id: String, video: Video? = null, list: String? = null) {
        // The id ends up inside a shell command on the projector, and search ids come straight from a scraped page.
        if (!id.matches(VIDEO_ID) || (list != null && !list.matches(PLAYLIST_ID))) return
        lastSent = video
        if (video == null) viewModelScope.launch(Dispatchers.IO) { YouTube.info(id)?.let { if (lastSent == null) lastSent = it } }
        if (!connected) {
            pendingVideo = id
            pendingList = list
            connect()
            return
        }
        val playlist = if (list == null) "" else "&list=$list"
        val url = "'https://www.youtube.com/watch?v=$id$playlist'"
        if (usesSmartTube) shell("am start -a android.intent.action.VIEW -d $url $SMARTTUBE")
        // Google TV ranks its browser stub above YouTube for these links, so ask YouTube by name and let the TV choose only when it is missing.
        else shell("am start -a android.intent.action.VIEW -d $url $YOUTUBE_TV 2>&1 | grep -q '^Error' && am start -a android.intent.action.VIEW -d $url")
    }

    fun choosePlayer(value: String) {
        player = value
        prefs.edit().putString("player", value).apply()
    }

    /** A Spotify track, album or playlist, found song by song on YouTube and sent as one queue SmartTube plays by itself. */
    fun playSpotify(text: String) {
        if (searching) {
            status = str(R.string.wait_search)
            return
        }
        searching = true
        status = str(R.string.reading_spotify)
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val (name, tracks) = Spotify.tracks(text, getApplication<Application>().resources)
                // The queue is fixed once sent, so shuffle mode is applied here; it also picks 50 from anywhere in a long playlist.
                if (playbackMode == null && usesSmartTube) runCatching { refreshPlaybackMode() }
                val wanted = (if (usesSmartTube && playbackMode == MODE_SHUFFLE) tracks.shuffled() else tracks).take(MAX_QUEUE)
                check(wanted.isNotEmpty()) { str(R.string.no_tracks) }
                val found = AtomicInteger()
                // A few searches at a time: each one downloads a full YouTube results page.
                val videos = wanted.chunked(SEARCH_PARALLEL).flatMap { chunk ->
                    coroutineScope {
                        chunk.map { track ->
                            async {
                                // One retry: with several searches at once YouTube now and then answers one without results.
                                val query = "${track.artists} ${track.title}"
                                (runCatching { YouTube.search(query).firstOrNull() }.getOrNull() ?: runCatching { YouTube.search(query).firstOrNull() }.getOrNull())
                                    .also { status = str(R.string.searching_youtube, found.incrementAndGet(), wanted.size) }
                            }
                        }.awaitAll()
                    }
                }.filterNotNull()
                check(videos.isNotEmpty()) { str(R.string.not_found_youtube) }
                val list = if (videos.size > 1) YouTube.queue(videos.map { it.id }) else null
                withContext(Dispatchers.Main) { playVideo(videos[0].id, videos[0], list) }
                status = when {
                    !connected -> str(R.string.waiting_tv, name)
                    list == null && videos.size > 1 -> str(R.string.queue_failed)
                    videos.size > 1 && usesSmartTube && playbackMode == MODE_REPEAT_ONE -> str(R.string.repeat_one_active, name)
                    else -> str(R.string.playing_count, name, videos.size)
                }
            }.onFailure { status = str(R.string.spotify_failed, it.message ?: it.javaClass.simpleName) }
            searching = false
        }
    }

    fun search(query: String) {
        if (query.isBlank() || searching) return
        searching = true
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { YouTube.search(query) }
                .onSuccess { searchResults = it }
                .onFailure { status = str(R.string.search_failed, it.message ?: it.javaClass.simpleName) }
            searching = false
        }
    }

    /** Blocking. Now playing, plus volume in the same round trip when asked. */
    fun refreshPlayback(withVolume: Boolean) {
        val volumeCommand = if (withVolume) "; cmd media_session volume --stream 3 --get 2>/dev/null | grep 'volume is'" else ""
        val out = client.shell("dumpsys media_session | grep -E 'package=|state=PlaybackState|metadata:'$volumeCommand")
        // SmartTube publishes no title for videos opened from a link, so fall back to what this app sent.
        nowPlaying = parseNowPlaying(out)?.let { np ->
            if (np.title.isNotEmpty()) np
            else np.copy(title = lastSent?.title ?: str(R.string.unknown_title), subtitle = lastSent?.channel.orEmpty())
        }
        Regex("volume is (\\d+) in range \\[(\\d+)\\.\\.(\\d+)]").find(out)?.let {
            volume = it.groupValues[1].toInt()
            volumeMax = it.groupValues[3].toInt()
        }
    }

    fun setVolume(value: Int) {
        volume = value
        shell("cmd media_session volume --stream 3 --set $value")
    }

    /** Blocking. */
    fun refreshPlaybackMode() {
        playbackMode = client.shell("su 0 cat $PLAYER_DATA").split(PLAYER_FIELD).getOrNull(PLAYBACK_MODE_INDEX)?.trim()?.toIntOrNull()
    }

    // SmartTube keeps this setting in memory and rewrites the file on exit, so it is stopped, edited, then reopened.
    fun setPlaybackMode(mode: Int) = viewModelScope.launch(Dispatchers.IO) {
        runCatching {
            client.shell("am force-stop $SMARTTUBE")
            val fields = client.shell("su 0 cat $PLAYER_DATA").split(PLAYER_FIELD).toMutableList()
            // A small number at the index is the only sign it is still the playback mode after a SmartTube update.
            check(fields.getOrNull(PLAYBACK_MODE_INDEX)?.trim()?.toIntOrNull() in 0..9) { str(R.string.smarttube_format) }
            fields[PLAYBACK_MODE_INDEX] = mode.toString()
            val tmp = File(getApplication<Application>().cacheDir, "video_player_data").apply { writeText(fields.joinToString(PLAYER_FIELD)) }
            client.push(tmp, "/data/local/tmp/tvremote-vpd")
            // cat into the existing file keeps its owner and SELinux label; a moved file would lose both.
            client.shell("su 0 sh -c 'cat /data/local/tmp/tvremote-vpd > $PLAYER_DATA'; rm /data/local/tmp/tvremote-vpd")
            client.shell("am start -n $SMARTTUBE_MAIN")
            playbackMode = mode
        }.onFailure { status = str(R.string.mode_change_failed, it.message) }
    }

    fun refreshBrightness() = client.readBrightness {
        brightness = it
        hasBrightness = it != null
    }

    fun setBrightness(value: Int) {
        brightness = value
        client.setBrightness(value)
    }

    /** Blocking. Degrees, as the window manager reports them. */
    fun refreshRotation() {
        val out = client.shell("dumpsys window displays | grep -m1 -o 'mRotation=ROTATION_[0-9]*'")
        rotation = Regex("ROTATION_(\\d+)").find(out)?.groupValues?.get(1)?.toInt()
    }

    // Always locked: switching back to "free" left the projector stuck at the previous rotation.
    fun setRotation(degrees: Int) {
        rotation = degrees
        shell("wm user-rotation lock ${degrees / 90}")
    }

    /** Blocking. The timer lives on the projector, so it still fires when the phone is gone. */
    fun refreshSleep() {
        // [p] keeps pgrep from matching the shell running this command.
        val numbers = client.shell("pgrep -f 'tvremote-slee[p]' > /dev/null && cat $TIMER_END; date +%s").lines().mapNotNull { it.trim().toLongOrNull() }
        sleepUntil = if (numbers.size == 2) System.currentTimeMillis() + (numbers[0] - numbers[1]) * 1000 else null
    }

    fun setSleep(minutes: Int?) = viewModelScope.launch(Dispatchers.IO) {
        runCatching {
            // -9: the waiting sh ignores TERM while its sleep child runs, so a plain pkill leaves the power-off armed.
            client.shell("pkill -9 -f 'tvremote-slee[p]'; rm -f $TIMER_END")
            if (minutes != null) {
                val seconds = minutes * 60
                client.shell("umask 022; echo \$((\$(date +%s) + $seconds)) > $TIMER_END; nohup sh -c 'sleep $seconds; $POWER_OFF' tvremote-sleep > /dev/null 2>&1 &")
            }
            refreshSleep()
        }.onFailure { status = str(R.string.timer_failed, it.message) }
    }

    fun takeScreenshot() {
        if (shooting) return
        shooting = true
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val remote = "/data/local/tmp/tvremote-shot.png"
                client.shell("screencap -p $remote")
                val local = File(getApplication<Application>().cacheDir, "shot.png")
                client.pull(remote, local)
                client.shell("rm -f $remote") // other apps on the projector can read /data/local/tmp files
                screenshot = BitmapFactory.decodeFile(local.path)?.asImageBitmap()
            }.onFailure { status = str(R.string.screenshot_failed, it.message) }
            shooting = false
        }
    }

    fun toggleFavorite(app: TvApp) {
        favorites = if (app.component in favorites) favorites - app.component else favorites + app.component
        prefs.edit().putStringSet(favoritesKey(address), favorites).apply()
    }

    fun loadApps() = viewModelScope.launch(Dispatchers.IO) {
        runCatching {
            val leanback = client.shell("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER")
            val launcher = client.shell("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER")
            // TV apps first: their LEANBACK activity is the one that opens properly on a projector.
            val components = (parseComponents(leanback) + parseComponents(launcher)).distinctBy { it.substringBefore('/') }
            apps = components.map(::cachedApp).sortedBy { it.label.lowercase() }

            // Labels and icons only change when an app is updated, so they are fetched once and then served from disk.
            val missing = components.filter { labelCache.getString(it, null) == null || !iconFile(it).exists() }
            if (missing.isNotEmpty()) {
                saveAppInfo(client.appInfo(missing))
                apps = components.map(::cachedApp).sortedBy { it.label.lowercase() }
            }
        }.onFailure { status = str(R.string.apps_failed, it.message) }
    }

    private fun iconFile(component: String) = File(iconDir, component.substringBefore('/') + ".png")

    private fun cachedApp(component: String): TvApp {
        val icon = iconFile(component).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path)?.asImageBitmap() }
        return TvApp(component, labelCache.getString(component, null) ?: guessLabel(component), icon)
    }

    private fun saveAppInfo(output: String) {
        val edit = labelCache.edit()
        output.lines().forEach { line ->
            val parts = line.trim().split('\t')
            if (parts.size != 3) return@forEach
            val (component, label, png) = parts
            runCatching { iconFile(component).writeBytes(Base64.decode(png, Base64.DEFAULT)) }
            edit.putString(component, label)
        }
        edit.apply()
    }

    private var lastCpu: Pair<Long, Long>? = null

    /** One sample: CPU from the /proc/stat delta since the last call, so call it on a steady interval. */
    fun refreshStats(withTop: Boolean) {
        // One shell per tick: on this loaded projector each extra shell costs most of a second.
        val topCommand = if (withTop) "; echo $TOP_MARKER; top -b -d 1 -n 2 -m 6 -q -o %CPU,RES,NAME -s 1" else ""
        val out = client.shell("head -1 /proc/stat; grep -E 'MemTotal|MemAvailable' /proc/meminfo; nproc$topCommand")
        val lines = out.substringBefore(TOP_MARKER).lines()
        val cpu = lines[0].trim().split(Regex("\\s+")).drop(1).map { it.toLong() }
        val total = cpu.sum()
        val idle = cpu[3] + cpu[4]
        val cpuPercent = lastCpu?.let { (t0, i0) ->
            val dt = total - t0
            if (dt > 0) (100 * (1 - (idle - i0).toDouble() / dt)).toInt() else 0
        } ?: stats?.cpuPercent ?: 0
        lastCpu = total to idle
        fun kb(key: String) = lines.first { it.startsWith(key) }.filter(Char::isDigit).toLong()
        val memTotal = kb("MemTotal") / 1024
        val memAvail = kb("MemAvailable") / 1024
        val cores = lines.lastOrNull { it.isNotBlank() }?.trim()?.toIntOrNull() ?: 1
        val top = if (withTop) parseTop(out.substringAfter(TOP_MARKER, ""), cores) else stats?.top.orEmpty()
        stats = Stats(cpuPercent, memTotal - memAvail, memTotal, top)
    }

    private fun shell(command: String) = viewModelScope.launch(Dispatchers.IO) {
        runCatching { client.shell(command) }.onFailure { status = str(R.string.status_failed, it.message) }
    }

    override fun onCleared() = client.close()
}

private val componentLine = Regex("^\\s+([\\w.]+/[\\w.$]+)\\s*$")

// Picks the playing session, else a paused one. A description looks like "Title, Subtitle, Description".
internal fun parseNowPlaying(output: String): NowPlaying? {
    val sessions = mutableListOf<Pair<Int, String>>()
    var state = 0
    output.lines().map { it.trim() }.forEach { line ->
        when {
            line.startsWith("package=") -> state = 0
            line.startsWith("state=PlaybackState") -> state = Regex("state=(\\d+)").find(line)?.groupValues?.get(1)?.toInt() ?: 0
            line.startsWith("metadata:") && "description=" in line -> {
                val description = line.substringAfter("description=")
                if (description != "null") sessions += state to description
            }
        }
    }
    val (s, description) = sessions.firstOrNull { it.first == 3 } ?: sessions.firstOrNull { it.first == 2 } ?: return null
    val parts = description.removeSuffix(", null").split(", ", limit = 2).map { if (it == "null") "" else it }
    return NowPlaying(parts[0], parts.getOrElse(1) { "" }.removeSuffix(", null").replace(Regex("\\s+"), " "), s == 3)
}

private fun parseComponents(output: String) = output.lines().mapNotNull { componentLine.find(it)?.groupValues?.get(1) }

// top prints two samples; the second one holds the real 1 s CPU deltas. %CPU is per core, so divide by core count.
internal fun parseTop(output: String, cores: Int): List<ProcessStat> =
    output.lines().filter { it.isNotBlank() }.takeLast(6).mapNotNull { line ->
        val parts = line.trim().split(Regex("\\s+"), limit = 3)
        val cpu = parts.getOrNull(0)?.toDoubleOrNull() ?: return@mapNotNull null
        ProcessStat(cpu / cores, parts.getOrElse(1) { "" }, parts.getOrElse(2) { "" })
    }.filter { it.cpuPercent > 0 }.take(5)

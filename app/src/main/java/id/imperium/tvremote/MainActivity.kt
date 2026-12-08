package id.imperium.tvremote

import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.launch
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.font.FontWeight
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    private val vm: RemoteViewModel by viewModels()
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        preferFastestRefreshRate()
        setContent {
            RemoteTheme { App(vm) }
        }
        if (savedInstanceState == null) handleShare(intent)
    }

    // Without this many 90/120 Hz phones keep an app at 60 Hz; the same resolution is kept, only the rate changes.
    private fun preferFastestRefreshRate() {
        @Suppress("DEPRECATION") val display = windowManager.defaultDisplay
        val current = display.mode
        val fastest = display.supportedModes
            .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
            .maxByOrNull { it.refreshRate } ?: return
        window.attributes = window.attributes.apply { preferredDisplayModeId = fastest.modeId }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    // "Share" from the YouTube or Spotify app sends the link as text.
    private fun handleShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        vm.tab = Tab.Play.ordinal
        if (Spotify.linkIn(text)) return vm.playSpotify(text)
        val id = YouTube.videoIdIn(text)
        if (id != null) vm.playVideo(id) else vm.search(text)
    }

    // While the app is open the phone volume keys drive the projector instead of the phone.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val volumeKey = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (!volumeKey || !vm.connected) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP) vm.key(event.action, event.keyCode, event.repeatCount)
        return true
    }

    override fun onResume() {
        super.onResume()
        // Phone Wi-Fi power saving adds 100-200 ms bursts of delay; hold a low-latency lock only while visible.
        val wifi = applicationContext.getSystemService(WifiManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wifiLock = wifi.createWifiLock(mode, "tvremote").apply { acquire() }
        vm.reconnectIfNeeded()
    }

    override fun onPause() {
        wifiLock?.release()
        wifiLock = null
        super.onPause()
    }
}

private enum class Tab(val label: String, val icon: ImageVector) {
    Remote("Remote", Icons.Filled.SettingsRemote),
    Play("Putar", Icons.Filled.MusicNote),
    Apps("Apps", Icons.Filled.Apps),
    System("Sistem", Icons.Filled.Memory),
}

@Composable
private fun App(vm: RemoteViewModel) {
    var showConnect by remember { mutableStateOf(false) }
    val pager = rememberPagerState(initialPage = vm.tab) { Tab.entries.size }
    val scope = rememberCoroutineScope()
    // vm.tab is also set from outside (a shared link opens Putar), so the pager follows it, and a swipe writes it back.
    LaunchedEffect(vm.tab) { if (pager.currentPage != vm.tab) pager.animateScrollToPage(vm.tab) }
    LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.collect { vm.tab = it } }

    Scaffold(
        containerColor = Background,
        topBar = { StatusBar(vm) { showConnect = true } },
        bottomBar = { PillNavBar(pager.targetPage) { i -> scope.launch { pager.animateScrollToPage(i) } } },
    ) { padding ->
        // Sliders and the touchpad consume their own horizontal drags, so they still work inside the pager.
        HorizontalPager(pager, Modifier.padding(padding).fillMaxSize()) { page ->
            when (Tab.entries[page]) {
                Tab.Remote -> RemoteTab(vm)
                Tab.Play -> PlayTab(vm)
                Tab.Apps -> AppsTab(vm)
                Tab.System -> PerformanceTab(vm)
            }
        }
    }

    if (showConnect) ConnectDialog(vm) { showConnect = false }
}

@Composable
private fun StatusBar(vm: RemoteViewModel, onConnectClick: () -> Unit) {
    val dot = when {
        vm.connected -> Good
        vm.busy -> Accent
        else -> Danger
    }
    Row(
        Modifier.fillMaxWidth().background(Background).padding(top = 36.dp, start = 20.dp, end = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("Proyektor Imperium", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            Text(vm.status, color = TextDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        vm.latency?.takeIf { vm.connected }?.let {
            Text(
                "$it ms", color = TextDim, fontSize = 12.sp,
                modifier = Modifier.clip(CircleShape).background(Surface).padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
        IconButton(onClick = onConnectClick) { Icon(Icons.Filled.Link, contentDescription = "Koneksi", tint = TextDim) }
    }
}

/** Floating capsule: the current tab widens into an amber pill with its label, the others stay icon-only. */
@Composable
private fun PillNavBar(selected: Int, onSelect: (Int) -> Unit) {
    Row(
        Modifier
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(32.dp))
            .background(Surface)
            .padding(6.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Tab.entries.forEachIndexed { i, t ->
            val active = i == selected
            val pill by animateColorAsState(if (active) Accent else Color.Transparent, label = "pill")
            Row(
                Modifier
                    .clip(RoundedCornerShape(26.dp))
                    .background(pill)
                    .selectable(selected = active, role = Role.Tab) { onSelect(i) }
                    .animateContentSize()
                    .height(48.dp)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(t.icon, contentDescription = if (active) null else t.label, tint = if (active) OnAccent else TextDim, modifier = Modifier.size(22.dp))
                if (active) {
                    Spacer(Modifier.width(8.dp))
                    Text(t.label, color = OnAccent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
    }
}

private const val DEFAULT_ADB_PORT = "5555"

internal fun isIPv4(text: String): Boolean {
    val parts = text.split('.')
    return parts.size == 4 && parts.all { it.length in 1..3 && it.toIntOrNull() in 0..255 }
}

@Composable
private fun ConnectDialog(vm: RemoteViewModel, onDismiss: () -> Unit) {
    var host by remember { mutableStateOf(vm.address.substringBefore(':')) }
    var port by remember { mutableStateOf(vm.address.substringAfter(':', "")) }
    val portFocus = remember { FocusRequester() }
    val hostValid = isIPv4(host)
    val portValid = port.isEmpty() || port.toIntOrNull() in 1..65535
    val canConnect = !vm.busy && hostValid && portValid
    val submit = { vm.connect("$host:${port.ifEmpty { DEFAULT_ADB_PORT }}"); onDismiss() }
    val dot = when {
        vm.connected -> Good
        vm.busy -> Accent
        else -> Danger
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Surface,
        shape = RoundedCornerShape(24.dp),
        title = { Text("Koneksi proyektor", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Alamat ADB proyektor di Wi-Fi rumah.", color = TextDim, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = host,
                        onValueChange = { next ->
                            // A pasted "ip:port" fills both fields; otherwise only digits and dots get in.
                            val pastedPort = next.substringAfter(':', "").filter { it.isDigit() }.take(5)
                            if (next.contains(':')) {
                                port = pastedPort
                                portFocus.requestFocus()
                            }
                            host = next.substringBefore(':').filter { it.isDigit() || it == '.' }.take(15)
                        },
                        label = { Text("IP") },
                        placeholder = { Text("192.168.1.250") },
                        singleLine = true,
                        isError = host.isNotEmpty() && !hostValid,
                        supportingText = { if (host.isNotEmpty() && !hostValid) Text("Contoh: 192.168.1.250") },
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                        modifier = Modifier.weight(1.8f),
                    )
                    OutlinedTextField(
                        value = port,
                        onValueChange = { next -> if (next.length <= 5 && next.all { it.isDigit() }) port = next },
                        label = { Text("Port") },
                        placeholder = { Text("5555") },
                        singleLine = true,
                        isError = !portValid,
                        supportingText = { if (!portValid) Text("1 - 65535") },
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { if (canConnect) submit() }),
                        modifier = Modifier.weight(1f).focusRequester(portFocus),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
                    Spacer(Modifier.width(8.dp))
                    Text(vm.status, color = TextDim, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { submit() },
                enabled = canConnect,
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = OnAccent),
            ) { Text("Hubungkan", fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Tutup", color = TextDim) } },
    )
}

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
import androidx.compose.material3.NavigationBarItemDefaults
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
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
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
        bottomBar = {
            NavigationBar(containerColor = Surface, tonalElevation = 0.dp) {
                Tab.entries.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = pager.targetPage == i,
                        onClick = { scope.launch { pager.animateScrollToPage(i) } },
                        icon = { Icon(t.icon, contentDescription = t.label) },
                        label = { Text(t.label, fontWeight = if (pager.targetPage == i) FontWeight.SemiBold else FontWeight.Normal) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = OnAccent,
                            selectedTextColor = Accent,
                            indicatorColor = Accent,
                            unselectedIconColor = TextDim,
                            unselectedTextColor = TextDim,
                        ),
                    )
                }
            }
        },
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

@Composable
private fun ConnectDialog(vm: RemoteViewModel, onDismiss: () -> Unit) {
    var address by remember { mutableStateOf(vm.address) }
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
                Text("Alamat ADB proyektor di Wi-Fi rumah, dalam format IP:port.", color = TextDim, fontSize = 14.sp)
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it.trim() },
                    placeholder = { Text("192.168.1.250:13111") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { vm.connect(address); onDismiss() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
                    Spacer(Modifier.width(8.dp))
                    Text(vm.status, color = TextDim, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { vm.connect(address); onDismiss() },
                enabled = !vm.busy && address.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = OnAccent),
            ) { Text("Hubungkan", fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Tutup", color = TextDim) } },
    )
}

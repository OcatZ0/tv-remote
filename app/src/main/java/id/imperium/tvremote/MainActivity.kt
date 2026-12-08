package id.imperium.tvremote

import androidx.annotation.StringRes
import androidx.compose.ui.res.stringResource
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Tv
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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

private enum class Tab(@StringRes val label: Int, val icon: ImageVector) {
    Remote(R.string.tab_remote, Icons.Filled.SettingsRemote),
    Play(R.string.tab_play, Icons.Filled.MusicNote),
    Apps(R.string.tab_apps, Icons.Filled.Apps),
    System(R.string.tab_system, Icons.Filled.Memory),
}

@Composable
private fun App(vm: RemoteViewModel) {
    var showList by remember { mutableStateOf(false) }
    // null = closed, NEW_TV = adding; a first launch has nothing to connect to, so it opens on "add".
    var editing by remember { mutableStateOf<SavedTv?>(if (vm.tvs.isEmpty()) NEW_TV else null) }
    val pager = rememberPagerState(initialPage = vm.tab) { Tab.entries.size }
    val scope = rememberCoroutineScope()
    // vm.tab is also set from outside (a shared link opens Putar), so the pager follows it, and a swipe writes it back.
    LaunchedEffect(vm.tab) { if (pager.currentPage != vm.tab) pager.animateScrollToPage(vm.tab) }
    LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.collect { vm.tab = it } }

    Scaffold(
        containerColor = Background,
        topBar = { StatusBar(vm) { showList = true } },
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

    if (showList) TvListDialog(
        vm,
        onEdit = { showList = false; editing = it },
        onDismiss = { showList = false },
    )
    editing?.let { tv -> TvEditDialog(vm, tv.takeIf { it !== NEW_TV }) { editing = null } }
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
            Text(vm.activeTv?.name ?: stringResource(R.string.app_name), color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            Text(vm.status, color = TextDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        vm.latency?.takeIf { vm.connected }?.let {
            Text(
                "$it ms", color = TextDim, fontSize = 12.sp,
                modifier = Modifier.clip(CircleShape).background(Surface).padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
        IconButton(onClick = onConnectClick) { Icon(Icons.Filled.Tv, contentDescription = stringResource(R.string.tv_list), tint = TextDim) }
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
                Icon(t.icon, contentDescription = if (active) null else stringResource(t.label), tint = if (active) OnAccent else TextDim, modifier = Modifier.size(22.dp))
                if (active) {
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(t.label), color = OnAccent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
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

private val NEW_TV = SavedTv("", "")

@Composable
private fun TvListDialog(vm: RemoteViewModel, onEdit: (SavedTv) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Surface,
        shape = RoundedCornerShape(24.dp),
        title = { Text(stringResource(R.string.saved_tvs), fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                if (vm.tvs.isEmpty()) Text(stringResource(R.string.no_tvs), color = TextDim, fontSize = 14.sp)
                vm.tvs.forEach { tv ->
                    val active = tv.address == vm.address
                    val dot = when {
                        !active -> SurfaceHigh
                        vm.connected -> Good
                        vm.busy -> Accent
                        else -> Danger
                    }
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(if (active) SurfaceHigh else Color.Transparent)
                            .clickable(enabled = !vm.busy) { vm.connect(tv.address); onDismiss() }
                            .padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(tv.name, color = Color.White, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(tv.address, color = TextDim, fontSize = 12.sp)
                        }
                        IconButton(onClick = { onEdit(tv) }) { Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.edit_tv_named, tv.name), tint = TextDim) }
                    }
                }
                Text(vm.status, color = TextDim, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            Button(
                onClick = { onEdit(NEW_TV) },
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = OnAccent),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.add_tv), fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close), color = TextDim) } },
    )
}

/** Adds a TV when [tv] is null, otherwise edits or deletes it. Saving also connects. */
@Composable
private fun TvEditDialog(vm: RemoteViewModel, tv: SavedTv?, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(tv?.name.orEmpty()) }
    var host by remember { mutableStateOf(tv?.address?.substringBefore(':').orEmpty()) }
    var port by remember { mutableStateOf(tv?.address?.substringAfter(':', "").orEmpty()) }
    val portFocus = remember { FocusRequester() }
    val hostValid = isIPv4(host)
    val portValid = port.isEmpty() || port.toIntOrNull() in 1..65535
    var pairing by remember { mutableStateOf(false) }
    var pairingPort by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    // Wireless debugging has no default port, so both ports must be typed from the TV screen.
    val pairingValid = !pairing || (port.isNotEmpty() && pairingPort.toIntOrNull() in 1..65535 && code.length == 6)
    val canSave = !vm.busy && hostValid && portValid && pairingValid
    val submit = {
        val saved = SavedTv(name.trim().ifEmpty { host }, "$host:${port.ifEmpty { DEFAULT_ADB_PORT }}")
        if (pairing) vm.pairAndSave(tv, saved, pairingPort.toInt(), code) else vm.saveTv(tv, saved)
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Surface,
        shape = RoundedCornerShape(24.dp),
        title = { Text(if (tv == null) stringResource(R.string.add_tv) else stringResource(R.string.edit_tv), fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.adb_hint), color = TextDim, fontSize = 14.sp)
                var guide by remember { mutableStateOf(false) }
                Text(
                    stringResource(R.string.adb_guide_title), color = Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable { guide = !guide },
                )
                if (guide) Text(stringResource(R.string.adb_guide), color = TextDim, fontSize = 13.sp)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(40) },
                    label = { Text(stringResource(R.string.name)) },
                    placeholder = { Text(stringResource(R.string.name_placeholder)) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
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
                        placeholder = { Text("192.168.1.x") },
                        singleLine = true,
                        isError = host.isNotEmpty() && !hostValid,
                        supportingText = { if (host.isNotEmpty() && !hostValid) Text(stringResource(R.string.ip_example)) },
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                        modifier = Modifier.weight(1.8f),
                    )
                    OutlinedTextField(
                        value = port,
                        onValueChange = { next -> if (next.length <= 5 && next.all { it.isDigit() }) port = next },
                        label = { Text("Port") },
                        placeholder = { Text(DEFAULT_ADB_PORT) },
                        singleLine = true,
                        isError = !portValid,
                        supportingText = { if (!portValid) Text("1 - 65535") },
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { if (canSave) submit() }),
                        modifier = Modifier.weight(1f).focusRequester(portFocus),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { pairing = !pairing }) {
                    Text(stringResource(R.string.use_pairing), fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Switch(checked = pairing, onCheckedChange = { pairing = it })
                }
                if (pairing) {
                    Text(stringResource(R.string.pairing_hint), color = TextDim, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = pairingPort,
                            onValueChange = { next -> if (next.length <= 5 && next.all { it.isDigit() }) pairingPort = next },
                            label = { Text(stringResource(R.string.pairing_port)) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = code,
                            onValueChange = { next -> if (next.length <= 6 && next.all { it.isDigit() }) code = next },
                            label = { Text(stringResource(R.string.pairing_code)) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                if (tv != null) TextButton(onClick = { vm.deleteTv(tv); onDismiss() }) {
                    Icon(Icons.Filled.Delete, contentDescription = null, tint = Danger, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.delete_tv), color = Danger)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { submit() },
                enabled = canSave,
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = OnAccent),
            ) {
                Icon(Icons.Filled.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(if (pairing) R.string.pair_and_connect else R.string.save_connect), fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = TextDim) } },
    )
}

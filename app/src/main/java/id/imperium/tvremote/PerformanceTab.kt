package id.imperium.tvremote

import androidx.compose.ui.res.stringResource
import android.content.Intent
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.net.Uri
import android.widget.Toast
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONObject
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.ContentScale
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun PerformanceTab(vm: RemoteViewModel) {
    // Polls only while this tab is on screen and the app is visible; a composition alone keeps running in the background.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(vm.connected) {
        if (!vm.connected) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            vm.refreshBrightness()
            withContext(Dispatchers.IO) { runCatching { vm.refreshSleep() }; runCatching { vm.refreshRotation() } }
            var tick = 0
            while (true) {
                withContext(Dispatchers.IO) { runCatching { vm.refreshStats(withTop = tick % 3 == 0) } }
                tick++
                delay(2000)
            }
        }
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!vm.connected) Text(stringResource(R.string.connect_first), color = TextDim)
        else SystemCards(vm)
        UpdateCard()
    }
}

@Composable
private fun SystemCards(vm: RemoteViewModel) {
    val s = vm.stats
    if (vm.hasBrightness) BrightnessCard(vm)
    SleepCard(vm)
    RotationCard(vm)
    PlayerCard(vm)
    ScreenshotCard(vm)
    if (s == null) {
        Text(stringResource(R.string.reading_data), color = TextDim)
        return
    }
    Meter("CPU", "${s.cpuPercent}%", s.cpuPercent / 100f)
    // Android keeps RAM nearly full on purpose (cached apps), so a high value here is not a warning.
    Meter("RAM", "${s.memUsedMb} / ${s.memTotalMb} MB", s.memUsedMb.toFloat() / s.memTotalMb.coerceAtLeast(1), TextDim)

    Card {
        Text(stringResource(R.string.top_processes), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        if (s.top.isEmpty()) Text(stringResource(R.string.loading), color = TextDim, fontSize = 13.sp)
        s.top.forEach { p ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text(p.name, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                Text(p.memory, color = TextDim, fontSize = 13.sp)
                Spacer(Modifier.width(16.dp))
                Text("%.1f%%".format(p.cpuPercent), color = Good, fontSize = 14.sp)
            }
        }
    }
    Text(stringResource(R.string.refresh_hint), color = TextDim, fontSize = 12.sp)
}

private const val LATEST_RELEASE = "https://api.github.com/repos/OcatZ0/tv-remote/releases/latest"

private class Release(val version: String, val url: String)

/** Blocking. The APK asset link, or the release page when a release has no APK. */
private fun latestRelease(): Release {
    val o = JSONObject(YouTube.download(LATEST_RELEASE).toString(Charsets.UTF_8))
    val assets = o.getJSONArray("assets")
    val apk = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.optString("name").endsWith(".apk") }
    return Release(o.getString("tag_name").removePrefix("v"), apk?.optString("browser_download_url") ?: o.getString("html_url"))
}

internal fun isNewer(latest: String, current: String): Boolean {
    val a = latest.split('.').map { it.toIntOrNull() ?: 0 }
    val b = current.split('.').map { it.toIntOrNull() ?: 0 }
    for (i in 0 until maxOf(a.size, b.size)) {
        val diff = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
        if (diff != 0) return diff > 0
    }
    return false
}

// Only checks when asked and only offers the download; installing stays the user's choice.
@Composable
private fun UpdateCard() {
    val context = LocalContext.current
    val current = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0" }
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var newer by remember { mutableStateOf<Release?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.app_version), color = TextDim, fontSize = 14.sp)
                Text(current, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
            if (checking) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Chip(stringResource(R.string.check_update)) {
                checking = true
                message = null
                scope.launch {
                    withContext(Dispatchers.IO) { runCatching { latestRelease() } }
                        .onSuccess { release ->
                            newer = release.takeIf { isNewer(it.version, current) }
                            if (newer == null) message = context.getString(R.string.up_to_date)
                        }
                        .onFailure { message = context.getString(R.string.update_failed) }
                    checking = false
                }
            }
        }
        newer?.let { release ->
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.version_available, release.version), color = Accent, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Chip(stringResource(R.string.download)) {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.url)))
                    } catch (e: android.content.ActivityNotFoundException) {
                        Toast.makeText(context, R.string.no_browser, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        message?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, color = TextDim, fontSize = 13.sp)
        }
    }
}

@Composable
private fun Meter(label: String, value: String, fraction: Float, fixedColor: Color? = null) {
    val color = fixedColor ?: when {
        fraction > 0.85f -> Danger
        fraction > 0.6f -> Accent
        else -> Good
    }
    Card {
        Row {
            Text(label, color = TextDim, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text(value, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(10.dp))
        LinearProgressIndicator(
            progress = { fraction.coerceIn(0f, 1f) },
            color = color,
            trackColor = SurfaceHigh,
            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
        )
    }
}

@Composable
private fun BrightnessCard(vm: RemoteViewModel) {
    var dragging by remember { mutableStateOf(false) }
    var value by remember { mutableFloatStateOf(0f) }
    var typing by remember { mutableStateOf(false) }
    val shown = if (dragging) value else (vm.brightness ?: 0).toFloat()
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.brightness), color = TextDim, fontSize = 14.sp, modifier = Modifier.weight(1f))
            EditableNumber(if (vm.brightness == null) "-" else shown.toInt().toString(), vm.brightness != null) { typing = true }
        }
        // Sent while dragging: the socket write is instant, so the lamp follows the finger.
        Slider(
            value = shown,
            onValueChange = {
                if (it.toInt() != shown.toInt()) vm.setBrightness(it.toInt())
                dragging = true
                value = it
            },
            onValueChangeFinished = { dragging = false },
            valueRange = 0f..100f,
            enabled = vm.brightness != null,
            colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent),
        )
    }
    if (typing) NumberInput(stringResource(R.string.brightness), shown.toInt(), 100, onDismiss = { typing = false }) { vm.setBrightness(it); typing = false }
}

/** A slider's value that opens [NumberInput] when tapped. */
@Composable
fun EditableNumber(text: String, enabled: Boolean, onClick: () -> Unit) = Text(
    text, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold,
    modifier = Modifier
        .clip(RoundedCornerShape(8.dp))
        .clickable(enabled = enabled, onClickLabel = stringResource(R.string.type_value), onClick = onClick)
        .background(SurfaceHigh)
        .padding(horizontal = 10.dp, vertical = 2.dp),
)

@Composable
fun NumberInput(title: String, current: Int, max: Int, onDismiss: () -> Unit, onSet: (Int) -> Unit) {
    var text by remember { mutableStateOf(TextFieldValue(current.toString(), TextRange(0, current.toString().length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    // Out-of-range input snaps to the nearest end instead of being rejected.
    val submit = { text.text.toIntOrNull()?.let { onSet(it.coerceIn(0, max)) } ?: onDismiss() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { next -> if (next.text.length <= 4 && next.text.all { it.isDigit() || it == '-' }) text = next },
                singleLine = true,
                supportingText = { Text(stringResource(R.string.range_hint, max)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.focusRequester(focus),
            )
        },
        confirmButton = { TextButton(onClick = { submit() }) { Text(stringResource(R.string.set), color = Accent) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = TextDim) } },
    )
}

@Composable
private fun SleepCard(vm: RemoteViewModel) {
    Card {
        Text(stringResource(R.string.sleep_timer), color = TextDim, fontSize = 14.sp)
        Spacer(Modifier.height(6.dp))
        val until = vm.sleepUntil
        Text(
            if (until == null) stringResource(R.string.timer_off)
            else stringResource(R.string.tv_off_at, SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(until))),
            color = if (until == null) Color.White else Accent, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(15, 30, 60, 90).forEach { minutes -> Chip(stringResource(R.string.minutes_short, minutes)) { vm.setSleep(minutes) } }
            if (until != null) Chip(stringResource(R.string.cancel), Danger) { vm.setSleep(null) }
        }
    }
}

// 90 and 270 only turn the picture sideways on this landscape-only projector, so they are left out.
private val ROTATIONS = listOf(0 to R.string.rotation_normal, 180 to R.string.rotation_flipped)

@Composable
private fun RotationCard(vm: RemoteViewModel) {
    Card {
        Text(stringResource(R.string.screen_rotation), color = TextDim, fontSize = 14.sp)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ROTATIONS.forEach { (degrees, label) ->
                val selected = vm.rotation == degrees
                Chip(stringResource(label), if (selected) Accent else SurfaceHigh, if (selected) OnAccent else Color.White) { vm.setRotation(degrees) }
            }
        }
    }
}

private val PLAYERS = listOf(PLAYER_SMARTTUBE to "SmartTube", PLAYER_YOUTUBE to "YouTube")

@Composable
private fun PlayerCard(vm: RemoteViewModel) {
    Card {
        Text(stringResource(R.string.video_player), color = TextDim, fontSize = 14.sp)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PLAYERS.forEach { (value, label) ->
                val selected = vm.player == value
                Chip(label, if (selected) Accent else SurfaceHigh, if (selected) OnAccent else Color.White) { vm.choosePlayer(value) }
            }
        }
        if (vm.player == PLAYER_SMARTTUBE && vm.hasSmartTube == false) {
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.smarttube_missing), color = TextDim, fontSize = 12.sp)
        }
    }
}

@Composable
private fun ScreenshotCard(vm: RemoteViewModel) {
    var enlarged by remember { mutableStateOf(false) }
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.tv_screen), color = TextDim, fontSize = 14.sp, modifier = Modifier.weight(1f))
            if (vm.shooting) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Chip(stringResource(R.string.capture)) { vm.takeScreenshot() }
        }
        vm.screenshot?.let {
            Spacer(Modifier.height(10.dp))
            Image(
                it, contentDescription = stringResource(R.string.tv_screen), contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = stringResource(R.string.enlarge)) { enlarged = true },
            )
        }
    }
    val shot = vm.screenshot
    if (enlarged && shot != null) {
        Dialog(onDismissRequest = { enlarged = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.85f))
                    .clickable(onClickLabel = stringResource(R.string.close)) { enlarged = false },
                contentAlignment = Alignment.Center,
            ) {
                // Taps on the picture itself are swallowed so only the backdrop closes it.
                Image(
                    shot, contentDescription = stringResource(R.string.tv_screen), contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().padding(12.dp).clip(RoundedCornerShape(10.dp)).pointerInput(Unit) { detectTapGestures { } },
                )
            }
        }
    }
}

@Composable
private fun Chip(label: String, color: Color = SurfaceHigh, textColor: Color = Color.White, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(12.dp)).background(color).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    ) { Text(label, color = textColor, fontSize = 13.sp) }
}

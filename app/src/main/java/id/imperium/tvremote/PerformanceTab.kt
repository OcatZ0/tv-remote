package id.imperium.tvremote

import androidx.compose.ui.text.font.FontWeight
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
            withContext(Dispatchers.IO) { runCatching { vm.refreshSleep() } }
            var tick = 0
            while (true) {
                withContext(Dispatchers.IO) { runCatching { vm.refreshStats(withTop = tick % 3 == 0) } }
                tick++
                delay(2000)
            }
        }
    }
    val s = vm.stats

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!vm.connected) {
            Text("Hubungkan dulu ke proyektor.", color = TextDim)
            return@Column
        }
        BrightnessCard(vm)
        SleepCard(vm)
        ScreenshotCard(vm)
        if (s == null) {
            Text("Membaca data...", color = TextDim)
            return@Column
        }
        Meter("CPU", "${s.cpuPercent}%", s.cpuPercent / 100f)
        // Android keeps RAM nearly full on purpose (cached apps), so a high value here is not a warning.
        Meter("RAM", "${s.memUsedMb} / ${s.memTotalMb} MB", s.memUsedMb.toFloat() / s.memTotalMb.coerceAtLeast(1), TextDim)

        Card {
            Text("Proses paling berat", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            if (s.top.isEmpty()) Text("Memuat...", color = TextDim, fontSize = 13.sp)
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
        Text("Diperbarui tiap 2 detik, daftar proses tiap 6 detik.", color = TextDim, fontSize = 12.sp)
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
    val shown = if (dragging) value else (vm.brightness ?: 0).toFloat()
    Card {
        Row {
            Text("Brightness lampu", color = TextDim, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text(if (vm.brightness == null) "-" else shown.toInt().toString(), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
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
}

@Composable
private fun SleepCard(vm: RemoteViewModel) {
    Card {
        Text("Sleep timer", color = TextDim, fontSize = 14.sp)
        Spacer(Modifier.height(6.dp))
        val until = vm.sleepUntil
        Text(
            if (until == null) "Tidak aktif"
            else "Proyektor mati jam " + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(until)),
            color = if (until == null) Color.White else Accent, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(15, 30, 60, 90).forEach { minutes -> Chip("$minutes m") { vm.setSleep(minutes) } }
            if (until != null) Chip("Batal", Danger) { vm.setSleep(null) }
        }
    }
}

@Composable
private fun ScreenshotCard(vm: RemoteViewModel) {
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Layar proyektor", color = TextDim, fontSize = 14.sp, modifier = Modifier.weight(1f))
            if (vm.shooting) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Chip("Ambil") { vm.takeScreenshot() }
        }
        vm.screenshot?.let {
            Spacer(Modifier.height(10.dp))
            Image(it, contentDescription = "Layar proyektor", contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)))
        }
    }
}

@Composable
private fun Chip(label: String, color: Color = SurfaceHigh, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(12.dp)).background(color).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    ) { Text(label, color = Color.White, fontSize = 13.sp) }
}

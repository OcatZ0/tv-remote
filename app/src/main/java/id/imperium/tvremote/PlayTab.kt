package id.imperium.tvremote

import androidx.compose.ui.res.stringResource
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import android.view.KeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// SmartTube PlayerData.mPlaybackMode values.
private val PLAYBACK_MODES = listOf(
    Triple(3, R.string.mode_repeat_one, Icons.Filled.RepeatOne),
    Triple(2, R.string.mode_continuous, Icons.Filled.Repeat),
    Triple(4, R.string.mode_shuffle, Icons.Filled.Shuffle),
)

@Composable
fun PlayTab(vm: RemoteViewModel) {
    // Polls only while this tab is on screen and the app is visible; a composition alone keeps running in the background.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(vm.connected) {
        if (!vm.connected) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (vm.usesSmartTube) withContext(Dispatchers.IO) { runCatching { vm.refreshPlaybackMode() } }
            var tick = 0
            while (true) {
                // Volume only changes through this app or the physical remote, so it is read less often.
                withContext(Dispatchers.IO) { runCatching { vm.refreshPlayback(withVolume = tick % 5 == 0) } }
                tick++
                delay(2000)
            }
        }
    }
    var query by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { NowPlayingCard(vm) }
        item { VolumeCard(vm) }
        // The mode lives in SmartTube's private files, which only root can edit.
        if (vm.usesSmartTube && vm.hasRoot) item { ModeCard(vm) }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.search_placeholder)) },
                singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = { if (vm.searching) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { vm.search(query); focus.clearFocus() }),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        items(vm.searchResults, key = { it.id }) { video ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Surface)
                    .clickable { vm.playVideo(video.id, video) }
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val thumb by produceState<ImageBitmap?>(null, video.id) { value = withContext(Dispatchers.IO) { YouTube.thumbnail(video.id) } }
                Box(Modifier.width(120.dp).height(68.dp).clip(RoundedCornerShape(10.dp)).background(SurfaceHigh)) {
                    thumb?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                    if (video.duration.isNotEmpty()) {
                        Text(
                            video.duration, color = Color.White, fontSize = 11.sp,
                            modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).background(Color.Black.copy(alpha = 0.7f)).padding(horizontal = 4.dp),
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(video.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(video.channel, color = TextDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun NowPlayingCard(vm: RemoteViewModel) {
    val np = vm.nowPlaying
    // The media session carries no video id, so the thumbnail only shows when the title matches the video this app sent.
    val video = vm.lastSent?.takeIf { np != null && it.title == np.title }
    val thumb by produceState<ImageBitmap?>(null, video?.id) {
        value = video?.let { withContext(Dispatchers.IO) { YouTube.thumbnail(it.id) } }
    }
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Surface)) {
        thumb?.let {
            Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize().blur(28.dp))
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Background.copy(alpha = 0.55f), Background.copy(alpha = 0.92f)))))
        }
        Column(Modifier.padding(20.dp)) {
            Text(
                when {
                    np == null -> stringResource(R.string.nothing_playing)
                    np.playing -> stringResource(R.string.now_playing)
                    else -> stringResource(R.string.paused)
                },
                color = if (np?.playing == true) Accent else TextDim, fontSize = 13.sp, fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(10.dp))
            if (np == null) {
                Text(stringResource(R.string.play_hint), color = Color.White, fontSize = 16.sp)
            } else {
                thumb?.let {
                    Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp)))
                    Spacer(Modifier.height(14.dp))
                }
                Text(np.title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, lineHeight = 26.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (np.subtitle.isNotEmpty()) Text(np.subtitle, color = TextDim, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                MediaButton(Icons.Filled.SkipPrevious, stringResource(R.string.previous)) { vm.tap(KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
                MediaButton(if (np?.playing == true) Icons.Filled.Pause else Icons.Filled.PlayArrow, stringResource(R.string.play_pause), big = true) { vm.tap(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
                MediaButton(Icons.Filled.SkipNext, stringResource(R.string.next)) { vm.tap(KeyEvent.KEYCODE_MEDIA_NEXT) }
            }
        }
    }
}

@Composable
private fun VolumeCard(vm: RemoteViewModel) {
    // Local slider value while dragging; the projector is set once on release.
    var dragging by remember { mutableStateOf(false) }
    var value by remember { mutableFloatStateOf(0f) }
    var typing by remember { mutableStateOf(false) }
    val shown = if (dragging) value else (vm.volume ?: 0).toFloat()
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null, tint = TextDim)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.volume), color = TextDim, fontSize = 14.sp, modifier = Modifier.weight(1f))
            EditableNumber(if (vm.volume == null) "-" else shown.toInt().toString(), vm.volume != null) { typing = true }
        }
        Slider(
            value = shown,
            onValueChange = { dragging = true; value = it },
            onValueChangeFinished = { dragging = false; vm.setVolume(value.toInt()) },
            valueRange = 0f..vm.volumeMax.toFloat(),
            enabled = vm.volume != null,
            colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent),
        )
        Text(stringResource(R.string.volume_keys_hint), color = TextDim, fontSize = 12.sp)
    }
    if (typing) NumberInput(stringResource(R.string.volume), shown.toInt(), vm.volumeMax, onDismiss = { typing = false }) { vm.setVolume(it); typing = false }
}

@Composable
private fun ModeCard(vm: RemoteViewModel) {
    Card {
        Text(stringResource(R.string.smarttube_mode), color = TextDim, fontSize = 14.sp)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PLAYBACK_MODES.forEach { (mode, label, icon) ->
                val selected = vm.playbackMode == mode
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) Accent else SurfaceHigh)
                        .clickable(enabled = !selected && vm.connected) { vm.setPlaybackMode(mode) }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val content = if (selected) OnAccent else Color.White
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.height(4.dp))
                        Text(stringResource(label), color = content, fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.mode_change_hint), color = TextDim, fontSize = 12.sp)
    }
}

@Composable
private fun MediaButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, big: Boolean = false, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(if (big) 64.dp else 52.dp).clip(RoundedCornerShape(50)).background(if (big) Accent else SurfaceHigh),
    ) { Icon(icon, contentDescription = label, tint = if (big) OnAccent else Color.White, modifier = Modifier.size(if (big) 34.dp else 28.dp)) }
}

@Composable
fun Card(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Surface).padding(16.dp)) { content() }
}

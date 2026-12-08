package id.imperium.tvremote

import androidx.compose.ui.res.stringResource
import android.view.View
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CoroutineScope
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.KeyboardReturn
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteTab(vm: RemoteViewModel) {
    var keyboard by remember { mutableStateOf(false) }
    var confirmPower by remember { mutableStateOf(false) }
    var touchpad by remember { mutableStateOf(false) }
    // Short phones get smaller keys so the pad in the middle keeps a usable size.
    val compact = LocalConfiguration.current.screenHeightDp < COMPACT_HEIGHT_DP
    val keySize = if (compact) 60.dp else 72.dp
    val rowGap = if (compact) 10.dp else 14.dp

    Column(
        Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            ActionButton(Icons.Filled.PowerSettingsNew, stringResource(R.string.power), tint = Danger) { confirmPower = true }
            ActionButton(Icons.Filled.Keyboard, stringResource(R.string.keyboard), highlighted = keyboard) { keyboard = !keyboard }
            ActionButton(Icons.Filled.TouchApp, stringResource(R.string.touchpad), highlighted = touchpad) { touchpad = !touchpad }
            if (vm.hasPictureSettings) ActionButton(Icons.Filled.Tune, stringResource(R.string.picture)) { vm.openPictureSettings() }
        }


        // Takes whatever height the key rows leave, so short screens shrink the pad instead of overlapping the keys.
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
            if (touchpad) Touchpad(vm) else DPad(vm, minOf(DPAD_SIZE, maxWidth, maxHeight))
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            RemoteKey(vm, KeyEvent.KEYCODE_BACK, Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back), size = keySize)
            RemoteKey(vm, KeyEvent.KEYCODE_HOME, Icons.Filled.Home, stringResource(R.string.home), size = keySize)
            RemoteKey(vm, KeyEvent.KEYCODE_VOLUME_MUTE, Icons.AutoMirrored.Filled.VolumeOff, stringResource(R.string.mute), size = keySize)
        }
        Spacer(Modifier.height(rowGap))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            RemoteKey(vm, KeyEvent.KEYCODE_MEDIA_REWIND, Icons.Filled.FastRewind, stringResource(R.string.rewind), size = keySize)
            RemoteKey(vm, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, Icons.Filled.PlayArrow, stringResource(R.string.play_pause), size = keySize)
            RemoteKey(vm, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, Icons.Filled.FastForward, stringResource(R.string.fast_forward), size = keySize)
        }
        Spacer(Modifier.height(rowGap))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            RemoteKey(vm, KeyEvent.KEYCODE_VOLUME_DOWN, Icons.AutoMirrored.Filled.VolumeDown, stringResource(R.string.volume_down), Modifier.weight(1f), RoundedCornerShape(20.dp), keySize)
            RemoteKey(vm, KeyEvent.KEYCODE_VOLUME_UP, Icons.AutoMirrored.Filled.VolumeUp, stringResource(R.string.volume_up), Modifier.weight(1f), RoundedCornerShape(20.dp), keySize)
        }
    }

    if (keyboard) {
        ModalBottomSheet(onDismissRequest = { keyboard = false }, containerColor = Surface) {
            KeyboardPanel(vm)
        }
    }

    if (confirmPower) {
        AlertDialog(
            onDismissRequest = { confirmPower = false },
            title = { Text(stringResource(R.string.power)) },
            text = { Text(stringResource(R.string.power_hint)) },
            confirmButton = {
                TextButton(onClick = { vm.powerOff(); confirmPower = false }) { Text(stringResource(R.string.power_off), color = Danger) }
            },
            dismissButton = {
                TextButton(onClick = { vm.tap(KeyEvent.KEYCODE_POWER); confirmPower = false }) { Text(stringResource(R.string.sleep)) }
            },
        )
    }
}

// Ring from this fraction of the radius outwards; everything inside it is OK.
private const val RING_INNER = 0.47f
private const val WEDGE_GAP_DEGREES = 3f
private val DPAD_SIZE = 288.dp
private const val COMPACT_HEIGHT_DP = 760
private val DIRECTIONS = listOf(
    Triple(KeyEvent.KEYCODE_DPAD_UP, -90f, Icons.Filled.KeyboardArrowUp),
    Triple(KeyEvent.KEYCODE_DPAD_RIGHT, 0f, Icons.Filled.KeyboardArrowRight),
    Triple(KeyEvent.KEYCODE_DPAD_DOWN, 90f, Icons.Filled.KeyboardArrowDown),
    Triple(KeyEvent.KEYCODE_DPAD_LEFT, 180f, Icons.Filled.KeyboardArrowLeft),
)

@Composable
private fun DPad(vm: RemoteViewModel, diameter: Dp) {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val labels = DIRECTIONS.map { (key, _, _) -> stringResource(directionLabel(key)) }
    val ok = stringResource(R.string.ok)
    var pressedKey by remember { mutableStateOf<Int?>(null) }
    // Laid out like a physical remote: four separate wedges around a raised OK, so the eye finds a direction without reading arrows.
    // The whole ring is the touch target, split by angle, so a thumb landing near a corner still hits a direction.
    Box(
        Modifier
            .size(diameter)
            .semantics {
                customActions = DIRECTIONS.mapIndexed { i, (key, _, _) -> CustomAccessibilityAction(labels[i]) { vm.tap(key); true } } +
                    CustomAccessibilityAction(ok) { vm.tap(KeyEvent.KEYCODE_DPAD_CENTER); true }
            }
            .sendsKeys(vm, view, scope, Unit, onPressed = { pressedKey = it }) { pos, size ->
                val radius = size.width / 2f
                val dx = pos.x - radius
                val dy = pos.y - radius
                val distance = kotlin.math.hypot(dx, dy)
                when {
                    distance > radius -> null
                    distance < radius * RING_INNER -> KeyEvent.KEYCODE_DPAD_CENTER
                    kotlin.math.abs(dx) > kotlin.math.abs(dy) -> if (dx > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                    else -> if (dy > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
                }
            }
            .drawBehind {
                val outer = size.minDimension / 2
                val thickness = outer * (1 - RING_INNER)
                val mid = outer - thickness / 2
                DIRECTIONS.forEach { (key, angle, _) ->
                    drawArc(
                        color = if (pressedKey == key) lerp(SurfaceHigh, Accent, 0.35f) else SurfaceHigh,
                        startAngle = angle - 45f + WEDGE_GAP_DEGREES / 2,
                        sweepAngle = 90f - WEDGE_GAP_DEGREES,
                        useCenter = false,
                        topLeft = Offset(center.x - mid, center.y - mid),
                        size = Size(mid * 2, mid * 2),
                        style = Stroke(thickness),
                    )
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val scale = diameter / DPAD_SIZE
        val arrowRadius = diameter / 2 * ((1 + RING_INNER) / 2)
        DIRECTIONS.forEach { (key, angle, icon) ->
            val rad = Math.toRadians(angle.toDouble())
            Icon(
                icon, contentDescription = null,
                tint = if (pressedKey == key) Accent else Color.White,
                modifier = Modifier.offset(arrowRadius * kotlin.math.cos(rad).toFloat(), arrowRadius * kotlin.math.sin(rad).toFloat()).size(34.dp * scale),
            )
        }
        val okPressed = pressedKey == KeyEvent.KEYCODE_DPAD_CENTER
        Box(
            Modifier
                .size(diameter * RING_INNER - 20.dp * scale)
                .clip(CircleShape)
                .background(if (okPressed) lerp(Accent, Color.White, 0.25f) else Accent),
            contentAlignment = Alignment.Center,
        ) { Text(stringResource(R.string.ok), color = OnAccent, fontSize = 24.sp * scale, fontWeight = FontWeight.Bold) }
    }
}

private fun directionLabel(key: Int) = when (key) {
    KeyEvent.KEYCODE_DPAD_UP -> R.string.up
    KeyEvent.KEYCODE_DPAD_RIGHT -> R.string.right
    KeyEvent.KEYCODE_DPAD_DOWN -> R.string.down
    else -> R.string.left
}

private const val CURSOR_COUNTS_PER_DP = 2f
private val SCROLL_STEP = 24.dp

/** One finger moves the projector's mouse pointer, a tap clicks, two fingers scroll. */
@Composable
private fun Touchpad(vm: RemoteViewModel) {
    val view = LocalView.current
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 140.dp, max = 280.dp)
            .fillMaxHeight()
            .clip(RoundedCornerShape(28.dp))
            .background(Surface)
            .pointerInput(Unit) {
                val countsPerPx = CURSOR_COUNTS_PER_DP / density
                val scrollStep = SCROLL_STEP.toPx()
                awaitEachGesture {
                    awaitFirstDown()
                    var fingers = 1
                    var travel = 0f
                    var restX = 0f
                    var restY = 0f
                    var scroll = 0f
                    while (true) {
                        val event = awaitPointerEvent()
                        val down = event.changes.filter { it.pressed }
                        if (down.isEmpty()) break
                        fingers = maxOf(fingers, down.size)
                        val delta = down.fold(Offset.Zero) { sum, c -> sum + c.positionChange() } / down.size.toFloat()
                        event.changes.forEach { it.consume() }
                        travel += delta.getDistance()
                        if (down.size >= 2) {
                            // Fingers down scrolls the page down, like on the phone itself; HID wheel up is positive.
                            scroll += delta.y
                            val notches = (scroll / scrollStep).toInt()
                            if (notches != 0) {
                                vm.scroll(notches)
                                scroll -= notches * scrollStep
                            }
                        } else if (fingers == 1) {
                            // Keep the fractional part so slow drags still move the pointer.
                            restX += delta.x * countsPerPx
                            restY += delta.y * countsPerPx
                            val x = restX.toInt()
                            val y = restY.toInt()
                            if (x != 0 || y != 0) {
                                vm.moveCursor(x, y)
                                restX -= x
                                restY -= y
                            }
                        }
                    }
                    if (fingers == 1 && travel < viewConfiguration.touchSlop) {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        vm.click()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(R.string.touchpad_hint),
            color = TextDim, fontSize = 13.sp, textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 28.dp),
        )
    }
}

@Composable
private fun KeyboardPanel(vm: RemoteViewModel) {
    // Every edit is sent as it happens: appended text is typed, removed text becomes DEL presses.
    var value by remember { mutableStateOf(TextFieldValue("")) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = value,
            onValueChange = { next ->
                val old = value.text
                val new = next.text
                val common = old.commonPrefixWith(new).length
                repeat(old.length - common) { vm.tap(KeyEvent.KEYCODE_DEL) }
                vm.text(new.substring(common))
                value = next.copy(selection = TextRange(new.length))
            },
            placeholder = { Text(stringResource(R.string.type_to_tv)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { vm.tap(KeyEvent.KEYCODE_ENTER); value = TextFieldValue("") }),
            modifier = Modifier.weight(1f).focusRequester(focus),
        )
        ActionButton(Icons.AutoMirrored.Filled.Backspace, stringResource(R.string.delete), small = true) { vm.tap(KeyEvent.KEYCODE_DEL) }
        ActionButton(Icons.AutoMirrored.Filled.KeyboardReturn, stringResource(R.string.enter), small = true) {
            vm.tap(KeyEvent.KEYCODE_ENTER)
            value = TextFieldValue("")
        }
    }
}

private const val HOLD_MS = 120L
private const val TAPPED = 1
private const val SWIPED = 2
private const val HELD = 3

/** A single round or wide remote key; gestures in [sendsKeys]. */
@Composable
private fun RemoteKey(
    vm: RemoteViewModel,
    keyCode: Int,
    icon: ImageVector?,
    label: String,
    modifier: Modifier = Modifier,
    shape: Shape = CircleShape,
    size: Dp = 72.dp,
    background: Color = SurfaceHigh,
) {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier
            .then(if (shape == CircleShape) Modifier.size(size) else Modifier.height(size - 8.dp))
            .clip(shape)
            .background(if (pressed) lerp(background, Color.White, 0.22f) else background)
            .sendsKeys(vm, view, scope, keyCode, onPressed = { pressed = it != null }) { _, _ -> keyCode },
        contentAlignment = Alignment.Center,
    ) {
        val content = if (background == Accent) OnAccent else Color.White
        if (icon != null) Icon(icon, contentDescription = label, tint = content, modifier = Modifier.size(32.dp))
        else Text(label, color = content, fontSize = 24.sp, fontWeight = FontWeight.Bold)
    }
}

/**
 * Remote key gestures for one or more keys under one touch area; [keyAt] picks the key from the touch point.
 * A tap sends DOWN+UP on release, a hold sends DOWN, auto-repeat, then UP. The key waits for a release or a short hold,
 * so a finger that starts here but swipes to change tab presses nothing.
 */
private fun Modifier.sendsKeys(
    vm: RemoteViewModel,
    view: View,
    scope: CoroutineScope,
    inputKey: Any,
    onPressed: (Int?) -> Unit,
    keyAt: (Offset, IntSize) -> Int?,
) = pointerInput(inputKey) {
    awaitEachGesture {
        val keyCode = keyAt(awaitFirstDown(requireUnconsumed = false).position, size) ?: return@awaitEachGesture
        onPressed(keyCode)
        val outcome = withTimeoutOrNull(HOLD_MS) { if (waitForUpOrCancellation() != null) TAPPED else SWIPED } ?: HELD
        if (outcome == TAPPED) {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            vm.tap(keyCode)
        } else if (outcome == HELD) {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            vm.key(KeyEvent.ACTION_DOWN, keyCode)
            // Injected keys get no system auto-repeat, so holding sends repeat DOWNs like a real remote.
            val repeater = scope.launch {
                delay(400 - HOLD_MS)
                var n = 1
                while (true) {
                    vm.key(KeyEvent.ACTION_DOWN, keyCode, n++)
                    delay(60)
                }
            }
            waitForUpOrCancellation()
            repeater.cancel()
            vm.key(KeyEvent.ACTION_UP, keyCode)
        }
        onPressed(null)
    }
}

/** For actions that are not a key (dialogs, shell commands). */
@Composable
private fun ActionButton(
    icon: ImageVector,
    label: String,
    tint: Color = Color.White,
    highlighted: Boolean = false,
    small: Boolean = false,
    onClick: () -> Unit,
) {
    val view = LocalView.current
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 4.dp)) {
        Box(
            Modifier
                .size(if (small) 52.dp else 60.dp)
                .clip(CircleShape)
                .background(if (highlighted) Accent else SurfaceHigh)
                .pointerInput(Unit) {
                    detectTapGestures {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onClick()
                    }
                },
            contentAlignment = Alignment.Center,
        ) { Icon(icon, contentDescription = label, tint = if (highlighted) OnAccent else tint) }
        if (!small) Text(label, color = TextDim, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

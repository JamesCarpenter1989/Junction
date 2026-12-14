package com.james.junction

import androidx.compose.ui.geometry.Size

import androidx.compose.ui.graphics.StrokeCap

import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import kotlin.math.abs
import kotlin.math.atan2

private val PadFill = Color(0xCC1C1917)
private val PadPressed = Color(0xFF3A332D)
private val PadLine = Color(0xFF4A423B)

/** Sends a button press (down = true) or release to the emulator. */
typealias KeySender = (keyCode: Int, down: Boolean) -> Unit

@Composable
fun rememberHaptic(): () -> Unit {
    val view = LocalView.current
    return remember(view) {
        { if (Prefs.haptics) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }
    }
}

/** A held button that reports press and release, so the game sees it held down. */
@Composable
fun HoldButton(
    keyCode: Int,
    send: KeySender,
    description: String,
    modifier: Modifier,
    shape: Shape = CircleShape,
    content: @Composable () -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    val haptic = rememberHaptic()
    Box(
        modifier
            .clip(shape)
            .background(if (pressed) PadPressed else PadFill)
            .border(1.dp, PadLine, shape)
            .semantics { contentDescription = description }
            .pointerInput(keyCode) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true; haptic(); send(keyCode, true)
                    waitForUpOrCancellation()
                    pressed = false; send(keyCode, false)
                }
            },
        contentAlignment = Alignment.Center
    ) { content() }
}

/** A tap button for app actions (menu, quick save…), not game buttons. */
@Composable
fun TapButton(text: String, description: String, modifier: Modifier, active: Boolean = false, onTap: () -> Unit) {
    val accent = currentAccent
    var pressed by remember { mutableStateOf(false) }
    val haptic = rememberHaptic()
    Box(
        modifier
            .clip(RoundedCornerShape(22.dp))
            .background(if (active) accent.color else if (pressed) PadPressed else PadFill)
            .border(1.dp, if (active) accent.color else PadLine, RoundedCornerShape(22.dp))
            .semantics { contentDescription = description }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true; haptic()
                    val up = waitForUpOrCancellation()
                    pressed = false
                    if (up != null) onTap()
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Text(text, style = Type.button.copy(fontSize = Type.small.fontSize, color = if (active) accent.onColor else J.text), maxLines = 1)
    }
}

/** Eight-way D-pad: slide your thumb around it without lifting. */
/**
 * A thumb stick that sends the D-pad in eight directions. The knob follows the thumb, a small dead
 * zone stops drift, and a lit wedge shows the direction held.
 */
@Composable
fun Joystick(size: Dp, send: KeySender) {
    var held by remember { mutableStateOf(emptySet<Int>()) }
    var knob by remember { mutableStateOf(Offset.Zero) } // -1..1 from the centre
    var angle by remember { mutableStateOf<Float?>(null) }
    val haptic = rememberHaptic()
    val accent = currentAccent.color
    Box(
        Modifier
            .size(size)
            .semantics { contentDescription = "Joystick" }
            .pointerInput(Unit) {
                fun update(next: Set<Int>) {
                    val old = held
                    if (next == old) return
                    (old - next).forEach { send(it, false) }
                    (next - old).forEach { send(it, true) }
                    if (next.isNotEmpty()) haptic()
                    held = next
                }
                fun move(p: Offset) {
                    val r = this.size.width / 2f
                    var v = Offset((p.x - r) / r, (p.y - r) / r)
                    val len = v.getDistance()
                    if (len > 1f) v /= len
                    knob = v
                    if (len < 0.25f) { angle = null; update(emptySet()); return }
                    val a = Math.toDegrees(atan2(v.y, v.x).toDouble())
                    // Snap to the nearest of eight directions
                    val snapped = (Math.round(a / 45.0) * 45.0)
                    angle = snapped.toFloat()
                    val out = mutableSetOf<Int>()
                    if (snapped > -67.5 && snapped < 67.5) out += KeyEvent.KEYCODE_DPAD_RIGHT
                    if (snapped > 22.5 && snapped < 157.5) out += KeyEvent.KEYCODE_DPAD_DOWN
                    if (snapped > 112.5 || snapped < -112.5) out += KeyEvent.KEYCODE_DPAD_LEFT
                    if (snapped > -157.5 && snapped < -22.5) out += KeyEvent.KEYCODE_DPAD_UP
                    update(out)
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    move(down.position)
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        move(change.position)
                        change.consume()
                    }
                    knob = Offset.Zero; angle = null
                    update(emptySet())
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = this.size.minDimension / 2f
            val c = center
            drawCircle(Color(0x59000000), r, c)
            drawCircle(Color(0x38F5F2EE), r - 1f, c, style = Stroke(1.5f))
            // eight ticks
            for (i in 0 until 8) {
                val a = Math.toRadians(i * 45.0)
                val dir = Offset(kotlin.math.cos(a).toFloat(), kotlin.math.sin(a).toFloat())
                drawLine(Color(0x59F5F2EE), c + dir * (r * 0.80f), c + dir * (r * 0.92f), strokeWidth = 4f, cap = StrokeCap.Round)
            }
            angle?.let { a ->
                drawArc(accent.copy(alpha = 0.3f), a - 22.5f, 45f, useCenter = true, topLeft = Offset(c.x - r, c.y - r), size = Size(r * 2, r * 2))
            }
            drawCircle(Color(0x1AF5F2EE), r * 0.4f, c, style = Stroke(1.5f))
            val k = c + knob * (r * 0.6f)
            drawCircle(Color(0xFF2A2522), r * 0.38f, k)
            drawCircle(Color(0x73F5F2EE), r * 0.38f, k, style = Stroke(2f))
            drawCircle(Color(0x26F5F2EE), r * 0.24f, k, style = Stroke(1.5f))
        }
    }
}

@Composable
fun DPad(size: Dp, send: KeySender) {
    var held by remember { mutableStateOf(emptySet<Int>()) }
    val haptic = rememberHaptic()
    Box(
        Modifier
            .size(size)
            .semantics { contentDescription = "D-pad" }
            .pointerInput(Unit) {
                fun directionsAt(p: Offset): Set<Int> {
                    val cx = this.size.width / 2f
                    val cy = this.size.height / 2f
                    val dx = p.x - cx
                    val dy = p.y - cy
                    val dead = this.size.width * 0.12f
                    if (abs(dx) < dead && abs(dy) < dead) return emptySet()
                    val a = Math.toDegrees(atan2(dy, dx).toDouble())
                    val out = mutableSetOf<Int>()
                    if (a > -67.5 && a < 67.5) out += KeyEvent.KEYCODE_DPAD_RIGHT
                    if (a > 22.5 && a < 157.5) out += KeyEvent.KEYCODE_DPAD_DOWN
                    if (a > 112.5 || a < -112.5) out += KeyEvent.KEYCODE_DPAD_LEFT
                    if (a > -157.5 && a < -22.5) out += KeyEvent.KEYCODE_DPAD_UP
                    return out
                }
                fun update(next: Set<Int>) {
                    val old = held
                    if (next == old) return
                    (old - next).forEach { send(it, false) }
                    (next - old).forEach { send(it, true) }
                    if ((next - old).isNotEmpty()) haptic()
                    held = next
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    update(directionsAt(down.position))
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        update(directionsAt(change.position))
                        change.consume()
                    }
                    update(emptySet())
                }
            }
    ) {
        val arm = size / 3
        val shapeUp = RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)
        val shapeDown = RoundedCornerShape(bottomStart = 8.dp, bottomEnd = 8.dp)
        val shapeLeft = RoundedCornerShape(topStart = 8.dp, bottomStart = 8.dp)
        val shapeRight = RoundedCornerShape(topEnd = 8.dp, bottomEnd = 8.dp)
        @Composable
        fun DrawArm(x: Dp, y: Dp, shape: Shape, code: Int, rotation: Float) {
            val on = code in held
            Box(
                Modifier.offset(x, y).size(arm).clip(shape).background(if (on) PadPressed else PadFill),
                contentAlignment = Alignment.Center
            ) {
                Canvas(Modifier.size(arm / 3)) {
                    val p = Path()
                    // a small triangle pointing in this arm's direction
                    val w = this.size.width; val h = this.size.height
                    when (rotation) {
                        0f -> { p.moveTo(w / 2, 0f); p.lineTo(w, h); p.lineTo(0f, h) }
                        90f -> { p.moveTo(w, h / 2); p.lineTo(0f, h); p.lineTo(0f, 0f) }
                        180f -> { p.moveTo(w / 2, h); p.lineTo(0f, 0f); p.lineTo(w, 0f) }
                        else -> { p.moveTo(0f, h / 2); p.lineTo(w, 0f); p.lineTo(w, h) }
                    }
                    p.close()
                    drawPath(p, J.muted)
                }
            }
        }
        DrawArm(arm, 0.dp, shapeUp, KeyEvent.KEYCODE_DPAD_UP, 0f)
        DrawArm(arm * 2, arm, shapeRight, KeyEvent.KEYCODE_DPAD_RIGHT, 90f)
        DrawArm(arm, arm * 2, shapeDown, KeyEvent.KEYCODE_DPAD_DOWN, 180f)
        DrawArm(0.dp, arm, shapeLeft, KeyEvent.KEYCODE_DPAD_LEFT, 270f)
        Box(Modifier.offset(arm, arm).size(arm).background(PadFill))
    }
}

private enum class Face(val keyCode: Int, val label: String, val color: Color) {
    // libretro maps PS1 buttons: Cross=B, Circle=A, Square=Y, Triangle=X
    Triangle(KeyEvent.KEYCODE_BUTTON_X, "Triangle", Color(0xFF7FE0B8)),
    Circle(KeyEvent.KEYCODE_BUTTON_A, "Circle", Color(0xFFFF8FA3)),
    Cross(KeyEvent.KEYCODE_BUTTON_B, "Cross", Color(0xFF8FB8FF)),
    Square(KeyEvent.KEYCODE_BUTTON_Y, "Square", Color(0xFFF0A8FF)),
}

@Composable
private fun FaceSymbol(face: Face, size: Dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val stroke = Stroke(width = w * 0.13f)
        when (face) {
            Face.Triangle -> {
                val p = Path().apply { moveTo(w / 2, w * 0.08f); lineTo(w * 0.95f, w * 0.88f); lineTo(w * 0.05f, w * 0.88f); close() }
                drawPath(p, face.color, style = stroke)
            }
            Face.Circle -> drawCircle(face.color, radius = w * 0.42f, style = stroke)
            Face.Cross -> {
                drawLine(face.color, Offset(w * 0.1f, w * 0.1f), Offset(w * 0.9f, w * 0.9f), strokeWidth = w * 0.13f)
                drawLine(face.color, Offset(w * 0.9f, w * 0.1f), Offset(w * 0.1f, w * 0.9f), strokeWidth = w * 0.13f)
            }
            Face.Square -> drawRect(face.color, topLeft = Offset(w * 0.12f, w * 0.12f), size = androidx.compose.ui.geometry.Size(w * 0.76f, w * 0.76f), style = stroke)
        }
    }
}

@Composable
fun FaceButtons(size: Dp, send: KeySender) {
    val b = size * 0.36f
    val mid = (size - b) / 2
    Box(Modifier.size(size)) {
        listOf(
            Face.Triangle to (mid to 0.dp),
            Face.Circle to (size - b to mid),
            Face.Cross to (mid to size - b),
            Face.Square to (0.dp to mid),
        ).forEach { (face, pos) ->
            HoldButton(face.keyCode, send, face.label, Modifier.offset(pos.first, pos.second).size(b)) {
                FaceSymbol(face, b * 0.42f)
            }
        }
    }
}

@Composable
private fun Shoulder(label: String, keyCode: Int, send: KeySender, modifier: Modifier) {
    HoldButton(keyCode, send, label, modifier, RoundedCornerShape(12.dp)) {
        Text(label, style = Type.button.copy(color = J.text))
    }
}

/**
 * Touch controls laid out in the black strips either side of the 4:3 picture,
 * so nothing covers the game on a wide phone screen.
 */
@Composable
fun ControlsOverlay(
    send: KeySender,
    fastForward: Boolean,
    escapeKeys: List<Int>,
    onMenu: () -> Unit,
    onFastForward: () -> Unit,
    onQuickSave: () -> Unit,
    onQuickLoad: () -> Unit,
) {
    val base = Prefs.controlOpacity.coerceIn(0.2f, 1f)
    // Pads sit a little below the middle; the small buttons sit faintly underneath them.
    val faint = Modifier.alpha(0.45f)
    var drawer by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val gameWidth = maxHeight * 4f / 3f
        val strip = max((maxWidth - gameWidth) / 2, 168.dp)
        val padSize = (strip - 20.dp).coerceAtMost(150.dp)
        val small = Modifier.height(30.dp)

        Box(Modifier.fillMaxSize().alpha(base)) {
            // Left strip
            Column(
                Modifier.width(strip).fillMaxHeight().align(Alignment.CenterStart).padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Bottom)
            ) {
                Joystick(padSize, send)
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp).then(faint), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallHold("L1", KeyEvent.KEYCODE_BUTTON_L1, send, Modifier.weight(1f).then(small))
                    TapButton("MENU", "Open menu", Modifier.weight(1f).then(small), onTap = onMenu)
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp).then(faint)) {
                    TapButton("MORE", "More buttons", Modifier.weight(1f).then(small)) { drawer = true }
                }
            }

            // Right strip
            Column(
                Modifier.width(strip).fillMaxHeight().align(Alignment.CenterEnd).padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Bottom)
            ) {
                FaceButtons(padSize, send)
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallHold("R1", KeyEvent.KEYCODE_BUTTON_R1, send, Modifier.weight(1f).then(small).then(faint))
                    TapButton(if (fastForward) "${Prefs.ffSpeed}×" else "FAST", "Fast-forward", Modifier.weight(1f).then(small).then(if (fastForward) Modifier else faint), active = fastForward, onTap = onFastForward)
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp).then(faint)) {
                    SmallHold("START", KeyEvent.KEYCODE_BUTTON_START, send, Modifier.weight(1f).then(small))
                }
            }
        }

        if (drawer) {
            Box(Modifier.fillMaxSize().background(Color(0x73000000)).pointerInput(Unit) {
                awaitEachGesture { awaitFirstDown(requireUnconsumed = false); val up = waitForUpOrCancellation(); if (up != null) drawer = false }
            })
            Column(
                Modifier.width(300.dp).fillMaxHeight().align(Alignment.CenterStart)
                    .background(Color(0xFF0A0908)).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("More buttons", style = Type.heading.copy(fontSize = Type.body.fontSize), modifier = Modifier.weight(1f))
                    TapButton("✕", "Close more buttons", Modifier.size(40.dp)) { drawer = false }
                }
                DrawerHold("Run from battle", if (escapeKeys == listOf(KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2)) "hold · L2 + R2" else "hold · L1 + R1", escapeKeys, send, accent = true) { drawer = false }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DrawerHold("L2", null, listOf(KeyEvent.KEYCODE_BUTTON_L2), send, Modifier.weight(1f)) { drawer = false }
                    DrawerHold("R2", null, listOf(KeyEvent.KEYCODE_BUTTON_R2), send, Modifier.weight(1f)) { drawer = false }
                    DrawerHold("SELECT", null, listOf(KeyEvent.KEYCODE_BUTTON_SELECT), send, Modifier.weight(1f)) { drawer = false }
                }
                TapButton("Quick save", "Quick save", Modifier.fillMaxWidth().height(44.dp)) { drawer = false; onQuickSave() }
                TapButton("Quick load", "Quick load", Modifier.fillMaxWidth().height(44.dp)) { drawer = false; onQuickLoad() }
                Spacer(Modifier.weight(1f))
                Text("Run holds the escape buttons for this game for as long as you hold it.", style = Type.small)
            }
        }
    }
}

/** A small held button with a larger touch area than it looks. */
@Composable
private fun SmallHold(label: String, keyCode: Int, send: KeySender, modifier: Modifier) {
    HoldButton(keyCode, send, label, modifier, RoundedCornerShape(15.dp)) {
        Text(label, style = Type.button.copy(fontSize = Type.small.fontSize, color = J.text), maxLines = 1)
    }
}

/** Drawer button that holds one or more buttons while pressed, then closes the drawer. */
@Composable
private fun DrawerHold(
    label: String,
    sub: String?,
    keys: List<Int>,
    send: KeySender,
    modifier: Modifier = Modifier.fillMaxWidth(),
    accent: Boolean = false,
    onDone: () -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    val haptic = rememberHaptic()
    val shape = RoundedCornerShape(12.dp)
    val a = currentAccent
    Row(
        modifier.height(44.dp).clip(shape)
            .background(if (accent) a.color else if (pressed) PadPressed else Color(0xFF141210))
            .border(1.dp, if (accent) a.color else Color(0xFF2B2622), shape)
            .semantics { contentDescription = label }
            .pointerInput(keys) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true; haptic(); keys.forEach { send(it, true) }
                    waitForUpOrCancellation()
                    pressed = false; keys.forEach { send(it, false) }
                    onDone()
                }
            }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Text(label, style = Type.button.copy(color = if (accent) a.onColor else J.text), modifier = if (sub != null) Modifier.weight(1f) else Modifier, maxLines = 1)
        if (sub != null) Text(sub, style = Type.small.copy(color = if (accent) a.onColor else J.muted), maxLines = 1)
    }
}

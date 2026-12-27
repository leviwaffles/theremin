package com.theremin.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.theremin.R
import com.theremin.audio.Guide
import com.theremin.audio.Notes
import com.theremin.settings.Fingers
import com.theremin.settings.Settings
import com.theremin.theme.LocalAppColors
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun PlayScreen(vm: ThereminViewModel, settings: Settings, onOpenSettings: () -> Unit) {
    val c = LocalAppColors.current
    val view = LocalView.current

    // The instrument stays awake while you play.
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    val density = LocalDensity.current
    val dir = LocalLayoutDirection.current
    // Keep the playable range clear of the back-gesture strips at the screen edges.
    val gestures = WindowInsets.systemGestures
    val cutout = WindowInsets.safeDrawing
    val insetLeft = with(density) { maxOf(gestures.getLeft(this, dir), cutout.getLeft(this, dir)).toFloat() }
    val insetRight = with(density) { maxOf(gestures.getRight(this, dir), cutout.getRight(this, dir)).toFloat() }
    val bottomInset = with(density) { WindowInsets.navigationBars.getBottom(this).toFloat() }

    val play = vm.play
    val haptics by rememberUpdatedState(settings.display.haptics)

    Box(
        Modifier
            .fillMaxSize()
            .background(c.background),
    ) {
        PlaySurface(
            vm = vm,
            settings = settings,
            play = play,
            insetLeft = insetLeft,
            insetRight = insetRight,
            bottomInset = bottomInset,
            onTick = { if (haptics) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) },
        )
        Column {
            TopBar(play, settings.hold, onHold = vm::toggleHold, onOpenSettings = onOpenSettings)
            LoopControls(
                vm,
                Modifier
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .padding(horizontal = 12.dp),
            )
        }
    }
}

@Composable
private fun PlaySurface(
    vm: ThereminViewModel,
    settings: Settings,
    play: PlayState,
    insetLeft: Float,
    insetRight: Float,
    bottomInset: Float,
    onTick: () -> Unit,
) {
    val c = LocalAppColors.current
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 0.sp)
    val map = vm.map
    val guides = remember(map) { map.guides() }

    val tickNow by rememberUpdatedState(onTick)
    val left by rememberUpdatedState(insetLeft)
    val right by rememberUpdatedState(insetRight)

    val vibratoMode by rememberUpdatedState(settings.fingers == Fingers.VIBRATO)

    // Each voice's glow fades out after its finger lifts instead of vanishing.
    val glows = play.voices.map { v ->
        animateFloatAsState(
            targetValue = when {
                v.touching -> 1f
                v.held -> 0.55f
                else -> 0f
            },
            animationSpec = tween(if (v.sounding) 60 else 180),
            label = "glow",
        )
    }
    Canvas(
        Modifier
            .fillMaxSize()
            .systemGestureExclusion()
            .testTag("surface")
            .semantics { contentDescription = "Play surface: left to right is pitch, bottom to top is volume. Each finger plays a note." }
            .pointerInput(Unit) {
                fun xOf(px: Float) = ((px - left) / (size.width - left - right)).coerceIn(0f, 1f)
                fun yOf(px: Float) = (1f - px / size.height).coerceIn(0f, 1f)
                val grabRadius = GRAB_RADIUS.toPx()
                val tapSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val fingers = HashMap<PointerId, Finger>()
                    var vibratoId: PointerId? = null
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            for (change in event.changes) {
                                val f = fingers[change.id]
                                val x = xOf(change.position.x)
                                val y = yOf(change.position.y)
                                when {
                                    change.id == vibratoId -> if (change.pressed) {
                                        vm.vibratoFinger(y)
                                    } else {
                                        vm.vibratoFinger(null)
                                        vibratoId = null
                                    }
                                    f == null && change.pressed -> {
                                        if (vibratoMode && fingers.isNotEmpty()) {
                                            // Vibrato mode: the next finger sets vibrato depth.
                                            if (vibratoId == null) {
                                                vibratoId = change.id
                                                vm.vibratoFinger(y)
                                            }
                                        } else {
                                            val innerW = size.width - left - right
                                            val grab = vm.heldAt(x, y, grabRadius / innerW, grabRadius / size.height)
                                            val voice = vm.fingerDown(x, y, grab)
                                            fingers[change.id] = Finger(voice, change.uptimeMillis, change.position, grab != null)
                                        }
                                    }
                                    f != null && change.pressed -> {
                                        if ((change.position - f.downAt).getDistance() > tapSlop) f.moved = true
                                        if (vm.fingerMove(f.voice, x, y)) tickNow()
                                    }
                                    f != null -> {
                                        val tap = !f.moved && change.uptimeMillis - f.downTime < TAP_MILLIS
                                        vm.fingerUp(f.voice, tap = tap, wasHeld = f.grabbedHeld)
                                        fingers.remove(change.id)
                                    }
                                }
                                change.consume()
                            }
                            if (event.changes.none { it.pressed }) break
                        }
                    } finally {
                        // Also runs when the gesture is cancelled (rotation, sheet opening).
                        fingers.values.forEach { vm.fingerUp(it.voice) }
                        if (vibratoId != null) vm.vibratoFinger(null)
                    }
                }
            },
    ) {
        val innerW = size.width - insetLeft - insetRight
        fun px(x: Float) = insetLeft + x * innerW

        if (settings.display.guides) {
            for (g in guides) {
                drawLine(
                    color = if (g.isRoot) c.guideRoot else c.guide,
                    start = Offset(px(g.x), 0f),
                    end = Offset(px(g.x), size.height),
                    strokeWidth = (if (g.isRoot) 1.5f else 1f).dp.toPx(),
                )
            }
        }
        if (settings.display.labels) {
            drawLabels(guides, measurer, labelStyle, c.muted, c.onBackground, ::px, bottomInset)
        }

        // Each note's glow, and the line where its pitch actually is (after snapping).
        play.voices.forEachIndexed { i, v ->
            val glow = glows[i].value
            val midi = v.midi
            if (glow <= 0.01f || midi == null) return@forEachIndexed
            val amp = v.amp
            val center = Offset(px(v.x), (1f - v.y) * size.height)
            val radius = (44 + 96 * amp).dp.toPx()
            val a = glow * (0.22f + 0.5f * amp)
            drawCircle(
                brush = Brush.radialGradient(
                    0f to c.accent.copy(alpha = a),
                    0.45f to c.accent.copy(alpha = a * 0.45f),
                    1f to Color.Transparent,
                    center = center,
                    radius = radius,
                ),
                radius = radius,
                center = center,
            )
            drawCircle(c.accent.copy(alpha = glow * (0.35f + 0.6f * amp)), radius = 5.dp.toPx(), center = center)
            if (v.held) {
                // A ring marks a held note: touch it to move it, tap it to let it go.
                drawCircle(c.accent.copy(alpha = glow * 0.9f), radius = 16.dp.toPx(), center = center, style = Stroke(1.5.dp.toPx()))
            }
            val pitchX = px(map.xOf(midi).coerceIn(0f, 1f))
            drawLine(
                c.accent.copy(alpha = glow * (0.18f + 0.4f * amp)),
                Offset(pitchX, 0f),
                Offset(pitchX, size.height),
                strokeWidth = 1.5.dp.toPx(),
            )
        }
    }
}

/** A finger on the surface and the voice it plays. */
private class Finger(val voice: Int, val downTime: Long, val downAt: Offset, val grabbedHeld: Boolean) {
    var moved = false
}

/** How close a finger must land to a held note to pick it up. */
private val GRAB_RADIUS = 40.dp

/** A touch shorter than this, without moving, counts as a tap. */
private const val TAP_MILLIS = 250L

/**
 * Note names along the bottom edge. Roots are placed first, then the others wherever they
 * fit without overlapping, so a 4-octave chromatic range stays readable on a phone.
 */
private fun DrawScope.drawLabels(
    guides: List<Guide>,
    measurer: TextMeasurer,
    style: TextStyle,
    muted: Color,
    strong: Color,
    px: (Float) -> Float,
    bottomInset: Float,
) {
    val gap = 6.dp.toPx()
    val placed = mutableListOf<ClosedFloatingPointRange<Float>>()
    val ordered = guides.filter { it.isRoot } + guides.filterNot { it.isRoot }
    val baseY = size.height - bottomInset - 10.dp.toPx()
    for (g in ordered) {
        val text = if (g.isRoot) Notes.name(g.midi) else Notes.pitchClass(g.midi)
        val layout = measurer.measure(
            text,
            style.copy(color = if (g.isRoot) strong.copy(alpha = 0.7f) else muted, fontWeight = if (g.isRoot) FontWeight.Medium else FontWeight.Normal),
        )
        val w = layout.size.width
        val x = (px(g.x) - w / 2f).coerceIn(0f, size.width - w)
        val range = (x - gap)..(x + w + gap)
        if (placed.any { it.start < range.endInclusive && range.start < it.endInclusive }) continue
        placed += range
        drawText(layout, topLeft = Offset(x, baseY - layout.size.height))
    }
}

@Composable
private fun TopBar(play: PlayState, hold: Boolean, onHold: () -> Unit, onOpenSettings: () -> Unit) {
    val c = LocalAppColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        HoldButton(hold, onHold)
        Readout(play, Modifier.weight(1f))
        IconButton(onClick = onOpenSettings, modifier = Modifier.testTag("openSettings")) {
            Icon(painterResource(R.drawable.ic_tune), contentDescription = "Settings", tint = c.onBackground)
        }
    }
}

@Composable
private fun Readout(play: PlayState, modifier: Modifier) {
    val c = LocalAppColors.current
    val lead = play.lead
    val color = if (lead?.sounding == true) c.onBackground else c.muted
    val others = play.others
    val detail = when {
        lead == null -> "touch to play"
        others.isEmpty() -> String.format(Locale.US, "%.1f Hz", lead.freq)
        // Chords: the other notes, low to high.
        else -> String.format(Locale.US, "%.1f Hz", lead.freq) + "  ·  " + others.joinToString(" ") { Notes.name(it.roundToInt()) }
    }
    Column(modifier.testTag("readout"), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = lead?.midi?.let { Notes.describe(it) } ?: "—",
            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
            color = color,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.labelMedium,
            color = c.muted,
            maxLines = 1,
        )
    }
}

@Composable
private fun HoldButton(active: Boolean, onClick: () -> Unit) {
    val c = LocalAppColors.current
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier
            .width(PillWidth)
            .shadow(if (active) 0.dp else 2.dp, shape, ambientColor = Color.Black.copy(alpha = 0.25f), spotColor = Color.Black.copy(alpha = 0.25f))
            .clip(shape)
            .background(if (active) c.accent else c.card)
            .testTag("hold")
            .semantics { contentDescription = if (active) "Hold on" else "Hold off" }
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "HOLD",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium, letterSpacing = 1.sp),
            color = if (active) c.onAccent else c.onBackground,
        )
    }
}

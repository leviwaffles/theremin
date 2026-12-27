package com.theremin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.theremin.audio.LoopCommand
import com.theremin.audio.LoopState
import com.theremin.audio.LoopStatus
import com.theremin.theme.LocalAppColors
import kotlinx.coroutines.delay
import java.util.Locale

/** Width shared by the HOLD and LOOP pills so they line up. */
val PillWidth = 80.dp

/**
 * The looper: a LOOP pill (record → loop → overdub) with a playhead bar, and once there's
 * a loop, Stop/Play, Undo (last overdub) and Clear (tap twice).
 */
@Composable
fun LoopControls(vm: ThereminViewModel, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    var status by remember { mutableStateOf(LoopStatus()) }
    val progress = remember { mutableFloatStateOf(0f) }

    // The looper lives on the audio thread. Read it every frame while it's changing, and
    // stop once it has been still for half a second (empty or stopped), so the screen
    // isn't redrawn for nothing. Every button press (and coming back to the app) restarts it.
    LaunchedEffect(vm.loopPoll) {
        var still = 0
        var last = vm.loopStatus()
        while (still < 30) {
            withFrameMillis { }
            val s = vm.loopStatus()
            progress.floatValue = s.progress
            val shown = s.copy(progress = 0f)
            if (shown != status) status = shown
            still = if (s == last) still + 1 else 0
            last = s
        }
    }

    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LoopPill(status, { progress.floatValue }) { vm.loop(LoopCommand.MAIN) }
            if (status.state != LoopState.EMPTY && status.state != LoopState.RECORDING) {
                val playing = status.state == LoopState.PLAYING || status.state == LoopState.OVERDUBBING
                Chip(if (playing) "STOP" else "PLAY", "loopPlayStop") { vm.loop(LoopCommand.PLAY_STOP) }
                Chip("UNDO", "loopUndo", enabled = status.canUndo) { vm.loop(LoopCommand.UNDO) }
                ClearChip { vm.loop(LoopCommand.CLEAR) }
            }
        }
        // On its own line so it fits narrow phones.
        val hint = hint(status)
        if (hint.isNotEmpty()) {
            Text(
                hint,
                style = MaterialTheme.typography.labelSmall,
                color = c.muted,
                maxLines = 1,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp).testTag("loopHint"),
            )
        }
    }
}

private fun hint(s: LoopStatus) = when (s.state) {
    LoopState.EMPTY -> ""
    LoopState.RECORDING -> "tap to loop"
    LoopState.PLAYING -> "tap to overdub"
    LoopState.OVERDUBBING -> "tap to stop overdub"
    LoopState.STOPPED -> ""
}

@Composable
private fun LoopPill(status: LoopStatus, progress: () -> Float, onClick: () -> Unit) {
    val c = LocalAppColors.current
    val filled = status.state == LoopState.RECORDING || status.state == LoopState.OVERDUBBING
    val label = when (status.state) {
        LoopState.EMPTY -> "LOOP"
        LoopState.RECORDING -> String.format(Locale.US, "REC %.1f", status.seconds)
        LoopState.PLAYING -> "PLAY"
        LoopState.OVERDUBBING -> "DUB"
        LoopState.STOPPED -> String.format(Locale.US, "%.1fs", status.seconds)
    }
    val description = when (status.state) {
        LoopState.EMPTY -> "Loop: record"
        LoopState.RECORDING -> "Recording loop, tap to start looping"
        LoopState.PLAYING -> "Loop playing, tap to overdub"
        LoopState.OVERDUBBING -> "Overdubbing, tap to stop"
        LoopState.STOPPED -> "Loop stopped, tap to play"
    }
    Box(
        Modifier
            .width(PillWidth)
            .shadow(if (filled) 0.dp else 2.dp, CardShape, ambientColor = Color.Black.copy(alpha = 0.25f), spotColor = Color.Black.copy(alpha = 0.25f))
            .clip(CardShape)
            .background(if (filled) c.accent else c.card)
            .drawBehind {
                // Playhead along the bottom edge.
                if (status.state == LoopState.PLAYING || status.state == LoopState.OVERDUBBING) {
                    val h = 3.dp.toPx()
                    drawRect(
                        color = if (filled) c.onAccent.copy(alpha = 0.6f) else c.accent,
                        topLeft = Offset(0f, size.height - h),
                        size = Size(size.width * progress(), h),
                    )
                }
            }
            .testTag("loop")
            .semantics { contentDescription = description }
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium, letterSpacing = 1.sp),
            color = if (filled) c.onAccent else c.onBackground,
            maxLines = 1,
        )
    }
}

@Composable
private fun Chip(text: String, tag: String, enabled: Boolean = true, accent: Boolean = false, onClick: () -> Unit) {
    val c = LocalAppColors.current
    Box(
        Modifier
            .height(32.dp)
            .alpha(if (enabled) 1f else 0.35f)
            .shadow(1.dp, CardShape, ambientColor = Color.Black.copy(alpha = 0.2f), spotColor = Color.Black.copy(alpha = 0.2f))
            .clip(CardShape)
            .background(c.card)
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(tag)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.8.sp, fontWeight = FontWeight.Medium),
            color = if (accent) c.accent else c.onBackground,
        )
    }
}

/** Clear needs a second tap within a few seconds, so a loop isn't lost by accident. */
@Composable
private fun ClearChip(onClear: () -> Unit) {
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(armed) {
        if (armed) {
            delay(2500)
            armed = false
        }
    }
    Chip(if (armed) "SURE?" else "CLEAR", "loopClear", accent = armed) {
        if (armed) {
            armed = false
            onClear()
        } else {
            armed = true
        }
    }
}

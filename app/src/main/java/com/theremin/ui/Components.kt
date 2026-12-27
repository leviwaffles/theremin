package com.theremin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.theremin.theme.LocalAppColors

val CardShape = RoundedCornerShape(8.dp)

/** Small uppercase heading above a card. */
@Composable
fun SectionTitle(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.2.sp, fontWeight = FontWeight.Medium),
        color = LocalAppColors.current.muted,
        modifier = Modifier.padding(start = 4.dp, top = 20.dp, bottom = 8.dp),
    )
}

/** A white (or dark grey) card with a very soft shadow. */
@Composable
fun SettingsCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalAppColors.current
    Column(
        modifier
            .fillMaxWidth()
            .shadow(
                elevation = if (c.isDark) 0.dp else 2.dp,
                shape = CardShape,
                ambientColor = Color.Black.copy(alpha = 0.18f),
                spotColor = Color.Black.copy(alpha = 0.18f),
            )
            .clip(CardShape)
            .background(c.card)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        content = content,
    )
}

@Composable
fun Label(text: String, value: String? = null) {
    val c = LocalAppColors.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = c.onBackground, modifier = Modifier.weight(1f))
        if (value != null) Text(value, style = MaterialTheme.typography.bodyMedium, color = c.muted)
    }
}

/** A row of equal-width options; the chosen one is filled with the accent. */
@Composable
fun <T> Segmented(label: String?, options: List<T>, selected: T, text: (T) -> String, tag: String, onSelect: (T) -> Unit) {
    val c = LocalAppColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (label != null) Label(label)
        Row(
            Modifier
                .fillMaxWidth()
                .clip(CardShape)
                .border(1.dp, c.divider, CardShape),
        ) {
            options.forEach { o ->
                val on = o == selected
                Box(
                    Modifier
                        .weight(1f)
                        .background(if (on) c.accent else Color.Transparent)
                        .clickable(role = Role.RadioButton) { onSelect(o) }
                        .testTag("${tag}_$o")
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text(o),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (on) c.onAccent else c.onBackground,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** Wrapping chips, for longer option lists like scales. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> Chips(label: String, options: List<T>, selected: T, text: (T) -> String, tag: String, onSelect: (T) -> Unit) {
    val c = LocalAppColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label(label)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { o ->
                val on = o == selected
                Box(
                    Modifier
                        .clip(CardShape)
                        .background(if (on) c.accent else Color.Transparent)
                        .border(1.dp, if (on) c.accent else c.divider, CardShape)
                        .clickable(role = Role.RadioButton) { onSelect(o) }
                        .testTag("${tag}_$o")
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(text(o), style = MaterialTheme.typography.labelLarge, color = if (on) c.onAccent else c.onBackground)
                }
            }
        }
    }
}

@Composable
fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    display: String,
    tag: String,
    enabled: Boolean = true,
    steps: Int = 0,
    onChange: (Float) -> Unit,
) {
    val c = LocalAppColors.current
    Column(Modifier.alpha(if (enabled) 1f else 0.4f)) {
        Label(label, display)
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            steps = steps,
            enabled = enabled,
            modifier = Modifier.testTag(tag).height(36.dp),
            colors = SliderDefaults.colors(
                thumbColor = c.accent,
                activeTrackColor = c.accent,
                inactiveTrackColor = c.divider.copy(alpha = 0.16f),
                activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent,
                disabledThumbColor = c.muted,
                disabledActiveTrackColor = c.muted,
            ),
        )
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, tag: String, detail: String? = null, onChange: (Boolean) -> Unit) {
    val c = LocalAppColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Switch) { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = c.onBackground)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = c.muted)
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            modifier = Modifier.testTag(tag),
            colors = SwitchDefaults.colors(
                checkedThumbColor = c.onAccent,
                checkedTrackColor = c.accent,
                checkedBorderColor = c.accent,
                uncheckedThumbColor = c.muted,
                uncheckedTrackColor = c.card,
                uncheckedBorderColor = c.muted.copy(alpha = 0.5f),
            ),
        )
    }
}

/** "−  A3  +" stepper. */
@Composable
fun Stepper(label: String, value: String, tag: String, canDown: Boolean, canUp: Boolean, onDown: () -> Unit, onUp: () -> Unit) {
    val c = LocalAppColors.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = c.onBackground, modifier = Modifier.weight(1f))
        StepButton("−", canDown, "${tag}_down", onDown)
        Text(
            value,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
            color = c.onBackground,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(64.dp).testTag("${tag}_value"),
        )
        StepButton("+", canUp, "${tag}_up", onUp)
    }
}

@Composable
private fun StepButton(text: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    val c = LocalAppColors.current
    Box(
        Modifier
            .size(36.dp)
            .clip(CardShape)
            .border(1.dp, c.divider, CardShape)
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(tag)
            .alpha(if (enabled) 1f else 0.3f),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.titleMedium, color = c.onBackground)
    }
}

@Composable
fun Swatch(color: Color, selected: Boolean, tag: String, onClick: () -> Unit) {
    val c = LocalAppColors.current
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .border(2.dp, if (selected) c.onBackground else Color.Transparent, CircleShape)
            .padding(4.dp)
            .clip(CircleShape)
            .background(color)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .testTag(tag),
    )
}

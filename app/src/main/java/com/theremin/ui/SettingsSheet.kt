package com.theremin.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.theremin.audio.Notes
import com.theremin.audio.Scale
import com.theremin.audio.Tail
import com.theremin.audio.Waveform
import com.theremin.settings.Fingers
import com.theremin.settings.Preset
import com.theremin.settings.SavedState
import com.theremin.settings.Settings
import com.theremin.settings.ThemeMode
import com.theremin.settings.ThemeSettings
import com.theremin.theme.LocalAppColors
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(vm: ThereminViewModel, saved: SavedState, launcherAccent: Color?, onDismiss: () -> Unit) {
    val c = LocalAppColors.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.background,
        contentWindowInsets = { WindowInsets(0) },
    ) {
        SettingsContent(vm, saved, launcherAccent)
    }
}

@Composable
fun SettingsContent(vm: ThereminViewModel, saved: SavedState, launcherAccent: Color?) {
    val s = saved.settings
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .testTag("settings"),
    ) {
        SoundCard(s, vm::update)
        PitchCard(s, vm::update)
        DisplayCard(s, vm::update)
        ThemeCard(s, launcherAccent, vm::update)
        PresetsCard(saved, vm)
        Spacer(Modifier.height(24.dp))
        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
    }
}

private typealias Update = ((Settings) -> Settings) -> Unit

private fun Waveform.label() = when (this) {
    Waveform.SINE -> "Sine"
    Waveform.SOFT_TRIANGLE -> "Triangle"
    Waveform.WARM -> "Warm"
    Waveform.SOFT_SAW -> "Saw"
}

private fun Tail.label() = when (this) {
    Tail.OFF -> "Off"
    Tail.ROOM -> "Room"
    Tail.ECHO -> "Echo"
}

@Composable
private fun SoundCard(s: Settings, update: Update) {
    val snd = s.sound
    fun set(f: (com.theremin.settings.SoundSettings) -> com.theremin.settings.SoundSettings) = update { it.copy(sound = f(it.sound)) }
    SectionTitle("Sound")
    SettingsCard {
        Segmented("Waveform", Waveform.entries, snd.waveform, { it.label() }, "wave") { w -> set { it.copy(waveform = w) } }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Segmented("Extra fingers", Fingers.entries, s.fingers, {
                when (it) {
                    Fingers.NOTES -> "Play notes"
                    Fingers.VIBRATO -> "Vibrato"
                }
            }, "fingers") { f -> update { it.copy(fingers = f) } }
            Text(
                when (s.fingers) {
                    Fingers.NOTES -> "Each finger plays its own note. With Hold on, lifted notes keep ringing: touch one to move it, tap it to stop it."
                    Fingers.VIBRATO -> "One note at a time. A second finger sets vibrato depth: higher is deeper."
                },
                style = MaterialTheme.typography.bodySmall,
                color = LocalAppColors.current.muted,
            )
        }
        SwitchRow("Auto vibrato", snd.autoVibrato, "autoVibrato") { v -> set { it.copy(autoVibrato = v) } }
        LabeledSlider("Vibrato rate", snd.vibratoRate, 3f..8f, String.format(Locale.US, "%.1f Hz", snd.vibratoRate), "vibRate") { v ->
            set { it.copy(vibratoRate = (v * 10).roundToInt() / 10f) }
        }
        LabeledSlider("Vibrato depth", snd.vibratoCents, 0f..50f, "${snd.vibratoCents.roundToInt()}¢", "vibDepth") { v ->
            set { it.copy(vibratoCents = v.roundToInt().toFloat()) }
        }
        LabeledSlider("Glide", snd.glideMs, 0f..500f, "${snd.glideMs.roundToInt()} ms", "glide") { v ->
            set { it.copy(glideMs = (v / 5).roundToInt() * 5f) }
        }
        Segmented("Tail", Tail.entries, snd.tail, { it.label() }, "tail") { t -> set { it.copy(tail = t) } }
    }
}

@Composable
private fun PitchCard(s: Settings, update: Update) {
    val p = s.pitch
    fun set(f: (com.theremin.settings.PitchSettings) -> com.theremin.settings.PitchSettings) = update { it.copy(pitch = f(it.pitch)) }
    SectionTitle("Pitch")
    SettingsCard {
        Segmented("Range · octaves", listOf(1, 2, 3, 4), p.octaves, { it.toString() }, "octaves") { o -> set { it.copy(octaves = o) } }
        Stepper(
            "Lowest note", Notes.name(p.root), "root",
            canDown = p.root > Notes.MIN_ROOT, canUp = p.root < Notes.MAX_ROOT,
            onDown = { set { it.copy(root = it.root - 1) } }, onUp = { set { it.copy(root = it.root + 1) } },
        )
        Chips("Scale", Scale.entries, p.scale, { it.label }, "scale") { sc -> set { it.copy(scale = sc) } }
        LabeledSlider(
            "Snap strength", p.snap, 0f..1f, "${(p.snap * 100).roundToInt()}%", "snap",
            enabled = p.scale != Scale.OFF,
        ) { v -> set { it.copy(snap = (v * 20).roundToInt() / 20f) } }
        LabeledSlider("A4 tuning", p.a4, 415f..466f, "${p.a4.roundToInt()} Hz", "a4", steps = 466 - 415 - 1) { v ->
            set { it.copy(a4 = v.roundToInt().toFloat()) }
        }
    }
}

@Composable
private fun DisplayCard(s: Settings, update: Update) {
    val d = s.display
    fun set(f: (com.theremin.settings.DisplaySettings) -> com.theremin.settings.DisplaySettings) = update { it.copy(display = f(it.display)) }
    SectionTitle("Display")
    SettingsCard {
        SwitchRow("Guide lines", d.guides, "guides") { v -> set { it.copy(guides = v) } }
        SwitchRow("Note labels", d.labels, "labels") { v -> set { it.copy(labels = v) } }
        SwitchRow("Haptics", d.haptics, "haptics", detail = "Light tick on each scale note while snapping") { v -> set { it.copy(haptics = v) } }
        Segmented("Dark mode", ThemeMode.entries, d.theme, {
            when (it) {
                ThemeMode.SYSTEM -> "System"
                ThemeMode.LIGHT -> "Light"
                ThemeMode.DARK -> "Dark"
            }
        }, "themeMode") { m -> set { it.copy(theme = m) } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ThemeCard(s: Settings, launcherAccent: Color?, update: Update) {
    val t = s.theme
    fun set(f: (ThemeSettings) -> ThemeSettings) = update { it.copy(theme = f(it.theme)) }
    val usingLauncher = t.matchLauncher && launcherAccent != null
    SectionTitle("Theme")
    SettingsCard {
        SwitchRow(
            "Match launcher accent", t.matchLauncher, "matchLauncher",
            detail = when {
                !t.matchLauncher -> "Use the accent from Themed Launcher"
                launcherAccent != null -> "Using the launcher's accent"
                else -> "Launcher not found, using the color below"
            },
        ) { v -> set { it.copy(matchLauncher = v) } }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Label("Accent")
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ThemeSettings.ACCENTS.forEach { argb ->
                    Swatch(
                        Color(argb),
                        selected = !usingLauncher && t.accent == argb,
                        tag = "accent_%08X".format(argb),
                    ) { set { it.copy(accent = argb, matchLauncher = false) } }
                }
            }
        }
    }
}

@Composable
private fun PresetsCard(saved: SavedState, vm: ThereminViewModel) {
    val c = LocalAppColors.current
    val s = saved.settings
    var naming by remember { mutableStateOf(false) }
    SectionTitle("Presets")
    SettingsCard {
        (Preset.BUILT_IN + saved.presets).forEach { p ->
            val custom = p !in Preset.BUILT_IN
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { vm.loadPreset(p) }
                    .testTag("preset_${p.name}")
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        p.name,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = if (p.matches(s)) c.accent else c.onBackground,
                    )
                    Text(describe(p), style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 1)
                }
                if (custom) {
                    TextButton(onClick = { vm.deletePreset(p) }, modifier = Modifier.testTag("delete_${p.name}")) {
                        Text("Delete", color = c.muted, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        if (!naming) {
            TextButton(onClick = { naming = true }, modifier = Modifier.testTag("savePreset")) {
                Text("+ Save current as preset", color = c.accent, style = MaterialTheme.typography.labelLarge)
            }
        } else {
            // Naming happens inline, so there's no dialog stacked on the sheet.
            var name by remember { mutableStateOf("") }
            val save = { if (name.isNotBlank()) { vm.savePreset(name); naming = false } }
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(24) },
                singleLine = true,
                placeholder = { Text("Preset name", color = c.muted) },
                textStyle = MaterialTheme.typography.bodyMedium,
                shape = CardShape,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() }),
                modifier = Modifier.fillMaxWidth().testTag("presetName"),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = c.accent,
                    unfocusedBorderColor = c.divider,
                    cursorColor = c.accent,
                    focusedTextColor = c.onBackground,
                    unfocusedTextColor = c.onBackground,
                ),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { naming = false }) { Text("Cancel", color = c.muted) }
                TextButton(onClick = save, enabled = name.isNotBlank(), modifier = Modifier.testTag("confirmSave")) {
                    Text("Save", color = if (name.isNotBlank()) c.accent else c.muted)
                }
            }
        }
    }
}

private fun describe(p: Preset): String {
    val wave = p.sound.waveform.label()
    val pitch = if (p.pitch.scale == Scale.OFF) "continuous" else "${p.pitch.scale.label.lowercase()} ${(p.pitch.snap * 100).roundToInt()}%"
    val extras = listOfNotNull(
        p.sound.tail.takeIf { it != Tail.OFF }?.label()?.lowercase(),
        "hold".takeIf { p.hold },
    )
    return (listOf(wave, pitch) + extras).joinToString(" · ")
}

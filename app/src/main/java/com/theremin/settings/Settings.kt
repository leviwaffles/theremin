package com.theremin.settings

import com.theremin.audio.Notes
import com.theremin.audio.Scale
import com.theremin.audio.Tail
import com.theremin.audio.Waveform
import kotlinx.serialization.Serializable

@Serializable
data class SoundSettings(
    val waveform: Waveform = Waveform.WARM,
    val vibratoRate: Float = 5.5f, // 3..8 Hz
    val vibratoCents: Float = 12f, // 0..50
    val autoVibrato: Boolean = true,
    val glideMs: Float = 40f, // 0..500
    val tail: Tail = Tail.OFF,
)

@Serializable
data class PitchSettings(
    val octaves: Int = 2, // 1..4
    val root: Int = Notes.DEFAULT_ROOT, // MIDI, C2..C5
    val scale: Scale = Scale.OFF,
    val snap: Float = 0.7f, // 0..1
    val a4: Float = 440f, // 415..466
)

enum class ThemeMode { SYSTEM, LIGHT, DARK }

@Serializable
data class DisplaySettings(
    val guides: Boolean = true,
    val labels: Boolean = true,
    val haptics: Boolean = true,
    val theme: ThemeMode = ThemeMode.SYSTEM,
)

@Serializable
data class ThemeSettings(
    /** ARGB of the picked accent. */
    val accent: Long = DEFAULT_ACCENT,
    val matchLauncher: Boolean = false,
) {
    companion object {
        const val DEFAULT_ACCENT = 0xFF051436
        val ACCENTS = listOf(
            0xFF051436, 0xFFC77398, 0xFF6C8EBF, 0xFF4F9A94, 0xFF9A86C2, 0xFFD9826B,
            0xFFB8923F, 0xFF6B7A8F, 0xFF8A4F7D, 0xFF36454F, 0xFF333333, 0xFF2F4A3A,
        )
    }
}

/** What fingers after the first do: play their own notes, or control vibrato depth. */
enum class Fingers { NOTES, VIBRATO }

/** Everything the app saves. */
@Serializable
data class Settings(
    val sound: SoundSettings = SoundSettings(),
    val pitch: PitchSettings = PitchSettings(),
    val display: DisplaySettings = DisplaySettings(),
    val theme: ThemeSettings = ThemeSettings(),
    val hold: Boolean = false,
    val fingers: Fingers = Fingers.NOTES,
)

/** A named sound: the Sound and Pitch groups plus Hold. Display and Theme stay as they are. */
@Serializable
data class Preset(
    val name: String,
    val sound: SoundSettings,
    val pitch: PitchSettings,
    val hold: Boolean = false,
) {
    fun applyTo(s: Settings) = s.copy(sound = sound, pitch = pitch.copy(a4 = s.pitch.a4), hold = hold)

    /** True when [s] currently sounds like this preset (tuning is personal, so it's ignored). */
    fun matches(s: Settings) = sound == s.sound && pitch.copy(a4 = s.pitch.a4) == s.pitch && hold == s.hold

    companion object {
        fun from(name: String, s: Settings) = Preset(name, s.sound, s.pitch, s.hold)

        val BUILT_IN = listOf(
            Preset(
                "Classic",
                SoundSettings(Waveform.WARM, vibratoRate = 5.5f, vibratoCents = 12f, autoVibrato = true, glideMs = 40f, tail = Tail.OFF),
                PitchSettings(scale = Scale.OFF),
            ),
            Preset(
                "Melody",
                SoundSettings(Waveform.SINE, vibratoRate = 5.8f, vibratoCents = 10f, autoVibrato = true, glideMs = 60f, tail = Tail.ROOM),
                PitchSettings(scale = Scale.MAJOR_PENTATONIC, snap = 0.7f),
            ),
            Preset(
                "Drone",
                SoundSettings(Waveform.WARM, vibratoRate = 4f, vibratoCents = 6f, autoVibrato = true, glideMs = 250f, tail = Tail.ROOM),
                PitchSettings(octaves = 1, root = 45, scale = Scale.OFF),
                hold = true,
            ),
        )
    }
}

@Serializable
data class SavedState(
    val settings: Settings = Settings(),
    val presets: List<Preset> = emptyList(),
)

package com.theremin.settings

import com.theremin.audio.Scale
import com.theremin.audio.Tail
import com.theremin.audio.Waveform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTest {
    @Test fun roundTrip() {
        val state = SavedState(
            Settings(
                sound = SoundSettings(Waveform.SOFT_SAW, 7f, 30f, false, 300f, Tail.ECHO),
                pitch = PitchSettings(4, 40, Scale.BLUES, 0.25f, 432f),
                display = DisplaySettings(guides = false, labels = false, haptics = false, theme = ThemeMode.DARK),
                theme = ThemeSettings(0xFF4F9A94, matchLauncher = true),
                hold = true,
            ),
            presets = listOf(Preset.from("Mine", Settings())),
        )
        assertEquals(state, DataStoreSettingsRepository.decode(DataStoreSettingsRepository.encode(state)))
    }

    @Test fun defaultsAreClassic() {
        val s = Settings()
        assertTrue(Preset.BUILT_IN.first { it.name == "Classic" }.matches(s))
        assertEquals(0xFF051436, s.theme.accent)
        assertEquals(440f, s.pitch.a4)
        assertEquals(57, s.pitch.root)
        assertEquals(2, s.pitch.octaves)
        assertEquals(Scale.OFF, s.pitch.scale)
        assertEquals(Waveform.WARM, s.sound.waveform)
    }

    @Test fun unknownOrBrokenDataFallsBack() {
        assertNull(DataStoreSettingsRepository.decode("not json"))
        val s = DataStoreSettingsRepository.decode("""{"settings":{"sound":{"waveform":"KAZOO"},"future":1}}""")!!
        assertEquals(Waveform.WARM, s.settings.sound.waveform)
    }

    @Test fun presetsKeepTuningAndDisplay() {
        val mine = Settings(pitch = PitchSettings(a4 = 432f), display = DisplaySettings(guides = false))
        val drone = Preset.BUILT_IN.first { it.name == "Drone" }
        val after = drone.applyTo(mine)
        assertEquals(432f, after.pitch.a4)
        assertFalse(after.display.guides)
        assertTrue(after.hold)
        assertEquals(Tail.ROOM, after.sound.tail)
        assertTrue(drone.matches(after))

        val melody = Preset.BUILT_IN.first { it.name == "Melody" }
        assertEquals(Scale.MAJOR_PENTATONIC, melody.pitch.scale)
        assertEquals(0.7f, melody.pitch.snap)
    }
}

package com.theremin.ui

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import com.theremin.audio.Instrument
import com.theremin.audio.LoopCommand
import com.theremin.audio.LoopState
import com.theremin.audio.LoopStatus
import com.theremin.audio.MAX_VOICES
import com.theremin.audio.Scale
import com.theremin.audio.Tail
import com.theremin.audio.Waveform
import com.theremin.settings.Fingers
import com.theremin.settings.InMemorySettingsRepository
import com.theremin.settings.PitchSettings
import com.theremin.settings.SavedState
import com.theremin.settings.Settings
import com.theremin.settings.ThemeMode
import com.theremin.settings.DisplaySettings
import com.theremin.settings.ThemeSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

class FakeInstrument : Instrument {
    val freqs = FloatArray(MAX_VOICES)
    val gates = BooleanArray(MAX_VOICES)
    /** Frequency and loudness of the voice set most recently. */
    var freq = 0f
    var amp = 0f
    /** True while any voice sounds. */
    val gate get() = gates.any { it }
    val sounding get() = gates.count { it }
    var vibrato: Float? = null
    var waveform: Waveform? = null
    var tail: Tail? = null
    var focusRequests = 0
    override var onFocusLost: (() -> Unit)? = null
    override fun setVoice(voice: Int, freq: Float, amp: Float) {
        freqs[voice] = freq; gates[voice] = true; this.freq = freq; this.amp = amp
    }
    override fun releaseVoice(voice: Int) { gates[voice] = false }
    override fun releaseAll() = gates.fill(false)
    override fun setFingerVibrato(cents: Float?) { vibrato = cents }
    override fun setSound(waveform: Waveform, vibratoRate: Float, vibratoCents: Float, autoVibrato: Boolean, glideMs: Float, tail: Tail) {
        this.waveform = waveform; this.tail = tail
    }
    override fun requestFocus() { focusRequests++ }
    override fun start() {}
    override fun stop() = releaseAll()

    val loopCommands = mutableListOf<LoopCommand>()
    var loop = LoopStatus()
    override fun loop(command: LoopCommand) {
        loopCommands += command
        val s = loop.state
        loop = when (command) {
            LoopCommand.MAIN -> when (s) {
                LoopState.EMPTY -> LoopStatus(LoopState.RECORDING, 1.2f)
                LoopState.RECORDING -> loop.copy(state = LoopState.PLAYING, seconds = 3.4f, progress = 0.4f)
                LoopState.PLAYING -> loop.copy(state = LoopState.OVERDUBBING, canUndo = true)
                LoopState.OVERDUBBING, LoopState.STOPPED -> loop.copy(state = LoopState.PLAYING)
            }
            LoopCommand.PLAY_STOP -> loop.copy(state = if (s == LoopState.STOPPED) LoopState.PLAYING else LoopState.STOPPED)
            LoopCommand.UNDO -> loop.copy(canUndo = false)
            LoopCommand.CLEAR -> LoopStatus()
            LoopCommand.HALT -> loop
        }
    }
    override fun loopStatus() = loop
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w891dp-h411dp-xxhdpi")
class UiTest {
    @get:Rule val compose = createComposeRule()

    private val fake = FakeInstrument()

    private fun launch(settings: Settings = Settings(), startWithSettings: Boolean = false): ThereminViewModel {
        val vm = ThereminViewModel(InMemorySettingsRepository(SavedState(settings)), fake)
        compose.setContent { ThereminApp(vm, startWithSettings) }
        compose.waitUntil { vm.loaded }
        compose.waitForIdle()
        return vm
    }

    @Test fun touchPlaysAndLiftReleases() {
        launch()
        compose.onNodeWithTag("surface").performTouchInput { down(Offset(width / 2f, height * 0.2f)) }
        assertTrue(fake.gate)
        assertTrue(fake.amp > 0.5f)
        assertEquals(1, fake.focusRequests)
        compose.onNodeWithText("Hz", substring = true).assertExists()
        compose.onNodeWithTag("surface").performTouchInput { up() }
        assertFalse(fake.gate)
    }

    @Test fun leftIsLowRightIsHigh() {
        launch()
        compose.onNodeWithTag("surface").performTouchInput { down(Offset(width * 0.1f, height / 2f)) }
        val low = fake.freq
        compose.onNodeWithTag("surface").performTouchInput { moveTo(Offset(width * 0.9f, height / 2f)) }
        assertTrue(fake.freq > low * 2.5f)
        compose.onNodeWithTag("surface").performTouchInput { up() }
    }

    @Test fun eachFingerPlaysItsOwnNote() {
        launch()
        compose.onNodeWithTag("surface").performTouchInput {
            down(0, Offset(width * 0.2f, height / 2f))
            down(1, Offset(width * 0.5f, height / 2f))
            down(2, Offset(width * 0.8f, height / 2f))
        }
        assertEquals(3, fake.sounding)
        // Moving one finger leaves the others where they are.
        val before = fake.freqs.copyOf()
        compose.onNodeWithTag("surface").performTouchInput { moveTo(1, Offset(width * 0.6f, height / 2f)) }
        assertEquals(before[0], fake.freqs[0])
        assertEquals(before[2], fake.freqs[2])
        assertTrue(fake.freqs[1] > before[1])
        compose.onNodeWithText("·", substring = true).assertExists() // chord shown in the readout
        compose.onNodeWithTag("surface").performTouchInput { up(1) }
        assertEquals(2, fake.sounding)
        compose.onNodeWithTag("surface").performTouchInput { up(0); up(2) }
        assertFalse(fake.gate)
    }

    @Test fun holdKeepsLiftedNotesWhileOthersMove() {
        val vm = launch(Settings(hold = true))
        val a = Offset(300f, 400f)
        compose.onNodeWithTag("surface").performTouchInput {
            down(0, a)
            moveTo(0, a + Offset(40f, 0f)) // a real press, not a tap
            up(0)
        }
        assertEquals(1, fake.sounding)
        val held = fake.freq
        // A second finger plays and moves while the first note keeps ringing.
        compose.onNodeWithTag("surface").performTouchInput {
            down(1, Offset(width * 0.8f, height * 0.3f))
            moveTo(1, Offset(width * 0.9f, height * 0.3f))
        }
        assertEquals(2, fake.sounding)
        assertEquals(held, fake.freqs[0])
        compose.onNodeWithTag("surface").performTouchInput { up(1) }
        assertEquals(2, fake.sounding) // both held now
        assertEquals(2, vm.play.voices.count { it.held })

        // Touching a held note picks it up: dragging it changes that note, not a new one.
        compose.onNodeWithTag("surface").performTouchInput {
            down(2, a + Offset(40f, 0f))
            moveTo(2, a + Offset(240f, 0f))
            up(2)
        }
        assertEquals(2, fake.sounding)
        assertTrue(fake.freqs[0] > held)

        // A quick tap on a held note stops just that one.
        compose.onNodeWithTag("surface").performTouchInput { down(3, a + Offset(240f, 0f)); up(3) }
        assertEquals(1, fake.sounding)
        assertFalse(fake.gates[0])

        // Hold off lets the rest go.
        compose.onNodeWithTag("hold").performClick()
        assertFalse(fake.gate)
    }

    @Test fun looperButtons() {
        launch()
        val loop = compose.onNodeWithTag("loop")
        loop.performClick()
        compose.onNodeWithText("REC 1.2").assertExists()
        compose.onNodeWithText("tap to loop").assertExists()
        assertEquals(1, fake.focusRequests)
        loop.performClick()
        compose.onNodeWithText("PLAY").assertExists()
        compose.onNodeWithText("tap to overdub").assertExists()
        loop.performClick()
        compose.onNodeWithText("DUB").assertExists()
        compose.onNodeWithTag("loopUndo").performClick()
        assertEquals(LoopCommand.UNDO, fake.loopCommands.last())
        compose.onNodeWithTag("loopPlayStop").performClick()
        compose.onNodeWithText("3.4s").assertExists()
        // Clear takes two taps.
        compose.onNodeWithTag("loopClear").performClick()
        assertEquals(LoopCommand.PLAY_STOP, fake.loopCommands.last())
        compose.onNodeWithText("SURE?").assertExists()
        compose.onNodeWithTag("loopClear").performClick()
        assertEquals(LoopCommand.CLEAR, fake.loopCommands.last())
        compose.onNodeWithText("LOOP").assertExists()
    }

    @Test fun secondFingerSetsVibratoInVibratoMode() {
        launch(Settings(fingers = Fingers.VIBRATO))
        compose.onNodeWithTag("surface").performTouchInput {
            down(0, Offset(width * 0.3f, height / 2f))
            down(1, Offset(width * 0.8f, height * 0.1f))
        }
        assertTrue((fake.vibrato ?: 0f) > 40f)
        compose.onNodeWithTag("surface").performTouchInput { up(1) }
        assertEquals(null, fake.vibrato)
        assertTrue(fake.gate)
        compose.onNodeWithTag("surface").performTouchInput { up(0) }
        assertFalse(fake.gate)
    }

    @Test fun holdKeepsTheNoteUntilTurnedOff() {
        val vm = launch()
        compose.onNodeWithTag("hold").performClick()
        assertTrue(vm.settings.hold)
        compose.onNodeWithTag("surface").performTouchInput { down(center); up() }
        assertTrue(fake.gate)
        compose.onNodeWithTag("hold").performClick()
        assertFalse(fake.gate)
    }

    @Test fun settingsChangeTheSound() {
        val vm = launch(startWithSettings = true)
        compose.onNodeWithTag("wave_SOFT_SAW").performScrollTo().performClick()
        assertEquals(Waveform.SOFT_SAW, fake.waveform)
        compose.onNodeWithTag("tail_ECHO").performScrollTo().performClick()
        assertEquals(Tail.ECHO, fake.tail)
        compose.onNodeWithTag("scale_BLUES").performScrollTo().performClick()
        assertEquals(Scale.BLUES, vm.settings.pitch.scale)
        compose.onNodeWithTag("root_up").performScrollTo().performClick()
        compose.onNodeWithTag("root_value").assertTextContains("A#3")
    }

    @Test fun savesAndLoadsPresets() {
        val vm = launch(startWithSettings = true)
        compose.onNodeWithTag("preset_Melody").performScrollTo().performClick()
        assertEquals(Scale.MAJOR_PENTATONIC, vm.settings.pitch.scale)
        compose.onNodeWithTag("savePreset").performScrollTo().performClick()
        compose.onNodeWithTag("presetName").performTextInput("Spooky")
        compose.onNodeWithTag("confirmSave").performScrollTo().performClick()
        assertEquals(listOf("Spooky"), vm.state.value.presets.map { it.name })
        compose.onNodeWithTag("preset_Classic").performScrollTo().performClick()
        assertEquals(Scale.OFF, vm.settings.pitch.scale)
        compose.onNodeWithTag("preset_Spooky").performScrollTo().performClick()
        assertEquals(Scale.MAJOR_PENTATONIC, vm.settings.pitch.scale)
        compose.onNodeWithTag("delete_Spooky").performScrollTo().performClick()
        assertTrue(vm.state.value.presets.isEmpty())
    }

    @Test fun losingFocusStopsHold() {
        val vm = launch(Settings(hold = true))
        compose.onNodeWithTag("surface").performTouchInput { down(center); up() }
        fake.releaseAll()
        fake.onFocusLost!!.invoke()
        compose.waitForIdle()
        assertFalse(vm.settings.hold)
        assertFalse(vm.play.sounding)
    }
}

/**
 * Renders screens to PNGs for a visual check. Only runs with -Pscreenshots, e.g.
 * `gradlew testDebugUnitTest -Pscreenshots --tests "*ScreenshotTest*"`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w891dp-h411dp-xxhdpi")
class ScreenshotTest {
    @get:Rule val compose = createComposeRule()
    private val out = File(System.getProperty("screenshotDir") ?: "build/screenshots")

    private fun enabled() = assumeTrue(System.getProperty("screenshots") != null)

    private fun shot(name: String) {
        compose.waitForIdle()
        out.mkdirs()
        val bmp = compose.onRoot().captureToImage().asAndroidBitmap()
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun launch(settings: Settings, startWithSettings: Boolean = false) {
        val vm = ThereminViewModel(InMemorySettingsRepository(SavedState(settings)), FakeInstrument())
        compose.setContent { ThereminApp(vm, startWithSettings) }
        compose.waitUntil { vm.loaded }
    }

    @Test fun playingLight() {
        enabled()
        launch(Settings(pitch = PitchSettings(scale = Scale.MAJOR_PENTATONIC), display = DisplaySettings(theme = ThemeMode.LIGHT)))
        compose.onNodeWithTag("surface").performTouchInput { down(Offset(width * 0.42f, height * 0.35f)) }
        shot("1-play-light")
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    fun loopPlayingPortrait() {
        enabled()
        val fake = FakeInstrument().apply { loop = LoopStatus(LoopState.PLAYING, 6.3f, 0.62f, canUndo = true) }
        val vm = ThereminViewModel(InMemorySettingsRepository(SavedState(Settings(display = DisplaySettings(theme = ThemeMode.LIGHT)))), fake)
        compose.setContent { ThereminApp(vm) }
        compose.waitUntil { vm.loaded }
        compose.onNodeWithTag("surface").performTouchInput { down(Offset(width * 0.55f, height * 0.4f)) }
        shot("9-loop-playing")
    }

    @Test fun heldChordDark() {
        enabled()
        launch(Settings(hold = true, display = DisplaySettings(theme = ThemeMode.DARK)))
        compose.onNodeWithTag("surface").performTouchInput {
            down(0, Offset(width * 0.25f, height * 0.6f)); moveBy(0, Offset(10f, 0f)); up(0)
            down(1, Offset(width * 0.45f, height * 0.45f)); moveBy(1, Offset(10f, 0f)); up(1)
            down(2, Offset(width * 0.7f, height * 0.3f))
        }
        shot("8-held-chord-dark")
    }

    @Test fun playingDark() {
        enabled()
        launch(Settings(display = DisplaySettings(theme = ThemeMode.DARK), theme = ThemeSettings(0xFFC77398)))
        compose.onNodeWithTag("surface").performTouchInput { down(Offset(width * 0.63f, height * 0.25f)) }
        shot("2-play-dark")
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    fun portraitFourOctaves() {
        enabled()
        launch(Settings(pitch = PitchSettings(octaves = 4, root = 36), display = DisplaySettings(theme = ThemeMode.LIGHT)))
        shot("3-portrait-4oct")
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    fun settingsSheet() {
        enabled()
        launch(Settings(display = DisplaySettings(theme = ThemeMode.LIGHT)), startWithSettings = true)
        shot("4-settings-top")
        compose.onNodeWithTag("a4").performScrollTo()
        shot("5-settings-pitch")
        compose.onNodeWithTag("savePreset").performScrollTo()
        shot("6-settings-theme-presets")
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    fun settingsSheetDark() {
        enabled()
        launch(Settings(display = DisplaySettings(theme = ThemeMode.DARK)), startWithSettings = true)
        shot("7-settings-dark")
    }
}

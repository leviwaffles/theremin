package com.theremin.ui

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.theremin.audio.Instrument
import com.theremin.audio.LoopCommand
import com.theremin.audio.LoopStatus
import com.theremin.audio.MAX_VOICES
import com.theremin.audio.Notes
import com.theremin.audio.PitchMap
import com.theremin.audio.ThereminEngine
import com.theremin.settings.DataStoreSettingsRepository
import com.theremin.settings.Fingers
import com.theremin.settings.PitchSettings
import com.theremin.settings.Preset
import com.theremin.settings.SavedState
import com.theremin.settings.Settings
import com.theremin.settings.SettingsRepository
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One note on the surface. Positions are 0..1, y measured from the bottom. */
@Immutable
data class VoiceState(
    val x: Float = 0.5f,
    val y: Float = 0f,
    val amp: Float = 0f,
    /** Output pitch as fractional MIDI, or null if this voice hasn't played yet. */
    val midi: Double? = null,
    val freq: Float = 0f,
    /** A finger is on it. */
    val touching: Boolean = false,
    /** Hold is keeping it going after its finger lifted. */
    val held: Boolean = false,
) {
    val sounding get() = touching || held
}

/** Every voice slot (always [MAX_VOICES] of them) plus the one touched most recently. */
@Immutable
data class PlayState(
    val voices: List<VoiceState> = List(MAX_VOICES) { VoiceState() },
    val last: Int = -1,
) {
    val sounding get() = voices.any { it.sounding }
    val lead: VoiceState? get() = voices.getOrNull(last)?.takeIf { it.midi != null }
    /** The other sounding notes, low to high, for the readout. */
    val others: List<Double> get() = voices.filterIndexed { i, v -> i != last && v.sounding && v.midi != null }.mapNotNull { it.midi }.sorted()
}

class ThereminViewModel(
    private val repo: SettingsRepository,
    private val instrument: Instrument,
) : ViewModel() {

    private val saved = MutableStateFlow(SavedState())
    val state: StateFlow<SavedState> = saved

    var loaded by mutableStateOf(false)
        private set

    var play by mutableStateOf(PlayState())
        private set

    private var pitchMap = mapFor(PitchSettings())
    /** Per voice: nearest scale note last time, for the haptic tick. */
    private val nearest = IntArray(MAX_VOICES) { -1 }
    /** Per voice: when it started, so the oldest held note is reused first when all are busy. */
    private val startedAt = LongArray(MAX_VOICES)
    private var clock = 0L

    val settings: Settings get() = saved.value.settings

    init {
        instrument.onFocusLost = {
            // Another app took over the speaker: stop everything and turn Hold off.
            silenceAll()
            if (settings.hold) update { it.copy(hold = false) }
        }
        viewModelScope.launch {
            saved.value = repo.load()
            loaded = true
            applySettings(settings)
            @OptIn(FlowPreview::class)
            saved.drop(1).debounce(400).collect { repo.save(it) }
        }
        applySettings(settings)
    }

    // ---- Settings and presets ----

    fun update(transform: (Settings) -> Settings) {
        val before = settings
        saved.update { it.copy(settings = transform(it.settings)) }
        val after = settings
        applySettings(after)
        // Hold off, or back to one note at a time: let go of the held notes.
        if ((before.hold && !after.hold) || (before.fingers != after.fingers)) releaseHeld()
    }

    fun savePreset(name: String) {
        val clean = name.trim().take(24)
        if (clean.isEmpty()) return
        saved.update { s ->
            val preset = Preset.from(clean, s.settings)
            val others = s.presets.filterNot { it.name.equals(clean, ignoreCase = true) }
            s.copy(presets = others + preset)
        }
    }

    fun loadPreset(p: Preset) = update { p.applyTo(it) }

    fun deletePreset(p: Preset) = saved.update { s -> s.copy(presets = s.presets - p) }

    private fun applySettings(s: Settings) {
        val snd = s.sound
        instrument.setSound(snd.waveform, snd.vibratoRate, snd.vibratoCents, snd.autoVibrato, snd.glideMs, snd.tail)
        val p = s.pitch
        if (p.root != pitchMap.root || p.octaves != pitchMap.octaves || p.scale != pitchMap.scale || p.snap != pitchMap.snap) {
            pitchMap = mapFor(p)
            nearest.fill(-1)
        }
        // Re-tune sounding notes right away when range, scale or tuning change.
        if (play.sounding) {
            setVoices { i, v -> if (v.sounding) sound(i, v.x, v.y).let { (m, f) -> v.copy(midi = m, freq = f) } else v }
        }
    }

    private fun mapFor(p: PitchSettings) = PitchMap(p.root, p.octaves, p.scale, p.snap)

    val map: PitchMap get() = pitchMap

    // ---- Playing ----

    /** How many notes can sound at once: one per finger, or a single note in vibrato mode. */
    private val voiceLimit get() = if (settings.fingers == Fingers.NOTES) MAX_VOICES else 1

    /**
     * The held note nearest to (x, y) within the given radii (fractions of the surface),
     * so a finger landing on it can pick it up. Null if there's none.
     */
    fun heldAt(x: Float, y: Float, radiusX: Float, radiusY: Float): Int? =
        play.voices.withIndex()
            .filter { (_, v) -> v.held }
            .map { (i, v) -> i to sq((v.x - x) / radiusX) + sq((v.y - y) / radiusY) }
            .filter { it.second <= 1f }
            .minByOrNull { it.second }?.first

    private fun sq(f: Float) = f * f

    /**
     * A finger went down. Picks up the held note [grab] if given, else takes a free voice
     * (or the oldest held one when all are busy). Returns the voice, or -1 if none is free.
     */
    fun fingerDown(x: Float, yFromBottom: Float, grab: Int? = null): Int {
        val voices = play.voices
        val limit = voiceLimit
        val slot = grab?.takeIf { it < limit && voices[it].held }
            ?: (0 until limit).firstOrNull { !voices[it].sounding }
            ?: (0 until limit).filter { voices[it].held }.minByOrNull { startedAt[it] }
            ?: return -1
        if (!play.sounding) instrument.requestFocus()
        if (!voices[slot].held) startedAt[slot] = ++clock
        nearest[slot] = -1
        move(slot, x, yFromBottom)
        return slot
    }

    /**
     * A finger moved. Returns true when its note crossed onto a new scale note, so the UI
     * can tick (only while snapping to a scale).
     */
    fun fingerMove(voice: Int, x: Float, yFromBottom: Float): Boolean {
        if (voice !in 0 until MAX_VOICES) return false
        return move(voice, x, yFromBottom)
    }

    private fun move(voice: Int, x: Float, yFromBottom: Float): Boolean {
        val mapped = pitchMap.map(x)
        val (midi, freq) = sound(voice, x, yFromBottom, mapped.midi)
        val crossed = mapped.nearest >= 0 && nearest[voice] >= 0 && mapped.nearest != nearest[voice]
        nearest[voice] = mapped.nearest
        val v = VoiceState(x, yFromBottom, PitchMap.volume(yFromBottom), midi, freq, touching = true, held = false)
        play = PlayState(play.voices.toMutableList().also { it[voice] = v }, last = voice)
        return crossed && settings.pitch.snap > 0f
    }

    /**
     * A finger lifted. With Hold on the note keeps sounding, unless the finger was a
     * quick [tap] on a note that was already held: that lets just that note go.
     */
    fun fingerUp(voice: Int, tap: Boolean = false, wasHeld: Boolean = false) {
        if (voice !in 0 until MAX_VOICES) return
        val v = play.voices[voice]
        val keep = settings.hold && v.amp > 0f && !(tap && wasHeld)
        if (!keep) instrument.releaseVoice(voice)
        nearest[voice] = -1
        setVoices { i, s -> if (i == voice) s.copy(touching = false, held = keep) else s }
    }

    /** Sends one voice's position to the engine; returns the pitch (MIDI) and frequency it plays. */
    private fun sound(voice: Int, x: Float, yFromBottom: Float, midi: Double = pitchMap.map(x).midi): Pair<Double, Float> {
        val freq = Notes.freq(midi, settings.pitch.a4)
        instrument.setVoice(voice, freq, PitchMap.volume(yFromBottom))
        return midi to freq
    }

    private fun releaseHeld() {
        play.voices.forEachIndexed { i, v -> if (v.held) instrument.releaseVoice(i) }
        setVoices { _, v -> v.copy(held = false) }
    }

    private fun silenceAll() {
        instrument.releaseAll()
        setVoices { _, v -> v.copy(touching = false, held = false) }
    }

    private inline fun setVoices(f: (Int, VoiceState) -> VoiceState) {
        play = play.copy(voices = play.voices.mapIndexed { i, v -> f(i, v) })
    }

    /** Second finger in vibrato mode: higher = deeper vibrato (0..50 cents). Null when it lifts. */
    fun vibratoFinger(yFromBottom: Float?) =
        instrument.setFingerVibrato(yFromBottom?.let { it.coerceIn(0f, 1f) * MAX_FINGER_VIBRATO })

    fun toggleHold() = update { it.copy(hold = !it.hold) }

    // ---- Looper ----

    /** Bumped on every looper press (and on returning to the app) so the UI re-reads the looper. */
    var loopPoll by mutableIntStateOf(0)
        private set

    fun loop(command: LoopCommand) {
        loopPoll++
        // Recording or playing a loop is playing audio, so ask for focus like a note does.
        if (command == LoopCommand.MAIN || command == LoopCommand.PLAY_STOP) instrument.requestFocus()
        instrument.loop(command)
    }

    fun loopStatus(): LoopStatus = instrument.loopStatus()

    // ---- Lifecycle ----

    fun onForeground() {
        instrument.start()
        loopPoll++
    }

    fun onBackground() {
        instrument.stop()
        silenceAll()
        viewModelScope.launch { repo.save(saved.value) }
    }

    override fun onCleared() = instrument.stop()

    companion object {
        const val MAX_FINGER_VIBRATO = 50f

        val Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY]!!
                ThereminViewModel(DataStoreSettingsRepository(app), ThereminEngine(app))
            }
        }
    }
}

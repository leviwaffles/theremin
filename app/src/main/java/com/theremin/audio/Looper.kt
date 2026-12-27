package com.theremin.audio

import kotlin.math.min
import kotlin.math.roundToInt

enum class LoopState { EMPTY, RECORDING, PLAYING, OVERDUBBING, STOPPED }

/** Buttons on the looper, sent from the UI and applied on the audio thread between blocks. */
enum class LoopCommand {
    /** The LOOP button: record → close the loop → overdub on/off; plays a stopped loop. */
    MAIN,
    PLAY_STOP,
    UNDO,
    CLEAR,
    /** App going to the background: close or drop the recording, stop playback. */
    HALT,
}

data class LoopStatus(
    val state: LoopState = LoopState.EMPTY,
    /** Recorded length so far (while recording) or the loop's length, to 0.1 s. */
    val seconds: Float = 0f,
    /** Playback position 0..1. */
    val progress: Float = 0f,
    val canUndo: Boolean = false,
)

/**
 * An audio looper. It records the live output, then plays it back in a loop while new
 * playing is optionally overdubbed on top.
 *
 * - The loop point is seamless: the live sound right after closing the loop is crossfaded
 *   into the loop's first 20 ms, so the end flows into the start.
 * - Playback and overdub switch on and off with short fades, so nothing clicks.
 * - The most recent overdub is kept as a separate layer so it can be undone. Undo runs
 *   ahead of the playhead in chunks, so it never stalls the audio thread.
 *
 * Buffers are allocated by [allocate] (on the UI thread, the first time the looper is
 * used), not in the audio thread. Everything else runs on the audio thread.
 */
class Looper(private val sampleRate: Int, maxSeconds: Int = 60) {
    val capacity = sampleRate * maxSeconds

    private var buf = FloatArray(0)
    private var layer = FloatArray(0)

    fun allocate() {
        if (buf.isEmpty()) {
            buf = FloatArray(capacity)
            layer = FloatArray(capacity)
        }
    }

    var state = LoopState.EMPTY
        private set
    private var length = 0
    private var pos = 0
    private var closeRequested = false

    private val seamLen = (0.02f * sampleRate).toInt()
    private val minLen = (0.25f * sampleRate).toInt()
    private var seam = 0

    private val playGain = Smoother(0f)
    private val dubGain = Smoother(0f)
    private val fadeCoef = onePoleCoef(6f, sampleRate)

    // The most recent overdub: positions [layerStart, layerStart + layerCount) around the loop.
    private var layerStart = 0
    private var layerCount = 0
    private var hasLayer = false
    private var undoPending = false
    private var undoCursor = -1
    private var undoBase = 0

    private var clearPending = false

    /** True while the looper makes or records sound, so the engine mustn't idle. */
    val busy: Boolean
        get() = state == LoopState.RECORDING || state == LoopState.PLAYING ||
            state == LoopState.OVERDUBBING || playGain.value > 1e-4f || undoCursor >= 0

    // Published for the UI once per block.
    @Volatile private var shownState = LoopState.EMPTY
    @Volatile private var shownSeconds = 0f
    @Volatile private var shownProgress = 0f
    @Volatile private var shownCanUndo = false

    fun status() = LoopStatus(shownState, shownSeconds, shownProgress, shownCanUndo)

    private val undoBusy get() = undoPending || undoCursor >= 0

    fun command(c: LoopCommand) {
        when (c) {
            LoopCommand.MAIN -> when (state) {
                LoopState.EMPTY -> if (buf.isNotEmpty()) startRecording()
                LoopState.RECORDING -> if (length >= minLen) close() else closeRequested = true
                LoopState.PLAYING -> if (!undoBusy) startOverdub()
                LoopState.OVERDUBBING -> state = LoopState.PLAYING
                LoopState.STOPPED -> play()
            }
            LoopCommand.PLAY_STOP -> when (state) {
                LoopState.PLAYING, LoopState.OVERDUBBING -> state = LoopState.STOPPED
                LoopState.STOPPED -> play()
                LoopState.RECORDING -> if (length >= minLen) { close(); state = LoopState.STOPPED } else reset()
                LoopState.EMPTY -> {}
            }
            LoopCommand.UNDO -> if (hasLayer && !undoBusy) {
                if (state == LoopState.OVERDUBBING) state = LoopState.PLAYING
                undoPending = true
            }
            LoopCommand.CLEAR -> when (state) {
                LoopState.EMPTY -> {}
                LoopState.RECORDING -> reset() // nothing is playing back yet, so no fade is needed
                else -> { state = LoopState.STOPPED; clearPending = true }
            }
            LoopCommand.HALT -> when (state) {
                LoopState.RECORDING -> if (length >= minLen) { close(); state = LoopState.STOPPED } else reset()
                LoopState.PLAYING, LoopState.OVERDUBBING -> state = LoopState.STOPPED
                else -> {}
            }
        }
    }

    private fun startRecording() {
        state = LoopState.RECORDING
        length = 0
        closeRequested = false
        hasLayer = false
    }

    private fun close() {
        state = LoopState.PLAYING
        pos = 0
        seam = min(seamLen, length / 2)
        closeRequested = false
        playGain.value = 1f // the seam itself fades the loop in
    }

    private fun play() {
        pos = 0
        state = LoopState.PLAYING
    }

    private fun startOverdub() {
        state = LoopState.OVERDUBBING
        layerStart = pos
        layerCount = 0
        hasLayer = true
    }

    private fun reset() {
        state = LoopState.EMPTY
        length = 0
        pos = 0
        seam = 0
        hasLayer = false
        clearPending = false
        playGain.value = 0f
        dubGain.value = 0f
    }

    /** Runs once per audio block, before [process]: carries on any undo in progress. */
    fun beginBlock() {
        if (undoPending && dubGain.value < 1e-5f) {
            undoPending = false
            undoCursor = 0
            undoBase = pos
        }
        if (undoCursor >= 0 && length > 0) {
            val end = min(length, undoCursor + UNDO_CHUNK)
            for (k in undoCursor until end) {
                val i = (undoBase + k) % length
                if (inLayer(i)) buf[i] -= layer[i]
            }
            undoCursor = end
            if (end >= length) {
                undoCursor = -1
                hasLayer = false
            }
        }
    }

    private fun inLayer(i: Int) = layerCount >= length || Math.floorMod(i - layerStart, length) < layerCount

    /** Feeds one live sample in; returns the loop's sample to add to the output. */
    fun process(live: Float): Float {
        when (state) {
            LoopState.EMPTY -> return 0f
            LoopState.RECORDING -> {
                buf[length++] = live
                if (length >= capacity || (closeRequested && length >= minLen)) close()
                return 0f
            }
            else -> {}
        }
        val playing = state == LoopState.PLAYING || state == LoopState.OVERDUBBING
        val g = playGain.next(if (playing) 1f else 0f, fadeCoef)
        if (!playing && g < 1e-4f) {
            stopped()
            return 0f
        }

        val p = pos
        var out = buf[p]
        if (seam > 0) {
            // Loop point: what's heard is the loop fading in; what's stored also blends in the
            // live sound that followed the loop's end, so the next pass flows end-to-start.
            val w = (seamLen - seam).toFloat() / seamLen
            out *= w
            buf[p] = buf[p] * w + live * (1f - w)
            seam--
        }
        val d = dubGain.next(if (state == LoopState.OVERDUBBING) 1f else 0f, fadeCoef)
        if (d > 1e-5f) {
            val add = live * d
            buf[p] += add
            if (layerCount < length) layer[p] = add else layer[p] += add
            layerCount++
        }
        pos = if (p + 1 >= length) 0 else p + 1
        return out * g
    }

    /** Playback has faded out completely. */
    private fun stopped() {
        playGain.value = 0f
        dubGain.value = 0f
        // Stopped during the seam: finish it as a plain fade-in.
        while (seam > 0) {
            buf[pos] *= (seamLen - seam).toFloat() / seamLen
            pos = if (pos + 1 >= length) 0 else pos + 1
            seam--
        }
        pos = 0
        if (clearPending) reset()
    }

    /** Publishes the state for the UI; called once per block. */
    fun publish() {
        shownState = state
        shownSeconds = (length * 10f / sampleRate).roundToInt() / 10f
        shownProgress = if (length > 0 && state != LoopState.RECORDING) pos.toFloat() / length else 0f
        shownCanUndo = hasLayer && !undoBusy && state != LoopState.EMPTY && state != LoopState.RECORDING
    }

    private companion object {
        const val UNDO_CHUNK = 32_768
    }
}

package com.theremin.audio

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class Tail { OFF, ROOM, ECHO }

/** Fingers plus held notes the synth can play at once. */
const val MAX_VOICES = 8

/**
 * Everything the synth reads each block. The engine copies its shared copy into one of
 * these before rendering, so a block never sees half an update.
 */
class Controls {
    /** Per voice: target pitch in Hz. */
    val freq = FloatArray(MAX_VOICES) { 220f }
    /** Per voice: target loudness 0..1 (already shaped by the volume curve). */
    val amp = FloatArray(MAX_VOICES)
    /** Per voice: true while a finger is on it or Hold is sustaining it. */
    val gate = BooleanArray(MAX_VOICES)
    /** Second-finger vibrato depth in cents, or a negative value when there's no vibrato finger. */
    var fingerVibratoCents = -1f
    var waveform = Waveform.SINE
    var vibratoRate = 5.5f
    var vibratoCents = 12f
    var autoVibrato = true
    var glideMs = 40f
    var tail = Tail.OFF
    /** Audio-focus ducking: 1 = normal, 0 = muted. */
    var duck = 1f

    fun anyGate(): Boolean = gate.any { it }

    /** Convenience for one voice. */
    fun voice(i: Int, freq: Float, amp: Float, gate: Boolean) {
        this.freq[i] = freq
        this.amp[i] = amp
        this.gate[i] = gate
    }

    fun copyFrom(o: Controls) {
        o.freq.copyInto(freq); o.amp.copyInto(amp); o.gate.copyInto(gate)
        fingerVibratoCents = o.fingerVibratoCents
        waveform = o.waveform; vibratoRate = o.vibratoRate; vibratoCents = o.vibratoCents
        autoVibrato = o.autoVibrato; glideMs = o.glideMs; tail = o.tail; duck = o.duck
    }
}

/** One note: its own oscillator and smoothed pitch, loudness and envelope. */
private class Voice(sampleRate: Int) {
    val osc = Oscillator(sampleRate)
    val pitch = Smoother(ln(220f)) // natural log of Hz
    val amp = Smoother(0f)
    val env = Smoother(0f)
    val vibDepth = Smoother(0f)
    /** 0..1 ramp that fades auto vibrato in after the note starts, like a player settling in. */
    var vibOnset = 0f
    /** False once the voice has fully faded out; it's skipped until gated again. */
    var awake = false
}

/**
 * The theremin: up to [MAX_VOICES] voices, each smoothed per sample (one-pole), pitch in
 * the log domain so glides sound even across the range. The voices share one vibrato LFO,
 * the tail effects and the limiter. Rendering is allocation-free.
 */
class Synth(private val sampleRate: Int, val looper: Looper = Looper(sampleRate)) {

    private val voices = Array(MAX_VOICES) { Voice(sampleRate) }
    private val lfo = Lfo(sampleRate)
    private val room = Room(sampleRate)
    private val echo = Echo(sampleRate)
    private val limiter = Limiter(sampleRate)

    private val duck = Smoother(1f)
    private val vibRate = Smoother(5.5f)
    private val roomWet = Smoother(0f)
    private val echoWet = Smoother(0f)
    /** Keeps chords about as loud as single notes: 1/sqrt(voices), smoothed. */
    private val mixGain = Smoother(1f)

    private val vibOnsetStep = 1f / (0.35f * sampleRate)

    // Waveform crossfade: switching mid-note blends over ~25 ms instead of jumping.
    private var wave = Waveform.SINE
    private var prevWave = Waveform.SINE
    private var xfade = 1f
    private val xfadeStep = 1f / (0.025f * sampleRate)

    private val ampCoef = onePoleCoef(12f, sampleRate)
    private val attackCoef = onePoleCoef(6f, sampleRate)
    // Release: ~25 ms time constant reaches -40 dB after about 120 ms.
    private val releaseCoef = onePoleCoef(25f, sampleRate)
    private val slowCoef = onePoleCoef(60f, sampleRate)
    private val wetCoef = onePoleCoef(40f, sampleRate)
    private var glideCoef = 0f
    private var glideMsCached = Float.NaN

    private var roomActive = false
    private var echoActive = false

    private val targetPitch = FloatArray(MAX_VOICES)

    /** Consecutive samples of output below audibility; lets the engine idle. */
    var silentSamples = 0L
        private set

    fun render(out: FloatArray, frames: Int, c: Controls) {
        if (c.glideMs != glideMsCached) {
            glideMsCached = c.glideMs
            // A 4 ms floor keeps fast swipes free of zipper noise even with glide at 0.
            glideCoef = onePoleCoef(max(4f, c.glideMs) / 3f, sampleRate)
        }
        if (c.waveform != wave) {
            prevWave = wave
            wave = c.waveform
            xfade = 0f
        }
        var gated = 0
        for (i in 0 until MAX_VOICES) {
            targetPitch[i] = ln(max(c.freq[i], 1f))
            if (c.gate[i]) {
                gated++
                voices[i].awake = true
            }
        }
        val anyGate = gated > 0
        val mixTarget = 1f / sqrt(max(1, gated).toFloat())
        val roomTarget = if (c.tail == Tail.ROOM) 1f else 0f
        val echoTarget = if (c.tail == Tail.ECHO) 0.32f else 0f
        if (roomTarget > 0f) roomActive = true
        if (echoTarget > 0f) echoActive = true
        val fingerVib = c.fingerVibratoCents
        looper.beginBlock()

        for (n in 0 until frames) {
            val lfoV = lfo.next(vibRate.next(c.vibratoRate, slowCoef))
            val crossfading = xfade < 1f
            var dry = 0f

            for (i in 0 until MAX_VOICES) {
                val v = voices[i]
                if (!v.awake) continue
                val gate = c.gate[i]
                val tp = targetPitch[i]
                // A fresh note after silence starts at its own pitch instead of gliding in.
                if (gate && v.env.value < 1e-3f) {
                    v.pitch.value = tp
                    v.vibOnset = 0f
                }
                val p = v.pitch.next(tp, glideCoef)
                val a = v.amp.next(c.amp[i].coerceIn(0f, 1f), ampCoef)
                val e = v.env.next(if (gate) 1f else 0f, if (gate) attackCoef else releaseCoef)
                if (!gate && e < 1e-6f) {
                    // Fully faded: park the voice so it costs nothing.
                    v.env.value = 0f
                    v.awake = false
                    continue
                }

                if (gate) v.vibOnset = min(1f, v.vibOnset + vibOnsetStep)
                val depthTarget = when {
                    fingerVib >= 0f -> fingerVib
                    c.autoVibrato -> c.vibratoCents * v.vibOnset
                    else -> 0f
                }
                val depth = v.vibDepth.next(depthTarget, slowCoef)
                // exp(lnHz + cents * ln2/1200)
                val freq = exp(p + depth * lfoV * CENTS_TO_LN)

                val inc = v.osc.advance(freq)
                var s = v.osc.sample(wave, inc)
                if (crossfading) {
                    val old = v.osc.sample(prevWave, inc)
                    s = old + (s - old) * xfade
                }
                dry += s * a * e
            }
            if (crossfading) xfade = min(1f, xfade + xfadeStep)

            val d = duck.next(c.duck, slowCoef)
            dry *= mixGain.next(mixTarget, slowCoef) * d

            var y = dry
            val rw = roomWet.next(roomTarget, wetCoef)
            if (roomActive) {
                y += room.process(dry) * rw
                if (roomTarget == 0f && rw < 1e-4f) { roomActive = false; room.clear() }
            }
            val ew = echoWet.next(echoTarget, wetCoef)
            if (echoActive) {
                y += echo.process(dry) * ew
                if (echoTarget == 0f && ew < 1e-4f) { echoActive = false; echo.clear() }
            }

            // The looper records the live sound (tails included) and adds its playback on top.
            val loop = looper.process(y)
            val o = limiter.process((y + loop * d) * MASTER)
            out[n] = o
            if (abs(o) < 1e-4f && !anyGate && !looper.busy) silentSamples++ else silentSamples = 0
        }
        looper.publish()
    }

    companion object {
        private const val CENTS_TO_LN = 0.000577622650f // ln(2) / 1200
        private const val MASTER = 0.7f
    }
}

package com.theremin.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/*
 * Small DSP building blocks. Pure Kotlin with no Android imports, so they run in JVM tests.
 * Everything here is allocation-free once constructed: it runs on the audio thread.
 */

const val TWO_PI = (2.0 * PI).toFloat()

/** Per-sample coefficient for a one-pole smoother with time constant [ms]. */
fun onePoleCoef(ms: Float, sampleRate: Int): Float =
    if (ms <= 0f) 0f else exp(-1.0 / (ms * 0.001 * sampleRate)).toFloat()

/** One-pole smoother: value moves toward target by (1 - coef) each sample. */
class Smoother(var value: Float) {
    fun next(target: Float, coef: Float): Float {
        value = target + (value - target) * coef
        return value
    }
}

enum class Waveform { SINE, SOFT_TRIANGLE, WARM, SOFT_SAW }

/**
 * Phase-accumulator oscillator. Phase runs 0..1 and only ever advances, so changing the
 * frequency bends the pitch without a discontinuity.
 */
class Oscillator(private val sampleRate: Int) {
    var phase = 0f
        private set

    // One-pole lowpass state for the soft saw (keeps it mellow).
    private var sawLp = 0f
    private val sawLpCoef = exp(-TWO_PI * 3200f / sampleRate)

    /** Advances by [freq] and returns the phase increment used this sample. */
    fun advance(freq: Float): Float {
        val inc = min(freq / sampleRate, 0.45f)
        phase += inc
        if (phase >= 1f) phase -= 1f
        return inc
    }

    /**
     * Value of [wave] at the current phase. Called for up to two waveforms per sample while
     * crossfading, so the saw's filter is only updated through [softSaw].
     */
    fun sample(wave: Waveform, inc: Float): Float = when (wave) {
        Waveform.SINE -> sin(TWO_PI * phase)
        Waveform.SOFT_TRIANGLE -> {
            val tri = 4f * abs(phase - 0.5f) - 1f // -1..1, starts at +1
            // Rounding the corners leaves something between a triangle and a sine.
            -sin(tri * (PI / 2).toFloat())
        }
        Waveform.WARM -> {
            val s = sin(TWO_PI * phase)
            val c = kotlin.math.cos(TWO_PI * phase)
            val h2 = 2f * s * c // sin 2x
            val h3 = 3f * s - 4f * s * s * s // sin 3x
            (s + 0.22f * h2 + 0.09f * h3) * 0.86f
        }
        Waveform.SOFT_SAW -> softSaw(inc)
    }

    private fun softSaw(inc: Float): Float {
        var saw = 2f * phase - 1f
        saw -= polyBlep(phase, inc)
        sawLp = saw + (sawLp - saw) * sawLpCoef
        return sawLp * 0.8f
    }

    fun reset() {
        phase = 0f
        sawLp = 0f
    }

    companion object {
        /** Band-limits the saw's reset step (PolyBLEP). */
        fun polyBlep(t: Float, dt: Float): Float = when {
            dt <= 0f -> 0f
            t < dt -> { val x = t / dt; x + x - x * x - 1f }
            t > 1f - dt -> { val x = (t - 1f) / dt; x * x + x + x + 1f }
            else -> 0f
        }
    }
}

/** Sine LFO for vibrato. */
class Lfo(private val sampleRate: Int) {
    private var phase = 0f
    fun next(rateHz: Float): Float {
        phase += rateHz / sampleRate
        if (phase >= 1f) phase -= 1f
        return sin(TWO_PI * phase)
    }
}

/** Feedback comb with a damping lowpass inside the loop (Freeverb style). */
private class Comb(size: Int) {
    private val buf = FloatArray(size)
    private var i = 0
    private var store = 0f
    fun process(x: Float, feedback: Float, damp: Float): Float {
        val y = buf[i]
        store = y * (1f - damp) + store * damp
        buf[i] = x + store * feedback
        if (++i == buf.size) i = 0
        return y
    }
    fun clear() { buf.fill(0f); store = 0f }
}

private class Allpass(size: Int) {
    private val buf = FloatArray(size)
    private var i = 0
    fun process(x: Float): Float {
        val b = buf[i]
        val y = b - x
        buf[i] = x + b * 0.5f
        if (++i == buf.size) i = 0
        return y
    }
    fun clear() = buf.fill(0f)
}

/** A light, small room: 4 combs into 2 allpasses. Cheap enough for any phone. */
class Room(sampleRate: Int) {
    private val scale = sampleRate / 44100f
    private val combs = intArrayOf(1116, 1188, 1277, 1356).map { Comb((it * scale).toInt()) }
    private val allpasses = intArrayOf(556, 441).map { Allpass((it * scale).toInt()) }

    fun process(x: Float): Float {
        val input = x * 0.25f
        var y = 0f
        for (c in combs) y += c.process(input, 0.80f, 0.35f)
        for (a in allpasses) y = a.process(y)
        return y
    }

    fun clear() {
        combs.forEach { it.clear() }
        allpasses.forEach { it.clear() }
    }
}

/** Feedback delay with a darkening lowpass in the loop, so repeats soften as they fade. */
class Echo(sampleRate: Int, delayMs: Float = 330f) {
    private val buf = FloatArray((sampleRate * delayMs / 1000f).toInt())
    private var i = 0
    private var lp = 0f
    private val lpCoef = exp(-TWO_PI * 2800f / sampleRate)

    fun process(x: Float): Float {
        val y = buf[i]
        lp = y + (lp - y) * lpCoef
        buf[i] = x + lp * 0.38f
        if (++i == buf.size) i = 0
        return y
    }

    fun clear() { buf.fill(0f); lp = 0f }
}

/**
 * Gentle peak limiter: follows the signal's peak and turns the gain down just enough to keep
 * it under [threshold], recovering over ~150 ms. A soft clip catches anything left.
 */
class Limiter(sampleRate: Int, private val threshold: Float = 0.9f) {
    private var peak = 0f
    private var gain = 1f
    private val release = onePoleCoef(150f, sampleRate)

    fun process(x: Float): Float {
        val a = abs(x)
        peak = max(a, peak * release)
        val target = if (peak > threshold) threshold / peak else 1f
        gain = if (target < gain) target else target + (gain - target) * release
        return softClip(x * gain)
    }

    private fun softClip(x: Float): Float {
        val a = abs(x)
        if (a <= 0.95f) return x
        // Above 0.95, ease into 1.0 instead of clipping hard.
        val over = a - 0.95f
        val y = 0.95f + over / (1f + over * 20f)
        return if (x < 0) -min(y, 1f) else min(y, 1f)
    }
}

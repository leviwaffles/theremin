package com.theremin.audio

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max

/**
 * Click and pop checks. A click is a jump between samples that's bigger than the waveform
 * itself could make at that pitch, so the tests track the largest sample-to-sample step.
 */
class SynthTest {
    private val rate = 48_000
    private val block = 192

    private class Run(val samples: FloatArray) {
        val peak get() = samples.maxOf { abs(it) }
        fun maxStep(from: Int = 1, to: Int = samples.size): Float {
            var m = 0f
            for (i in max(1, from) until to) m = max(m, abs(samples[i] - samples[i - 1]))
            return m
        }
        fun rms(from: Int, to: Int): Double {
            var s = 0.0
            for (i in from until to) s += samples[i] * samples[i].toDouble()
            return kotlin.math.sqrt(s / (to - from))
        }
    }

    /** Renders [blocks] blocks, calling [script] with the block index before each. */
    private fun render(blocks: Int, c: Controls = Controls(), script: (Int, Controls) -> Unit): Run {
        val synth = Synth(rate)
        val out = FloatArray(blocks * block)
        val buf = FloatArray(block)
        for (b in 0 until blocks) {
            script(b, c)
            synth.render(buf, block, c)
            buf.copyInto(out, b * block)
        }
        return Run(out)
    }

    /** Largest step a full-scale sine at [hz] can make, with some margin. */
    private fun sineStep(hz: Float) = (2 * PI * hz / rate).toFloat() * 1.15f

    private fun baseControls(w: Waveform) = Controls().apply {
        waveform = w; autoVibrato = false; vibratoCents = 0f; glideMs = 0f
    }

    @Test fun fastSwipeAcrossFourOctavesHasNoClicks() {
        // Finger jumps between A2 and A6 every 8 ms: the worst case for a stepped synth.
        val run = render(500, baseControls(Waveform.SINE)) { b, c ->
            c.gate[0] = true; c.amp[0] = 1f
            c.freq[0] = if ((b / 2) % 2 == 0) 110f else 1760f
        }
        assertTrue("step ${run.maxStep()}", run.maxStep() <= sineStep(1760f))
        assertTrue(run.peak <= 1f)
    }

    @Test fun suddenLoudnessChangesAreSmoothed() {
        val run = render(300, baseControls(Waveform.SINE)) { b, c ->
            c.gate[0] = true; c.freq[0] = 220f
            c.amp[0] = if ((b / 5) % 2 == 0) 0f else 1f
        }
        // At 220 Hz a clean sine never steps more than ~0.03; a raw volume jump would be ~0.7.
        assertTrue("step ${run.maxStep()}", run.maxStep() <= sineStep(220f))
    }

    @Test fun liftFadesOutWithinAbout120ms() {
        val liftAt = 100
        val run = render(liftAt + 60, baseControls(Waveform.WARM)) { b, c ->
            c.freq[0] = 440f; c.amp[0] = 1f; c.gate[0] = b < liftAt
        }
        val start = liftAt * block
        val before = run.rms(start - 4800, start)
        val after = (start + (0.12 * rate).toInt()).let { run.rms(it, it + 480) }
        val dropDb = 20 * log10(after / before)
        assertTrue("dropped only $dropDb dB", dropDb < -35)
        assertTrue("step ${run.maxStep(start)}", run.maxStep(start) <= sineStep(440f) * 1.6f)
    }

    @Test fun noteStartIsNotAClick() {
        val run = render(40, baseControls(Waveform.SOFT_TRIANGLE)) { b, c ->
            c.freq[0] = 330f; c.amp[0] = 1f; c.gate[0] = b >= 10
        }
        // The triangle starts at a peak; the attack ramp must hide that.
        assertTrue("step ${run.maxStep()}", run.maxStep() <= 0.1f)
    }

    @Test fun switchingWaveformsMidNoteIsSmooth() {
        val order = listOf(Waveform.SINE, Waveform.SOFT_SAW, Waveform.WARM, Waveform.SOFT_TRIANGLE, Waveform.SINE)
        val run = render(order.size * 40, baseControls(Waveform.SINE)) { b, c ->
            c.gate[0] = true; c.amp[0] = 1f; c.freq[0] = 220f
            c.waveform = order[b / 40]
        }
        // The saw's own reset step is band-limited but steep; anything else would be a pop.
        assertTrue("step ${run.maxStep()}", run.maxStep() < 0.35f)
    }

    @Test fun everyWaveformStaysInRangeWithTails() {
        for (w in Waveform.entries) for (t in Tail.entries) {
            val run = render(400, baseControls(w).apply { tail = t; autoVibrato = true; vibratoCents = 50f }) { b, c ->
                c.gate[0] = b < 300; c.amp[0] = 1f; c.freq[0] = 60f + b * 6f
            }
            assertTrue("$w $t peak ${run.peak}", run.peak <= 1f)
            assertTrue("$w $t NaN", run.samples.none { it.isNaN() })
        }
    }

    @Test fun turningTheTailOffFadesIt() {
        val run = render(400, baseControls(Waveform.SINE).apply { tail = Tail.ECHO }) { b, c ->
            c.gate[0] = b < 50; c.amp[0] = 1f; c.freq[0] = 440f
            if (b == 120) c.tail = Tail.OFF
        }
        val off = 120 * block
        assertTrue("step ${run.maxStep(off)}", run.maxStep(off) <= sineStep(440f))
        assertTrue(run.rms(off + 24000, off + 26400) < 1e-4)
    }

    @Test fun vibratoFingerBendsPitchSmoothly() {
        val run = render(400, baseControls(Waveform.SINE)) { b, c ->
            c.gate[0] = true; c.amp[0] = 1f; c.freq[0] = 440f
            c.fingerVibratoCents = if (b in 100..250) 50f else -1f
        }
        assertTrue(run.maxStep() <= sineStep(440f * 1.03f))
    }

    @Test fun duckingIsGradual() {
        val run = render(200, baseControls(Waveform.SINE)) { b, c ->
            c.gate[0] = true; c.amp[0] = 1f; c.freq[0] = 330f
            c.duck = if (b < 100) 1f else 0.25f
        }
        assertTrue(run.maxStep() <= sineStep(330f))
        val end = run.samples.size
        assertTrue(run.rms(end - 4800, end) < 0.3 * run.rms(10000, 14800))
    }

    @Test fun chordsStayInRangeAndAddingANoteIsSmooth() {
        val notes = floatArrayOf(220f, 277.18f, 329.63f, 440f, 554.37f, 659.25f, 880f, 1108.73f)
        val run = render(400, baseControls(Waveform.WARM)) { b, c ->
            // A new finger lands every 40 blocks until all eight voices sound.
            for (i in 0 until MAX_VOICES) c.voice(i, notes[i], 1f, gate = b >= i * 40)
        }
        assertTrue("peak ${run.peak}", run.peak <= 1f)
        // The highest note bounds how fast a clean signal can move; a pop would jump past it.
        assertTrue("step ${run.maxStep()}", run.maxStep() <= sineStep(1108.73f) * 2.5f)
    }

    @Test fun releasingOneNoteLeavesTheOthersPlaying() {
        val run = render(300, baseControls(Waveform.SINE)) { b, c ->
            c.voice(0, 220f, 1f, gate = true)
            c.voice(1, 330f, 1f, gate = b < 100)
        }
        val end = run.samples.size
        // After the release the 220 Hz voice is alone and back to its full (single-voice) level.
        assertTrue(run.rms(end - 4800, end) > 0.3)
        assertTrue("step ${run.maxStep(100 * block)}", run.maxStep(100 * block) <= sineStep(330f) * 2f)
    }

    @Test fun reportsSilenceSoTheEngineCanIdle() {
        val synth = Synth(rate)
        val buf = FloatArray(block)
        val c = baseControls(Waveform.SINE).apply { voice(0, 440f, 1f, true) }
        repeat(50) { synth.render(buf, block, c) }
        assertTrue(synth.silentSamples == 0L)
        c.gate[0] = false
        repeat(250) { synth.render(buf, block, c) }
        assertTrue(synth.silentSamples > rate / 2)
    }
}

package com.theremin.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

class LooperTest {
    private val rate = 48_000
    private val block = 192
    private var t = 0 // samples fed so far

    private fun looper(seconds: Int = 60) = Looper(rate, seconds).apply { allocate() }

    /** Feeds [n] samples of [live] (by absolute sample index), returns what the looper adds. */
    private fun Looper.run(n: Int, live: (Int) -> Float = { 0f }): FloatArray {
        val out = FloatArray(n)
        for (i in 0 until n) {
            if (t % block == 0) beginBlock()
            out[i] = process(live(t))
            t++
        }
        publish()
        return out
    }

    private fun sine(hz: Double, amp: Float = 0.5f): (Int) -> Float = { i -> amp * sin(2 * PI * hz * i / rate).toFloat() }

    private fun maxStep(a: FloatArray): Float {
        var m = 0f
        for (i in 1 until a.size) m = max(m, abs(a[i] - a[i - 1]))
        return m
    }

    private fun sineStep(hz: Double, amp: Float) = (2 * PI * hz / rate).toFloat() * amp * 1.2f

    @Test fun playsBackWhatWasRecorded() {
        val l = looper()
        val recorded = FloatArray(24_000) { (it % 97) / 97f - 0.5f }
        l.command(LoopCommand.MAIN)
        assertEquals(LoopState.RECORDING, l.state)
        l.run(24_000) { recorded[it] }
        l.command(LoopCommand.MAIN)
        assertEquals(LoopState.PLAYING, l.state)
        val first = l.run(24_000)
        val second = l.run(24_000)
        // Past the 20 ms seam, both passes are the recording.
        for (i in 1000 until 24_000) {
            assertEquals(recorded[i], first[i], 1e-6f)
            assertEquals(recorded[i], second[i], 1e-6f)
        }
        assertEquals(0.5f, l.status().seconds, 0.001f)
    }

    @Test fun loopPointIsSeamless() {
        val l = looper()
        val live = sine(220.0)
        l.command(LoopCommand.MAIN)
        l.run(48_620, live) // 1.013 s: the sine is mid-cycle when the loop closes
        l.command(LoopCommand.MAIN)
        l.run(960, live) // keep playing through the seam...
        val out = l.run(48_620 * 2) // ...then stop and just listen to two passes
        assertTrue("step ${maxStep(out)}", maxStep(out) <= sineStep(220.0, 0.5f))
    }

    @Test fun overdubAddsAndUndoRemoves() {
        val l = looper()
        val a = sine(220.0, 0.3f)
        val b = sine(330.0, 0.3f)
        l.command(LoopCommand.MAIN); l.run(24_000, a)
        l.command(LoopCommand.MAIN); l.run(24_000) // one silent pass
        l.command(LoopCommand.MAIN) // overdub a full pass of b
        assertEquals(LoopState.OVERDUBBING, l.state)
        l.run(24_000, b)
        l.command(LoopCommand.MAIN)
        l.run(24_000)
        val layered = l.run(24_000)
        // Mid-loop, the output is now a + b.
        val i = 12_000
        assertEquals(a(i) + b(i), layered[i], 0.02f)
        l.publish()
        assertTrue(l.status().canUndo)

        l.command(LoopCommand.UNDO)
        l.run(24_000)
        val undone = l.run(24_000)
        assertEquals(a(i), undone[i], 0.002f)
        assertFalse(l.status().canUndo)
    }

    @Test fun stopAndPlayFadeWithoutClicks() {
        val l = looper()
        val loud = sine(110.0, 0.9f)
        l.command(LoopCommand.MAIN); l.run(24_000, loud)
        l.command(LoopCommand.MAIN); l.run(30_000)
        l.command(LoopCommand.PLAY_STOP)
        val stopping = l.run(4800)
        assertTrue("step ${maxStep(stopping)}", maxStep(stopping) <= sineStep(110.0, 0.9f) * 1.5f)
        assertEquals(0f, stopping.last(), 0f)
        assertEquals(LoopState.STOPPED, l.state)
        assertFalse(l.busy)
        l.command(LoopCommand.PLAY_STOP)
        val starting = l.run(4800)
        assertTrue(maxStep(starting) <= sineStep(110.0, 0.9f) * 1.5f + 0.05f)
    }

    @Test fun clearFadesThenEmpties() {
        val l = looper()
        l.command(LoopCommand.MAIN); l.run(24_000, sine(220.0))
        l.command(LoopCommand.MAIN); l.run(1000)
        l.command(LoopCommand.CLEAR)
        val out = l.run(4800)
        assertTrue(maxStep(out) <= sineStep(220.0, 0.5f) * 1.5f)
        assertEquals(LoopState.EMPTY, l.state)
        assertEquals(LoopState.EMPTY, l.status().state)
    }

    @Test fun recordingStopsAtTheMaximumLength() {
        val l = looper(seconds = 1)
        l.command(LoopCommand.MAIN)
        l.run(72_000, sine(220.0))
        assertEquals(LoopState.PLAYING, l.state)
        assertEquals(1f, l.status().seconds, 0.001f)
    }

    @Test fun veryShortTapsStillMakeALoop() {
        val l = looper()
        l.command(LoopCommand.MAIN)
        l.run(100, sine(220.0))
        l.command(LoopCommand.MAIN) // too short: keeps recording up to 0.25 s, then loops
        assertEquals(LoopState.RECORDING, l.state)
        l.run(12_000, sine(220.0))
        assertEquals(LoopState.PLAYING, l.state)
    }

    @Test fun haltWhileRecordingKeepsTheLoopStopped() {
        val l = looper()
        l.command(LoopCommand.MAIN); l.run(24_000, sine(220.0))
        l.command(LoopCommand.HALT)
        l.run(4800)
        assertEquals(LoopState.STOPPED, l.state)
        assertEquals(0.5f, l.status().seconds, 0.001f)
    }

    @Test fun synthMixesTheLoopUnderLivePlaying() {
        val synth = Synth(rate)
        synth.looper.allocate()
        val c = Controls().apply { waveform = Waveform.SINE; autoVibrato = false; glideMs = 0f }
        val buf = FloatArray(block)
        c.voice(0, 220f, 1f, true)
        synth.looper.command(LoopCommand.MAIN)
        repeat(250) { synth.render(buf, block, c) } // ~1 s recorded
        synth.looper.command(LoopCommand.MAIN)
        c.gate[0] = false
        repeat(100) { synth.render(buf, block, c) }
        // No finger down, but the loop keeps playing and the engine must not idle.
        assertTrue(buf.maxOf { abs(it) } > 0.1f)
        assertEquals(0L, synth.silentSamples)
    }
}

package com.theremin.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PitchTest {
    @Test fun noteNamesAndFrequencies() {
        assertEquals("A3", Notes.name(57))
        assertEquals("C2", Notes.name(Notes.MIN_ROOT))
        assertEquals("C5", Notes.name(Notes.MAX_ROOT))
        assertEquals(440f, Notes.freq(69.0, 440f), 0.001f)
        assertEquals(220f, Notes.freq(57.0, 440f), 0.001f)
        assertEquals(415f, Notes.freq(69.0, 415f), 0.001f)
        assertEquals(69.0, Notes.midi(440f, 440f), 1e-9)
    }

    @Test fun describeShowsCents() {
        assertEquals("A4 +12¢", Notes.describe(69.12))
        assertEquals("A4 −30¢", Notes.describe(68.70))
        assertEquals("A#4 −49¢", Notes.describe(69.51))
        assertEquals("A4 ±0¢", Notes.describe(69.0))
    }

    @Test fun continuousIsLinearAcrossTheRange() {
        val m = PitchMap(57, 2, Scale.OFF, 0.7f)
        assertEquals(57.0, m.map(0f).midi, 1e-9)
        assertEquals(69.0, m.map(0.5f).midi, 1e-9)
        assertEquals(81.0, m.map(1f).midi, 1e-9)
        assertEquals(-1, m.map(0.3f).nearest)
    }

    @Test fun hardSnapLandsOnScaleNotes() {
        val m = PitchMap(57, 2, Scale.MAJOR_PENTATONIC, 1f)
        val steps = Scale.MAJOR_PENTATONIC.steps!!
        for (i in 0..200) {
            val midi = m.map(i / 200f).midi
            assertEquals(0.0, midi - Math.round(midi), 1e-9)
            assertTrue(Math.floorMod(Math.round(midi).toInt() - 57, 12) in steps)
        }
    }

    @Test fun partialSnapPullsButStaysContinuous() {
        val m = PitchMap(60, 1, Scale.CHROMATIC, 0.7f)
        // Near a note it's pulled in close...
        val near = m.map(2.2f / 12f).midi // 62.2 raw
        assertTrue(abs(near - 62) < 0.05)
        // ...halfway between notes it's still halfway, so bends pass through.
        assertEquals(62.5, m.map(2.5f / 12f).midi, 1e-6)
        // No jumps: small moves make small changes.
        var prev = m.map(0f).midi
        for (i in 1..2000) {
            val cur = m.map(i / 2000f).midi
            assertTrue("jump at $i", abs(cur - prev) < 0.05)
            prev = cur
        }
    }

    @Test fun zeroSnapIsContinuousEvenWithAScale() {
        val m = PitchMap(57, 2, Scale.MINOR, 0f)
        assertEquals(57 + 0.37 * 24, m.map(0.37f).midi, 1e-5)
    }

    @Test fun nearestChangesOnceForEachNoteCrossed() {
        val m = PitchMap(57, 1, Scale.MAJOR, 0.5f)
        var last = m.map(0f).nearest
        var changes = 0
        for (i in 1..1000) {
            val n = m.map(i / 1000f).nearest
            if (n != last) changes++
            last = n
        }
        assertEquals(7, changes) // 8 notes from A3 to A4
    }

    @Test fun guidesMarkRoots() {
        val g = PitchMap(57, 2, Scale.MAJOR_PENTATONIC, 1f).guides()
        assertEquals(11, g.size) // 5 per octave + top root
        assertEquals(listOf(57, 69, 81), g.filter { it.isRoot }.map { it.midi })
        assertEquals(0f, g.first().x)
        assertEquals(1f, g.last().x)
        assertEquals(25, PitchMap(57, 2, Scale.OFF, 0f).guides().size)
    }

    @Test fun volumeCurve() {
        assertEquals(0f, PitchMap.volume(0f))
        assertEquals(0f, PitchMap.volume(0.02f))
        assertEquals(1f, PitchMap.volume(1f), 1e-6f)
        assertTrue(PitchMap.volume(0.5f) in 0.2f..0.3f)
    }
}

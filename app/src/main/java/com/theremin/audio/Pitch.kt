package com.theremin.audio

import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

enum class Scale(val label: String, val steps: IntArray?) {
    OFF("Off", null),
    CHROMATIC("Chromatic", intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11)),
    MAJOR("Major", intArrayOf(0, 2, 4, 5, 7, 9, 11)),
    MINOR("Minor", intArrayOf(0, 2, 3, 5, 7, 8, 10)),
    MAJOR_PENTATONIC("Major pent.", intArrayOf(0, 2, 4, 7, 9)),
    MINOR_PENTATONIC("Minor pent.", intArrayOf(0, 3, 5, 7, 10)),
    BLUES("Blues", intArrayOf(0, 3, 5, 6, 7, 10)),
}

object Notes {
    private val names = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

    fun name(midi: Int): String = names[Math.floorMod(midi, 12)] + (Math.floorDiv(midi, 12) - 1)
    fun pitchClass(midi: Int): String = names[Math.floorMod(midi, 12)]

    fun freq(midi: Double, a4: Float): Float = (a4 * 2.0.pow((midi - 69.0) / 12.0)).toFloat()
    fun midi(freq: Float, a4: Float): Double = 69.0 + 12.0 * log2(freq / a4.toDouble())

    /** "A4 +12¢" for the nearest equal-tempered note. */
    fun describe(midi: Double): String {
        val nearest = midi.roundToInt()
        val cents = ((midi - nearest) * 100).roundToInt()
        val c = when {
            cents > 0 -> "+$cents¢"
            cents < 0 -> "−${-cents}¢"
            else -> "±0¢"
        }
        return "${name(nearest)} $c"
    }

    const val MIN_ROOT = 36 // C2
    const val MAX_ROOT = 72 // C5
    const val DEFAULT_ROOT = 57 // A3
}

/** A guide line on the play surface. */
data class Guide(val midi: Int, val x: Float, val isRoot: Boolean)

data class MappedPitch(
    /** Output pitch as a fractional MIDI note. */
    val midi: Double,
    /** Index of the nearest scale note (changes trigger the haptic tick), or -1 with snapping off. */
    val nearest: Int,
)

/**
 * Turns a horizontal position (0 = left, 1 = right) into a pitch.
 *
 * With a scale, the position between two neighbouring scale notes is reshaped by a curve
 * that flattens around each note as [snap] rises: 0 is the straight line (continuous),
 * 1 is a hard step, and anything in between pulls toward the notes but still bends smoothly.
 */
class PitchMap(val root: Int, val octaves: Int, val scale: Scale, val snap: Float) {
    val span = 12 * octaves

    /** Scale notes from an octave below the range to an octave above, so edges have neighbours. */
    private val notes: IntArray = scale.steps?.let { steps ->
        (root - 12..root + span + 12).filter { Math.floorMod(it - root, 12) in steps }.toIntArray()
    } ?: IntArray(0)

    private val exponent = if (snap < 0.995f) 1.0 / (1.0 - snap.coerceIn(0f, 1f)) else Double.POSITIVE_INFINITY

    fun map(x: Float): MappedPitch {
        val s = root + x.coerceIn(0f, 1f) * span.toDouble()
        if (notes.isEmpty()) return MappedPitch(s, -1)
        var hi = notes.indexOfFirst { it >= s }
        if (hi <= 0) hi = 1
        val a = notes[hi - 1].toDouble()
        val b = notes[hi].toDouble()
        val t = ((s - a) / (b - a)).coerceIn(0.0, 1.0)
        val shaped = shape(t)
        val nearest = if (t < 0.5) hi - 1 else hi
        return MappedPitch(a + (b - a) * shaped, nearest)
    }

    private fun shape(t: Double): Double = when {
        exponent == 1.0 -> t
        exponent.isInfinite() -> if (t < 0.5) 0.0 else 1.0
        t < 0.5 -> 0.5 * (2 * t).pow(exponent)
        else -> 1 - 0.5 * (2 - 2 * t).pow(exponent)
    }

    fun xOf(midi: Double): Float = ((midi - root) / span).toFloat()

    /**
     * Lines to draw: the scale's notes, or every semitone with snapping off. Root notes
     * (the root's pitch class) are flagged so they can be drawn darker.
     */
    fun guides(): List<Guide> {
        val steps = scale.steps ?: Scale.CHROMATIC.steps!!
        return (root..root + span)
            .filter { Math.floorMod(it - root, 12) in steps }
            .map { Guide(it, xOf(it.toDouble()), Math.floorMod(it - root, 12) == 0) }
    }

    companion object {
        /** Loudness curve: bottom edge silent, top full; squared so it feels even to the ear. */
        fun volume(yFromBottom: Float): Float {
            val y = yFromBottom.coerceIn(0f, 1f)
            // A small dead zone at the very bottom gives a reliable "silent" strip.
            val v = ((y - 0.03f) / 0.97f).coerceAtLeast(0f)
            return v * v
        }
    }
}

package com.theremin.audio

/** What the UI needs from the sound engine; [ThereminEngine] is the real one. */
interface Instrument {
    /** Plays (or keeps playing) voice [voice] at [freq] Hz and loudness [amp] 0..1. */
    fun setVoice(voice: Int, freq: Float, amp: Float)
    /** Lets one voice fade out. */
    fun releaseVoice(voice: Int)
    /** Lets every voice fade out. */
    fun releaseAll()
    fun setFingerVibrato(cents: Float?)
    fun setSound(waveform: Waveform, vibratoRate: Float, vibratoCents: Float, autoVibrato: Boolean, glideMs: Float, tail: Tail)
    fun requestFocus()
    fun start()
    fun stop()
    var onFocusLost: (() -> Unit)?
    /** A looper button press. */
    fun loop(command: LoopCommand)
    fun loopStatus(): LoopStatus
}

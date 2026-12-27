package com.theremin.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Process
import android.util.Log
import java.util.concurrent.ArrayBlockingQueue

/**
 * Real-time synthesis on a dedicated audio thread: AudioTrack, MODE_STREAM, low-latency
 * performance mode, mono float at the device's native rate (48 kHz on Samsung phones).
 *
 * The UI thread writes targets into [pending]; the audio thread copies them once per burst
 * and smooths them per sample in [Synth]. Bursts are the device's native size (typically
 * 192 frames = 4 ms), and the track's buffer starts at two bursts and only grows if it
 * underruns.
 */
class ThereminEngine(context: Context) : Instrument {

    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    /** Output rate: the device's native rate (48 kHz on Samsung). */
    private val rate = audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 48_000

    /** Lives as long as the engine, so a loop survives the app going to the background. */
    private val looper = Looper(rate)
    private val loopCommands = ArrayBlockingQueue<LoopCommand>(32)

    private val pending = Controls()
    private val lock = Object()

    @Volatile private var running = false
    @Volatile private var idle = false
    private var thread: Thread? = null

    /** Called (on the main thread) when another app takes audio focus for good. */
    override var onFocusLost: (() -> Unit)? = null

    // ---- Controls (main thread) ----

    override fun setVoice(voice: Int, freq: Float, amp: Float) {
        synchronized(pending) { pending.voice(voice, freq, amp, gate = true) }
        wake()
    }

    override fun releaseVoice(voice: Int) = synchronized(pending) { pending.gate[voice] = false }

    override fun releaseAll() = synchronized(pending) { pending.gate.fill(false) }

    /** Second finger: depth 0..50 cents, or null when it lifts. */
    override fun setFingerVibrato(cents: Float?) = synchronized(pending) { pending.fingerVibratoCents = cents ?: -1f }

    override fun setSound(waveform: Waveform, vibratoRate: Float, vibratoCents: Float, autoVibrato: Boolean, glideMs: Float, tail: Tail) =
        synchronized(pending) {
            pending.waveform = waveform
            pending.vibratoRate = vibratoRate
            pending.vibratoCents = vibratoCents
            pending.autoVibrato = autoVibrato
            pending.glideMs = glideMs
            pending.tail = tail
        }

    override fun loop(command: LoopCommand) {
        if (command == LoopCommand.MAIN) looper.allocate() // ~23 MB, once, off the audio thread
        loopCommands.offer(command)
        wake()
    }

    override fun loopStatus(): LoopStatus = looper.status()

    private fun setDuck(level: Float) = synchronized(pending) { pending.duck = level }

    // ---- Lifecycle ----

    /** Starts the audio thread (app came to the foreground). */
    override fun start() {
        if (running) return
        running = true
        thread = Thread(::run, "theremin-audio").apply { start() }
    }

    /** Fades out, stops the thread and gives up audio focus (app went to the background). */
    override fun stop() {
        if (!running) return
        releaseAll()
        loopCommands.offer(LoopCommand.HALT)
        running = false
        wake()
        thread?.join(600)
        thread = null
        abandonFocus()
    }

    private fun wake() {
        if (idle) synchronized(lock) { lock.notifyAll() }
    }

    // ---- Audio focus ----

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> setDuck(1f)
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> setDuck(0.25f)
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> setDuck(0f) // e.g. a call
            AudioManager.AUDIOFOCUS_LOSS -> {
                setDuck(0f)
                releaseAll()
                hasFocus = false
                onFocusLost?.invoke()
            }
        }
    }

    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener(focusListener)
        .setWillPauseWhenDucked(false)
        .build()

    private var hasFocus = false

    /** Asks for focus the first time a note is played, not on launch, so opening the app doesn't stop music. */
    override fun requestFocus() {
        if (hasFocus) return
        hasFocus = audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (hasFocus) setDuck(1f)
    }

    private fun abandonFocus() {
        if (!hasFocus) return
        audioManager.abandonAudioFocusRequest(focusRequest)
        hasFocus = false
    }

    // ---- Audio thread ----

    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val burst = (audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull() ?: 192)
            .coerceIn(64, 1024)
        val minBytes = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)

        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(maxOf(minBytes, burst * 4 * 8))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
        } catch (e: Exception) {
            Log.e(TAG, "AudioTrack failed", e)
            running = false
            return
        }

        val capacity = track.bufferCapacityInFrames
        var bufferFrames = track.setBufferSizeInFrames(minOf(capacity, burst * 2))
        var underruns = track.underrunCount

        val synth = Synth(rate, looper)
        val local = Controls()
        val buf = FloatArray(burst)
        track.play()

        try {
            while (running) {
                synchronized(pending) { local.copyFrom(pending) }

                // Nothing has sounded for a while: pause the track and sleep until the next touch.
                if (!local.anyGate() && !looper.busy && loopCommands.isEmpty() && synth.silentSamples > rate * IDLE_SECONDS) {
                    track.pause()
                    synchronized(lock) {
                        idle = true
                        while (running && loopCommands.isEmpty() && !synchronized(pending) { pending.anyGate() }) lock.wait(1000)
                        idle = false
                    }
                    if (!running) break
                    track.play()
                    continue
                }

                drainLoopCommands()
                synth.render(buf, burst, local)
                track.write(buf, 0, burst, AudioTrack.WRITE_BLOCKING)

                // Grow the buffer by one burst whenever the device reports an underrun.
                val u = track.underrunCount
                if (u > underruns && bufferFrames + burst <= capacity) {
                    bufferFrames = track.setBufferSizeInFrames(bufferFrames + burst)
                }
                underruns = u
            }
            // Render the release so stopping never clicks.
            synchronized(pending) { local.copyFrom(pending) }
            local.gate.fill(false)
            repeat((rate * 0.15f / burst).toInt() + 1) {
                drainLoopCommands()
                synth.render(buf, burst, local)
                track.write(buf, 0, burst, AudioTrack.WRITE_BLOCKING)
            }
        } finally {
            runCatching { track.stop() }
            track.release()
        }
    }

    /** Applies looper button presses between blocks, on the audio thread. */
    private fun drainLoopCommands() {
        while (true) looper.command(loopCommands.poll() ?: return)
    }

    private companion object {
        const val TAG = "ThereminEngine"
        const val IDLE_SECONDS = 20
    }
}

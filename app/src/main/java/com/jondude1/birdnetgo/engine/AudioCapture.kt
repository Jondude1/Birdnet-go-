package com.jondude1.birdnetgo.engine

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Reads the phone microphone as 48 kHz mono 16-bit PCM on its own thread and hands out 100 ms chunks.
 * Prefers the UNPROCESSED source (no automatic gain / noise suppression) when the phone offers it.
 */
class AudioCapture(
    private val context: Context,
    private val onChunk: (chunk: ShortArray, count: Int, levelDb: Float) -> Unit,
    private val onProblem: (String) -> Unit,
) {
    @Volatile private var running = false
    private var thread: Thread? = null

    fun start(): Boolean {
        val first = openRecorder() ?: return false
        running = true
        thread = Thread({ loop(first) }, "birdnet-audio").also { it.start() }
        return true
    }

    fun stop() {
        running = false
        thread?.join(2000)
        thread = null
    }

    @SuppressLint("MissingPermission")
    private fun openRecorder(): AudioRecord? {
        val sr = BirdMath.SAMPLE_RATE
        val min = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val bytes = maxOf(min * 4, sr) // at least 0.5 s of buffer
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val sources = buildList {
            if (am.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true") {
                add(MediaRecorder.AudioSource.UNPROCESSED)
            }
            add(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            add(MediaRecorder.AudioSource.MIC)
        }
        for (source in sources) {
            try {
                val rec = AudioRecord.Builder()
                    .setAudioSource(source)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sr)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(bytes)
                    .build()
                if (rec.state == AudioRecord.STATE_INITIALIZED) return rec
                rec.release()
            } catch (_: Throwable) {
                // try the next source
            }
        }
        return null
    }

    private fun loop(initial: AudioRecord) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        var rec: AudioRecord? = initial
        val chunk = ShortArray(BirdMath.SAMPLE_RATE / 10)
        var failures = 0
        while (running) {
            val r = rec
            if (r == null) {
                Thread.sleep(1000)
                rec = openRecorder()
                if (rec == null && ++failures >= 10) {
                    onProblem("Microphone unavailable")
                    break
                }
                rec?.let { it.startRecording(); onProblem("") }
                continue
            }
            if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                try {
                    r.startRecording()
                } catch (_: Throwable) {
                    failures++
                }
            }
            val n = r.read(chunk, 0, chunk.size)
            if (n > 0) {
                failures = 0
                onChunk(chunk, n, levelOf(chunk, n))
            } else if (n < 0) {
                // Lost the microphone (another app took it, device change ...): reopen after a pause.
                onProblem("Microphone interrupted, reconnecting")
                runCatching { r.stop() }
                r.release()
                rec = null
            }
        }
        rec?.let {
            runCatching { it.stop() }
            it.release()
        }
    }

    private fun levelOf(buf: ShortArray, n: Int): Float {
        var sum = 0.0
        for (i in 0 until n) {
            val v = buf[i] / 32768.0
            sum += v * v
        }
        val rms = sqrt(sum / n)
        return if (rms < 1e-5) -90f else (20 * log10(rms)).toFloat().coerceAtLeast(-90f)
    }
}

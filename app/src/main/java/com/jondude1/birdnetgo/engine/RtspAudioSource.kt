package com.jondude1.birdnetgo.engine

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import com.jondude1.birdnetgo.data.SourceCfg
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Listens to the sound track of one camera's RTSP stream.
 *
 * The stream is opened with Media3 (video track switched off, so only the audio is requested), decoded by the
 * phone's own codecs, and tapped as raw PCM just before it would reach the speaker, which is muted.
 * The PCM is converted to 48 kHz mono and handed to [onChunk]. If the camera drops out the stream is
 * reopened with a growing pause (5 s up to 1 min).
 */
@OptIn(UnstableApi::class)
class RtspAudioSource(
    private val context: Context,
    private val cfg: SourceCfg,
    private val onChunk: (chunk: ShortArray, count: Int, levelDb: Float) -> Unit,
    private val onState: (state: SourceState, message: String?, detail: String?) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())

    // Touched on the main thread only
    private var player: ExoPlayer? = null
    private var stopped = false
    private var attempt = 0
    private var connectedAtMs = 0L
    private var codecText: String? = null

    // Written by the playback thread, read by the watchdog on the main thread
    @Volatile private var lastAudioMs = 0L
    @Volatile private var live = false

    // Playback thread only
    private var resampler: Resampler? = null
    private var channels = 1
    private var encoding = C.ENCODING_PCM_16BIT
    private var mono = FloatArray(4096)

    private val tee = TeeAudioProcessor(object : TeeAudioProcessor.AudioBufferSink {
        override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
            this@RtspAudioSource.channels = channelCount.coerceAtLeast(1)
            this@RtspAudioSource.encoding = encoding
            if (resampler?.inRate != sampleRateHz) resampler = Resampler(sampleRateHz, BirdMath.SAMPLE_RATE)
        }

        override fun handleBuffer(buffer: ByteBuffer) = onPcm(buffer)
    })

    private val renderers = object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(
            context: Context,
            enableFloatOutput: Boolean,
            enableAudioTrackPlaybackParams: Boolean,
        ): AudioSink = DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(tee)).build()
    }

    fun start() = onMain {
        stopped = false
        attempt = 0
        connect()
        main.postDelayed(watchdog, WATCHDOG_MS)
    }

    fun stop() = onMain {
        stopped = true
        main.removeCallbacksAndMessages(null)
        releasePlayer()
    }

    // ------------------------------------------------------------------ connection (main thread)

    private fun connect() {
        if (stopped) return
        releasePlayer()
        onState(SourceState.CONNECTING, null, null)
        lastAudioMs = 0L
        live = false
        codecText = null
        connectedAtMs = SystemClock.elapsedRealtime()
        try {
            val p = ExoPlayer.Builder(context, renderers)
                // Small buffers: this is a live stream and we only want the audio as it arrives.
                .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(1000, 5000, 500, 1000).build())
                .build()
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
            p.volume = 0f
            p.addListener(listener)
            val media = RtspMediaSource.Factory()
                .setForceUseRtpTcp(true) // interleaved over TCP: survives Wi-Fi and VPNs far better than UDP
                .setTimeoutMs(15_000)
                .setUserAgent("BirdNET-Go-Android")
                .createMediaSource(MediaItem.fromUri(cfg.streamUrl().toUri()))
            p.setMediaSource(media)
            p.playWhenReady = true
            p.prepare()
            player = p
        } catch (t: Throwable) {
            Log.e(TAG, "${cfg.name}: could not open stream", t)
            fail(t.message ?: t.javaClass.simpleName, null)
        }
    }

    private fun releasePlayer() {
        val p = player ?: return
        player = null
        runCatching { p.removeListener(listener) }
        runCatching { p.release() }
        live = false
    }

    private fun fail(message: String, retryAfterMs: Long?) {
        if (stopped) return
        releasePlayer()
        attempt++
        onState(SourceState.ERROR, message, null)
        val wait = retryAfterMs ?: min(5_000L shl min(attempt - 1, 4), 60_000L)
        main.removeCallbacks(reconnect)
        main.postDelayed(reconnect, wait)
    }

    private val reconnect = Runnable { connect() }

    private val watchdog = object : Runnable {
        override fun run() {
            if (stopped) return
            if (player != null) {
                val now = SystemClock.elapsedRealtime()
                val last = lastAudioMs
                if (last > 0 && now - last > STALL_MS) {
                    fail("The stream stalled, reconnecting", 2_000)
                } else if (last == 0L && now - connectedAtMs > FIRST_AUDIO_MS) {
                    fail("No sound arrived from the camera", null)
                }
            }
            main.postDelayed(this, WATCHDOG_MS)
        }
    }

    private val listener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            Log.w(TAG, "${cfg.name}: ${error.errorCodeName}", error)
            fail(describe(error), null)
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_ENDED) fail("The camera ended the stream", null)
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (tracks.isEmpty) return
            val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
            if (audio.isEmpty()) {
                releasePlayer()
                onState(
                    SourceState.NO_AUDIO,
                    "The camera is not sending sound. Turn its microphone on in the camera's settings.",
                    null,
                )
                main.removeCallbacks(reconnect)
                main.postDelayed(reconnect, 60_000)
                return
            }
            val format = audio.first().mediaTrackGroup.getFormat(0)
            codecText = codecName(format.sampleMimeType, format.sampleRate)
            if (audio.none { it.isSupported }) {
                fail("This phone cannot decode the camera's audio (${format.sampleMimeType ?: "unknown format"}).", 60_000)
            }
        }
    }

    // ------------------------------------------------------------------ audio (playback thread)

    private fun onPcm(buffer: ByteBuffer) {
        val r = resampler ?: return
        val ch = channels
        val bytesPerSample = if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2
        if (encoding != C.ENCODING_PCM_16BIT && encoding != C.ENCODING_PCM_FLOAT) return
        val frames = buffer.remaining() / (bytesPerSample * ch)
        if (frames <= 0) return
        if (mono.size < frames) mono = FloatArray(frames)

        val src = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        var pos = src.position()
        for (i in 0 until frames) {
            var sum = 0f
            for (c in 0 until ch) {
                sum += if (bytesPerSample == 2) src.getShort(pos) / 32768f else src.getFloat(pos)
                pos += bytesPerSample
            }
            mono[i] = sum / ch
        }

        val out = r.process(mono, frames)
        if (out.isEmpty()) return
        lastAudioMs = SystemClock.elapsedRealtime()
        if (!live) {
            live = true
            attempt = 0
            onState(SourceState.LIVE, null, codecText)
        }
        onChunk(out, out.size, levelOf(out))
    }

    private fun levelOf(buf: ShortArray): Float {
        var sum = 0.0
        for (v in buf) {
            val f = v / 32768.0
            sum += f * f
        }
        val rms = sqrt(sum / buf.size)
        return if (rms < 1e-5) -90f else (20 * log10(rms)).toFloat().coerceAtLeast(-90f)
    }

    // ------------------------------------------------------------------ helpers

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    private fun describe(e: PlaybackException): String {
        val text = (e.cause?.message ?: e.message ?: e.errorCodeName).lowercase()
        return when {
            "401" in text || "unauthorized" in text -> "The camera rejected the username or password"
            "404" in text || "not found" in text -> "The camera has no stream at that address (check the path)"
            "timeout" in text || "timed out" in text -> "The camera did not answer (wrong address, or not on this network?)"
            "refused" in text -> "Connection refused (is the RTSP port right?)"
            "unresolved" in text || "unknownhost" in text || "no address associated" in text ->
                "Could not find that host name"
            else -> e.cause?.message ?: e.message ?: e.errorCodeName
        }
    }

    private fun codecName(mime: String?, rate: Int): String {
        val name = when {
            mime == null -> "audio"
            "mp4a" in mime || "aac" in mime -> "AAC"
            "alaw" in mime -> "G.711 A-law"
            "mlaw" in mime || "ulaw" in mime -> "G.711 µ-law"
            "opus" in mime -> "Opus"
            "amr" in mime -> "AMR"
            else -> mime.substringAfter('/')
        }
        return if (rate > 0) "$name · ${rate / 1000.0} kHz".replace(".0 kHz", " kHz") else name
    }

    private companion object {
        const val TAG = "RtspAudioSource"
        const val WATCHDOG_MS = 5_000L
        const val STALL_MS = 20_000L
        const val FIRST_AUDIO_MS = 30_000L
    }
}

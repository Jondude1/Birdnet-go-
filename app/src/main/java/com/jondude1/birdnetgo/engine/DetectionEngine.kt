package com.jondude1.birdnetgo.engine

import android.os.SystemClock
import android.util.Log
import com.jondude1.birdnetgo.BirdApp
import com.jondude1.birdnetgo.data.Settings
import com.jondude1.birdnetgo.data.SourceCfg
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The BirdNET-Go pipeline on the phone. Every audio source (a camera stream or the phone microphone) has its own
 * ring buffer and 3 s analysis windows; one shared worker runs BirdNET v2.4 on them in turn, then applies the
 * confidence and location filters and writes the database row and the clip.
 */
class DetectionEngine(private val app: BirdApp) {

    private class Recent(val id: Long, var conf: Float, val createdWallMs: Long)

    /** One running audio source. */
    private class Channel(val cfg: SourceCfg) {
        val ring = PcmRing(BirdMath.SAMPLE_RATE * CLIP_SECONDS)

        /** Same-species merge memory; only the analysis thread touches it. */
        val recent = HashMap<String, Recent>()

        /** End of the next window to analyse (absolute sample); only the audio thread touches it. */
        var nextEnd = BirdMath.WINDOW_SAMPLES.toLong()
        var lastLevelPushMs = 0L
        var liveMarked = false
        var stopFeed: () -> Unit = {}
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val analysisExec = Executors.newSingleThreadExecutor { r -> Thread(r, "birdnet-analysis") }
    private val floatBuf = FloatArray(BirdMath.WINDOW_SAMPLES)
    private val pending = AtomicInteger(0)

    private val channels = LinkedHashMap<String, Channel>()
    @Volatile private var channelCount = 1
    private var classifier: Classifier? = null
    private var skipped = 0L
    private var analyzed = 0L

    private var mask: BooleanArray? = null
    private var maskKey = ""

    /** @return null on success, otherwise a message for the user. */
    fun start(): String? {
        return try {
            classifier = Classifier(app)
            reconcile()
            val opened = synchronized(this) { channels.size }
            if (opened == 0) {
                classifier?.close()
                classifier = null
                return "Nothing to listen to yet. Add a camera address in Settings, or switch on the phone microphone."
            }
            EngineStatus.update { it.copy(listening = true, message = null) }
            null
        } catch (t: Throwable) {
            Log.e(TAG, "start failed", t)
            classifier?.close()
            classifier = null
            "Could not start: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    fun stop() {
        synchronized(this) {
            channels.values.forEach { runCatching { it.stopFeed() } }
            channels.clear()
        }
        analysisExec.shutdown()
        runCatching { analysisExec.awaitTermination(3, TimeUnit.SECONDS) }
        scope.cancel()
        classifier?.close()
        classifier = null
        EngineStatus.clearSources()
        EngineStatus.update { it.copy(listening = false, levelDb = -90f) }
    }

    /**
     * Makes the running sources match the settings: opens new ones, closes removed or switched-off ones, and
     * reopens one whose address or login changed. Safe to call at any time.
     */
    fun reconcile() = synchronized(this) {
        if (classifier == null) return@synchronized
        val wanted = app.prefs.value.activeSources.associateBy { it.id }

        for ((id, ch) in channels.entries.toList()) {
            val w = wanted[id]
            if (w == null || w.connectionKey() != ch.cfg.connectionKey() || w.name != ch.cfg.name) {
                runCatching { ch.stopFeed() }
                channels.remove(id)
                EngineStatus.removeSource(id)
            }
        }
        for (cfg in wanted.values) {
            if (!channels.containsKey(cfg.id)) open(cfg)
        }
        channelCount = maxOf(1, channels.size)
        EngineStatus.update { it.copy(listening = channels.isNotEmpty()) }
    }

    private fun open(cfg: SourceCfg) {
        val ch = Channel(cfg)
        channels[cfg.id] = ch
        EngineStatus.updateSource(cfg.id, cfg.name) { SourceStatus(cfg.id, cfg.name, SourceState.CONNECTING) }

        if (cfg.isMic) {
            val cap = AudioCapture(app, { chunk, count, level ->
                if (!ch.liveMarked) {
                    ch.liveMarked = true
                    EngineStatus.updateSource(cfg.id, cfg.name) { it.copy(state = SourceState.LIVE, message = null) }
                }
                onAudio(ch, chunk, count, level)
            }) { msg ->
                EngineStatus.updateSource(cfg.id, cfg.name) {
                    if (msg.isBlank()) it.copy(message = null)
                    else it.copy(state = SourceState.ERROR, message = msg, levelDb = -90f)
                }
                if (msg.isBlank()) ch.liveMarked = false
            }
            if (cap.start()) {
                ch.stopFeed = { cap.stop() }
            } else {
                EngineStatus.updateSource(cfg.id, cfg.name) {
                    it.copy(state = SourceState.ERROR, message = "Could not open the microphone. Is another app using it?")
                }
            }
        } else {
            val src = RtspAudioSource(
                app, cfg,
                onChunk = { chunk, count, level -> onAudio(ch, chunk, count, level) },
                onState = { state, message, detail ->
                    EngineStatus.updateSource(cfg.id, cfg.name) {
                        it.copy(
                            state = state, message = message,
                            detail = if (state == SourceState.LIVE) detail ?: it.detail else null,
                            levelDb = if (state == SourceState.LIVE) it.levelDb else -90f,
                        )
                    }
                },
            )
            ch.stopFeed = { src.stop() }
            src.start()
        }
    }

    // ------------------------------------------------------------------ audio in

    private fun onAudio(ch: Channel, chunk: ShortArray, count: Int, levelDb: Float) {
        ch.ring.write(chunk, count)
        val now = SystemClock.elapsedRealtime()
        if (now - ch.lastLevelPushMs >= 250) {
            ch.lastLevelPushMs = now
            EngineStatus.updateSource(ch.cfg.id, ch.cfg.name) { it.copy(levelDb = levelDb) }
        }

        val total = ch.ring.total
        // A camera delivers audio in bursts, so one call can complete several windows.
        while (total >= ch.nextEnd) {
            val end = ch.nextEnd
            ch.nextEnd += BirdMath.stepSamples(app.prefs.value.overlapSec)
            if (pending.get() >= MAX_PENDING_PER_SOURCE * channelCount) {
                // Inference is slower than real time right now: drop this window rather than fall behind.
                skipped++
                EngineStatus.update { it.copy(skipped = skipped) }
                continue
            }
            val lagMs = (total - end) * 1000 / BirdMath.SAMPLE_RATE
            val endWall = System.currentTimeMillis() - lagMs
            pending.incrementAndGet()
            try {
                analysisExec.execute { analyze(ch, end, endWall) }
            } catch (_: Throwable) {
                pending.decrementAndGet()
            }
        }
    }

    private fun analyze(ch: Channel, endSample: Long, endWallMs: Long) {
        try {
            val clf = classifier ?: return
            // Only the phone's own microphone can hear a clip that is playing on the phone's speaker.
            if (ch.cfg.isMic && ClipPlayback.blocked()) return
            val s = app.prefs.value
            val pcm = ch.ring.read(endSample - BirdMath.WINDOW_SAMPLES, BirdMath.WINDOW_SAMPLES) ?: return
            val gain = s.source(ch.cfg.id)?.gain ?: ch.cfg.gain
            val scale = gain / 32768f
            for (i in pcm.indices) {
                val v = pcm[i] * scale
                floatBuf[i] = if (v > 1f) 1f else if (v < -1f) -1f else v
            }

            val t0 = SystemClock.elapsedRealtime()
            val logits = clf.predict(floatBuf)
            val inferenceMs = SystemClock.elapsedRealtime() - t0

            val allowed = allowedSpecies(clf, s)
            val labels = app.labels
            val hits = ArrayList<Pair<Int, Float>>(4)
            for (i in 0 until BirdMath.NUM_CLASSES) {
                if (!labels.isBird[i]) continue
                if (allowed != null && !allowed[i]) continue
                val c = BirdMath.sigmoid(logits[i], s.sensitivity)
                if (c >= s.threshold) hits.add(i to c)
            }
            hits.sortByDescending { it.second }
            for ((idx, conf) in hits.take(MAX_PER_WINDOW)) record(ch, idx, conf, endSample, endWallMs, s)

            analyzed++
            EngineStatus.update { it.copy(analyzed = analyzed, lastInferenceMs = inferenceMs) }
        } catch (t: Throwable) {
            Log.e(TAG, "analysis failed", t)
            EngineStatus.update { it.copy(message = "Analysis error: ${t.message ?: t.javaClass.simpleName}") }
        } finally {
            pending.decrementAndGet()
        }
    }

    /** Species the location + week filter allows, or null when the filter is off. */
    private fun allowedSpecies(clf: Classifier, s: Settings): BooleanArray? {
        if (!s.rangeFilterActive) {
            if (mask != null) {
                mask = null
                maskKey = ""
                EngineStatus.update { it.copy(rangeSpecies = -1) }
            }
            return null
        }
        val cal = Calendar.getInstance()
        val week = BirdMath.week(cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))
        val key = "${s.latitude},${s.longitude},$week,${s.rangeThreshold}"
        if (key != maskKey) {
            val scores = clf.rangeScores(s.latitude.toFloat(), s.longitude.toFloat(), week)
            val m = BooleanArray(BirdMath.NUM_CLASSES) { scores[it] >= s.rangeThreshold }
            mask = m
            maskKey = key
            val n = (0 until BirdMath.NUM_CLASSES).count { m[it] && app.labels.isBird[it] }
            EngineStatus.update { it.copy(rangeSpecies = n) }
        }
        return mask
    }

    private fun record(ch: Channel, index: Int, conf: Float, endSample: Long, endWallMs: Long, s: Settings) {
        val sci = app.labels.sci[index]
        val prev = ch.recent[sci]
        if (prev != null && endWallMs - prev.createdWallMs < s.mergeSec * 1000L) {
            // Same bird still singing: keep one row, but remember the best confidence.
            if (conf > prev.conf) {
                prev.conf = conf
                app.db.updateConf(prev.id, conf)
            }
            return
        }
        val begin = endWallMs - BirdMath.WINDOW_SECONDS * 1000L
        val id = app.db.insert(
            begin, sci, conf,
            if (s.hasLocation) s.latitude else null,
            if (s.hasLocation) s.longitude else null,
            ch.cfg.id,
        )
        ch.recent[sci] = Recent(id, conf, endWallMs)
        if (ch.recent.size > 300) {
            val cutoff = endWallMs - 10 * 60_000L
            ch.recent.entries.removeAll { it.value.createdWallMs < cutoff }
        }
        EngineStatus.update { it.copy(lastDetectionMs = begin) }
        if (s.saveClips) scheduleClip(ch, id, sci, begin, endSample)
    }

    private fun scheduleClip(ch: Channel, id: Long, sci: String, beginWallMs: Long, endSample: Long) {
        val sr = BirdMath.SAMPLE_RATE
        scope.launch {
            // Wait for the 3 s that come after the window, then cut: 3 s before + window + 3 s after.
            val wanted = endSample + 3L * sr
            var waits = 0
            while (ch.ring.total < wanted && waits++ < 16) delay(500)
            val from = maxOf(0L, endSample - 6L * sr)
            val to = minOf(wanted, ch.ring.total)
            val pcm = ch.ring.read(from, (to - from).toInt()) ?: return@launch
            val conf = app.db.get(id)?.conf ?: return@launch // deleted in the meantime
            app.clips.save(id, sci, conf, beginWallMs, pcm)
        }
    }

    private companion object {
        const val TAG = "DetectionEngine"
        const val CLIP_SECONDS = 9
        const val MAX_PER_WINDOW = 3
        const val MAX_PENDING_PER_SOURCE = 2
    }
}

package com.jondude1.birdnetgo.engine

import android.os.SystemClock
import android.util.Log
import com.jondude1.birdnetgo.BirdApp
import com.jondude1.birdnetgo.data.Settings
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
 * The BirdNET-Go pipeline on the phone: microphone -> ring buffer -> 3 s windows -> BirdNET v2.4 ->
 * confidence + location filter -> database + clip.
 */
class DetectionEngine(private val app: BirdApp) {

    private class Recent(val id: Long, var conf: Float, val createdWallMs: Long)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val analysisExec = Executors.newSingleThreadExecutor { r -> Thread(r, "birdnet-analysis") }
    private val ring = PcmRing(BirdMath.SAMPLE_RATE * CLIP_SECONDS)
    private val floatBuf = FloatArray(BirdMath.WINDOW_SAMPLES)
    private val pending = AtomicInteger(0)
    private val recent = HashMap<String, Recent>()

    private var classifier: Classifier? = null
    private var capture: AudioCapture? = null
    private var nextAnalysisEnd = BirdMath.WINDOW_SAMPLES.toLong()
    private var skipped = 0L
    private var analyzed = 0L

    private var mask: BooleanArray? = null
    private var maskKey = ""

    /** @return null on success, otherwise a message for the user. */
    fun start(): String? {
        return try {
            classifier = Classifier(app)
            val cap = AudioCapture(app, ::onAudio) { msg ->
                EngineStatus.update { it.copy(message = msg.ifBlank { null }) }
            }
            if (!cap.start()) {
                classifier?.close()
                classifier = null
                return "Could not open the microphone. Is another app using it?"
            }
            capture = cap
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
        capture?.stop()
        capture = null
        analysisExec.shutdown()
        runCatching { analysisExec.awaitTermination(3, TimeUnit.SECONDS) }
        scope.cancel()
        classifier?.close()
        classifier = null
        EngineStatus.update { it.copy(listening = false, levelDb = -90f) }
    }

    private fun onAudio(chunk: ShortArray, count: Int, levelDb: Float) {
        ring.write(chunk, count)
        val total = ring.total
        EngineStatus.update { it.copy(levelDb = levelDb) }
        if (total < nextAnalysisEnd) return

        val end = nextAnalysisEnd
        nextAnalysisEnd += BirdMath.stepSamples(app.prefs.value.overlapSec)
        if (pending.get() >= 2) {
            // Inference is slower than real time right now: drop this window rather than fall behind.
            skipped++
            EngineStatus.update { it.copy(skipped = skipped) }
            return
        }
        val lagMs = (total - end) * 1000 / BirdMath.SAMPLE_RATE
        val endWall = System.currentTimeMillis() - lagMs
        pending.incrementAndGet()
        try {
            analysisExec.execute { analyze(end, endWall) }
        } catch (_: Throwable) {
            pending.decrementAndGet()
        }
    }

    private fun analyze(endSample: Long, endWallMs: Long) {
        try {
            val clf = classifier ?: return
            if (ClipPlayback.blocked()) return
            val s = app.prefs.value
            val pcm = ring.read(endSample - BirdMath.WINDOW_SAMPLES, BirdMath.WINDOW_SAMPLES) ?: return
            val scale = s.gain / 32768f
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
            for ((idx, conf) in hits.take(MAX_PER_WINDOW)) record(idx, conf, endSample, endWallMs, s)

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

    private fun record(index: Int, conf: Float, endSample: Long, endWallMs: Long, s: Settings) {
        val sci = app.labels.sci[index]
        val prev = recent[sci]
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
        )
        recent[sci] = Recent(id, conf, endWallMs)
        if (recent.size > 300) {
            val cutoff = endWallMs - 10 * 60_000L
            recent.entries.removeAll { it.value.createdWallMs < cutoff }
        }
        EngineStatus.update { it.copy(lastDetectionMs = begin) }
        if (s.saveClips) scheduleClip(id, sci, begin, endSample)
    }

    private fun scheduleClip(id: Long, sci: String, beginWallMs: Long, endSample: Long) {
        val sr = BirdMath.SAMPLE_RATE
        scope.launch {
            // Wait for the 3 s that come after the window, then cut: 3 s before + window + 3 s after.
            val wanted = endSample + 3L * sr
            var waits = 0
            while (ring.total < wanted && waits++ < 10) delay(500)
            val from = maxOf(0L, endSample - 6L * sr)
            val to = minOf(wanted, ring.total)
            val pcm = ring.read(from, (to - from).toInt()) ?: return@launch
            val conf = app.db.get(id)?.conf ?: return@launch // deleted in the meantime
            app.clips.save(id, sci, conf, beginWallMs, pcm)
        }
    }

    private companion object {
        const val TAG = "DetectionEngine"
        const val CLIP_SECONDS = 9
        const val MAX_PER_WINDOW = 3
    }
}

package com.jondude1.birdnetgo.engine

import android.content.Context
import android.graphics.Bitmap
import com.jondude1.birdnetgo.data.DetectionDb
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Writes detection clips (9 s: 3 s before, the 3 s window, 3 s after) with a spectrogram image next to each. */
class ClipStore(context: Context, private val db: DetectionDb) {

    val root: File = File(context.getExternalFilesDir(null) ?: context.filesDir, "clips").apply { mkdirs() }

    fun save(id: Long, sci: String, conf: Float, tsMs: Long, pcm: ShortArray) {
        val sub = SimpleDateFormat("yyyy/MM", Locale.US).format(Date(tsMs))
        val dir = File(root, sub).apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.US).format(Date(tsMs))
        val base = "${sci.replace(' ', '_')}_${(conf * 100).roundToInt()}p_$stamp"

        var audio = File(dir, "$base.m4a")
        if (!AacWriter.write(pcm, BirdMath.SAMPLE_RATE, audio)) {
            audio.delete()
            audio = File(dir, "$base.wav")
            WavWriter.write(pcm, BirdMath.SAMPLE_RATE, audio)
        }

        val spec = File(dir, "$base.png")
        val img = Spectrogram.render(pcm)
        val bmp = Bitmap.createBitmap(img.argb, img.width, img.height, Bitmap.Config.ARGB_8888)
        FileOutputStream(spec).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()

        db.setMedia(id, "$sub/${audio.name}", "$sub/${spec.name}")
    }

    /** Resolves a stored relative path, refusing anything that would leave the clip folder. */
    fun resolve(relative: String): File? {
        val f = File(root, relative).canonicalFile
        return if (f.path.startsWith(root.canonicalPath + File.separator) && f.isFile) f else null
    }

    fun delete(d: com.jondude1.birdnetgo.data.Detection) {
        d.clip?.let { resolve(it)?.delete() }
        d.spec?.let { resolve(it)?.delete() }
    }

    fun usedBytes(): Long = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** Drops clips older than [retentionDays] and then the oldest ones until under [maxMb]. */
    fun prune(retentionDays: Int, maxMb: Int) {
        if (retentionDays > 0) {
            val cutoff = System.currentTimeMillis() - retentionDays * 86_400_000L
            for (d in db.withClipsOlderThan(cutoff)) {
                delete(d)
                db.clearMedia(d.id)
            }
        }
        var used = usedBytes()
        val limit = maxMb.toLong() * 1024 * 1024
        while (used > limit) {
            val batch = db.withClipsOldestFirst(50)
            if (batch.isEmpty()) break
            for (d in batch) {
                delete(d)
                db.clearMedia(d.id)
            }
            used = usedBytes()
        }
        // Remove empty month folders
        root.walkBottomUp().filter { it.isDirectory && it != root && it.list().isNullOrEmpty() }.forEach { it.delete() }
    }
}

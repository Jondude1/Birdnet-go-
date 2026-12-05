package com.jondude1.birdnetgo.ui

import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jondude1.birdnetgo.BirdApp
import com.jondude1.birdnetgo.data.Detection
import com.jondude1.birdnetgo.engine.ClipPlayback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt

object Fmt {
    private val zone get() = ZoneId.systemDefault()
    private val timeFmt = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
    private val dateTimeFmt = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
    private val dateFmt = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)

    fun time(ms: Long): String = Instant.ofEpochMilli(ms).atZone(zone).format(timeFmt)
    fun dateTime(ms: Long): String = Instant.ofEpochMilli(ms).atZone(zone).format(dateTimeFmt)
    fun date(d: LocalDate): String = d.format(dateFmt)
    fun pct(conf: Float): String = "${(conf * 100).roundToInt()}%"

    fun bytes(b: Long): String = when {
        b >= 1L shl 30 -> "%.1f GB".format(b / (1L shl 30).toDouble())
        b >= 1L shl 20 -> "%.0f MB".format(b / (1L shl 20).toDouble())
        else -> "%.0f KB".format(b / 1024.0)
    }

    fun dayRange(d: LocalDate): Pair<Long, Long> =
        d.atStartOfDay(zone).toInstant().toEpochMilli() to d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
}

/** One clip at a time. */
object Playback {
    var playingId by mutableStateOf<Long?>(null)
        private set
    private var player: MediaPlayer? = null

    fun position(): Int = runCatching { player?.currentPosition ?: 0 }.getOrDefault(0)
    fun duration(): Int = runCatching { player?.duration ?: 0 }.getOrDefault(0)

    fun toggle(d: Detection) {
        if (playingId == d.id) {
            stop()
            return
        }
        stop()
        val file = d.clip?.let { BirdApp.instance.clips.resolve(it) } ?: return
        val mp = MediaPlayer()
        try {
            mp.setDataSource(file.path)
            mp.setOnCompletionListener { stop() }
            mp.setOnErrorListener { _, _, _ -> stop(); true }
            mp.prepare()
            ClipPlayback.active = true
            mp.start()
            player = mp
            playingId = d.id
        } catch (_: Exception) {
            mp.release()
            ClipPlayback.stopped()
        }
    }

    fun stop() {
        player?.let {
            runCatching { it.stop() }
            it.release()
        }
        player = null
        playingId = null
        ClipPlayback.stopped()
    }
}

private object ThumbCache {
    private val cache = LruCache<String, ImageBitmap>(80)
    fun get(key: String): ImageBitmap? = cache.get(key)
    fun put(key: String, value: ImageBitmap) {
        cache.put(key, value)
    }
}

@Composable
fun SpeciesThumb(sci: String, size: Dp = 52.dp, modifier: Modifier = Modifier) {
    val image by produceState<ImageBitmap?>(ThumbCache.get(sci), sci) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                BirdApp.instance.images.get(sci)?.let { BitmapFactory.decodeFile(it.path)?.asImageBitmap() }
                    ?.also { ThumbCache.put(sci, it) }
            }
        }
    }
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val img = image
        if (img != null) {
            Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Text("🐦", fontSize = (size.value * 0.45f).sp)
        }
    }
}

@Composable
fun SpectrogramView(spec: String?, progress: Float, modifier: Modifier = Modifier) {
    val image by produceState<ImageBitmap?>(null, spec) {
        value = withContext(Dispatchers.IO) {
            spec?.let { BirdApp.instance.clips.resolve(it) }
                ?.let { BitmapFactory.decodeFile(it.path)?.asImageBitmap() }
        }
    }
    Box(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black)
            .aspectRatio(1685f / 256f)
    ) {
        image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
        if (progress >= 0f) {
            Canvas(Modifier.fillMaxSize()) {
                val x = size.width * progress.coerceIn(0f, 1f)
                drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), strokeWidth = 3f)
            }
        }
    }
}

@Composable
fun StopIcon(tint: Color, size: Dp = 18.dp) {
    Canvas(Modifier.size(size)) {
        drawRoundRect(tint, size = Size(this.size.width, this.size.height), cornerRadius = CornerRadius(3f, 3f))
    }
}

@Composable
fun PlayStopButton(d: Detection) {
    if (d.clip == null) return
    val playing = Playback.playingId == d.id
    IconButton(onClick = { Playback.toggle(d) }) {
        if (playing) StopIcon(MaterialTheme.colorScheme.primary)
        else Icon(Icons.Default.PlayArrow, contentDescription = "Play", tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
fun DetectionRow(d: Detection, onClick: () -> Unit) {
    val app = BirdApp.instance
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpeciesThumb(d.sci)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                app.labels.commonFor(d.sci), style = MaterialTheme.typography.titleMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                d.sci, style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            val heardBy = if (d.source.isEmpty()) null else app.prefs.value.source(d.source)?.name
            Text(
                "${Fmt.time(d.tsMs)} · ${Fmt.pct(d.conf)}" + (heardBy?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        PlayStopButton(d)
    }
}

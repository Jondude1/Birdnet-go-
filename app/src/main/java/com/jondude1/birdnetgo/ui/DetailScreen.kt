package com.jondude1.birdnetgo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jondude1.birdnetgo.BirdApp
import com.jondude1.birdnetgo.data.Detection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun DetailScreen(id: Long, onBack: () -> Unit) {
    val app = BirdApp.instance
    val version by app.db.version.collectAsStateWithLifecycle()
    val detection by produceState<Detection?>(null, id, version) {
        value = withContext(Dispatchers.IO) { app.db.get(id) }
    }
    val d = detection
    var confirmDelete by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(-1f) }

    // Playhead on the spectrogram while the clip plays.
    LaunchedEffect(Playback.playingId, id) {
        if (Playback.playingId == id) {
            while (Playback.playingId == id) {
                val dur = Playback.duration()
                progress = if (dur > 0) Playback.position().toFloat() / dur else 0f
                delay(60)
            }
        }
        progress = -1f
    }
    DisposableEffect(id) { onDispose { if (Playback.playingId == id) Playback.stop() } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Spacer(Modifier.weight(1f))
            if (d != null) {
                IconButton({ confirmDelete = true }) { Icon(Icons.Default.Delete, "Delete detection") }
            }
        }
        if (d == null) {
            Text("This detection no longer exists.", Modifier.padding(16.dp))
            return@Column
        }

        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SpeciesThumb(d.sci, size = 96.dp)
                Spacer(Modifier.width(16.dp))
                Column {
                    Text(app.labels.commonFor(d.sci), style = MaterialTheme.typography.headlineSmall)
                    Text(
                        d.sci, style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text("Confidence ${Fmt.pct(d.conf)}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
            Text(Fmt.dateTime(d.tsMs), style = MaterialTheme.typography.bodyMedium)
            (if (d.source.isEmpty()) null else app.prefs.value.source(d.source)?.name)?.let {
                Text("Heard by $it", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (d.lat != null && d.lon != null) {
                Text(
                    "Heard at %.4f, %.4f".format(d.lat, d.lon),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (d.spec != null) SpectrogramView(d.spec, progress, Modifier.fillMaxWidth())

            if (d.clip != null) {
                val playing = Playback.playingId == d.id
                Button({ Playback.toggle(d) }, Modifier.fillMaxWidth()) {
                    if (playing) {
                        StopIcon(MaterialTheme.colorScheme.onPrimary)
                        Spacer(Modifier.width(8.dp))
                        Text("Stop")
                    } else {
                        Icon(Icons.Default.PlayArrow, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Play clip")
                    }
                }
                Text(
                    "9 seconds: 3 before, the detected window, 3 after.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    "No audio clip for this detection (clips are off, or it was cleaned up by the storage limit).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton({ onBack() }, Modifier.fillMaxWidth()) { Text("Back to list") }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmDelete && d != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this detection?") },
            text = { Text("The detection and its clip are removed from this phone.") },
            confirmButton = {
                TextButton({
                    confirmDelete = false
                    if (Playback.playingId == d.id) Playback.stop()
                    app.db.delete(d.id)?.let { app.clips.delete(it) }
                    onBack()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton({ confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

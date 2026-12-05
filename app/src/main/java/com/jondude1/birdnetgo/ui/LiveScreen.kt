package com.jondude1.birdnetgo.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jondude1.birdnetgo.BirdApp
import com.jondude1.birdnetgo.data.Detection
import com.jondude1.birdnetgo.engine.EngineStatus
import com.jondude1.birdnetgo.service.ListenService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

@Composable
fun LiveScreen(onOpen: (Long) -> Unit, onOpenSettings: () -> Unit) {
    val app = BirdApp.instance
    val ctx = LocalContext.current
    val status by EngineStatus.flow.collectAsStateWithLifecycle()
    val settings by app.prefs.flow.collectAsStateWithLifecycle()
    val version by app.db.version.collectAsStateWithLifecycle()

    val recent by produceState(emptyList<Detection>(), version) {
        value = withContext(Dispatchers.IO) { app.db.recent(25) }
    }
    val today by produceState(0 to 0, version) {
        value = withContext(Dispatchers.IO) {
            val (s, e) = Fmt.dayRange(LocalDate.now())
            val agg = app.db.speciesAgg(s, e)
            agg.sumOf { it.count } to agg.size
        }
    }

    // Cameras need no permission; only the phone microphone (when switched on) and the notification do.
    val micWanted = settings.sources.any { it.isMic && it.enabled }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (micWanted && result[Manifest.permission.RECORD_AUDIO] == false) {
            Toast.makeText(ctx, "Without microphone permission only the cameras will be heard", Toast.LENGTH_LONG).show()
        }
        ListenService.start(ctx)
    }

    fun startListening() {
        val missing = buildList {
            if (micWanted && !hasMic(ctx)) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (missing.isEmpty()) ListenService.start(ctx) else permissions.launch(missing.toTypedArray())
    }

    LazyColumn(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Card(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (status.running) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceVariant
                ),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        when {
                            status.listening -> "Listening"
                            status.running -> "Starting…"
                            else -> "Stopped"
                        },
                        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "${today.first} detections · ${today.second} species today",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    SourceRows(settings.sources, status.sources, status.running)
                    if (settings.activeSources.isEmpty()) {
                        Text(
                            "No camera has an address yet. Open Settings and enter the RTSP address of the back deck and front porch cameras.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        OutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) { Text("Open settings") }
                    }
                    if (status.listening) {
                        val details = buildList {
                            if (status.lastInferenceMs > 0) add("${status.lastInferenceMs} ms per 3 s window")
                            if (status.rangeSpecies >= 0) add("${status.rangeSpecies} species expected here")
                            else add(if (settings.useRangeFilter) "set a location to filter species" else "location filter off")
                            if (status.skipped > 0) add("${status.skipped} windows skipped")
                        }
                        Text(
                            details.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    status.message?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    if (status.running) {
                        Button(
                            onClick = { ListenService.stop(ctx) },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Stop listening") }
                    } else {
                        Button(
                            onClick = ::startListening,
                            enabled = settings.activeSources.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Start listening") }
                    }
                }
            }
        }

        if (status.running) {
            item {
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Dashboard", style = MaterialTheme.typography.titleMedium)
                        if (status.serverUrls.isEmpty()) {
                            Text(
                                "Connect to Wi-Fi to open the dashboard from another device.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        status.serverUrls.forEach { url ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(url, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                                TextButton({ copy(ctx, url) }) { Text("Copy") }
                            }
                        }
                        if (settings.password.isEmpty() && settings.bindAll) {
                            Text(
                                "Anyone on this network can open it. Set a password in Settings to lock it.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        item {
            Text(
                "Recent detections",
                Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleMedium,
            )
        }
        if (recent.isEmpty()) {
            item {
                Text(
                    if (status.listening) "Nothing yet. Detections appear here as soon as a bird is identified."
                    else "Tap Start listening. Detections from your cameras appear here as soon as a bird is identified.",
                    Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(recent, key = { it.id }) { d -> DetectionRow(d) { onOpen(d.id) } }
    }
}

private fun hasMic(ctx: Context) =
    ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

private fun copy(ctx: Context, text: String) {
    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
        .setPrimaryClip(ClipData.newPlainText("BirdNET-Go dashboard", text))
    Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
}

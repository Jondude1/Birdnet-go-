package com.jondude1.birdnetgo.ui

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jondude1.birdnetgo.BirdApp
import com.jondude1.birdnetgo.data.FrigateFinder
import com.jondude1.birdnetgo.data.RtspUrl
import com.jondude1.birdnetgo.data.SourceCfg
import com.jondude1.birdnetgo.data.Sources
import com.jondude1.birdnetgo.engine.EngineStatus
import com.jondude1.birdnetgo.engine.SourceState
import com.jondude1.birdnetgo.engine.SourceStatus
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Settings: the two outdoor cameras (built in), any extra cameras, and the phone microphone. */
@Composable
fun SourcesSection() {
    val app = BirdApp.instance
    val s by app.prefs.flow.collectAsStateWithLifecycle()
    val status by EngineStatus.flow.collectAsStateWithLifecycle()

    Section("Cameras and microphone") {
        Hint(
            "BirdNET listens to the sound of each camera's RTSP stream. Enter the address of each camera below " +
                "(for example rtsp://192.168.1.20:554/stream1). If you run Frigate, its go2rtc restream works well " +
                "and avoids a second connection to the camera: rtsp://<frigate address>:8554/<camera name>."
        )
        FrigateFinderCard()
        s.sources.forEach { cfg ->
            SourceEditor(cfg, status.sources.firstOrNull { it.id == cfg.id }, status.running)
        }
        OutlinedButton({
            app.prefs.update {
                val id = Sources.newId(sources)
                val n = sources.count { !it.builtIn } + 1
                copy(sources = sources + SourceCfg(id, "Camera $n", SourceCfg.TYPE_RTSP))
            }
        }) { Text("Add another camera") }
        Hint(
            "Camera microphones are small, so expect fewer and less certain detections than from a good microphone. " +
                "Cameras that send 8 kHz sound (G.711) only carry the lower part of a bird's voice; AAC at 16 kHz or " +
                "more works better. Turn the camera's microphone on in its own app, and raise the gain here if a stream is quiet."
        )
    }
}

@Composable
private fun SourceEditor(cfg: SourceCfg, live: SourceStatus?, serviceRunning: Boolean) {
    val app = BirdApp.instance
    val ctx = LocalContext.current

    fun change(block: SourceCfg.() -> SourceCfg) {
        app.prefs.update { copy(sources = sources.map { if (it.id == cfg.id) it.block() else it }) }
    }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) change { copy(enabled = true) }
        else Toast.makeText(ctx, "Microphone permission is needed to use the phone microphone", Toast.LENGTH_LONG).show()
    }

    var name by remember(cfg.id, cfg.name) { mutableStateOf(cfg.name) }
    var url by remember(cfg.id, cfg.url) { mutableStateOf(cfg.url) }
    var user by remember(cfg.id, cfg.username) { mutableStateOf(cfg.username) }
    var pass by remember(cfg.id, cfg.password) { mutableStateOf(cfg.password) }
    val dirty = !cfg.isMic && (name != cfg.name || url != cfg.url || user != cfg.username || pass != cfg.password)

    OutlinedCard(Modifier.fillMaxWidth(), colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(cfg.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    StatusLine(cfg, live, serviceRunning)
                }
                Switch(cfg.enabled, { on ->
                    if (!on) {
                        change { copy(enabled = false) }
                    } else if (cfg.isMic && ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        micPermission.launch(Manifest.permission.RECORD_AUDIO)
                    } else {
                        change { copy(enabled = true) }
                    }
                })
            }

            if (!cfg.isMic) {
                if (!cfg.builtIn) {
                    OutlinedTextField(
                        name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true,
                    )
                }
                OutlinedTextField(
                    url, { url = it.trim() }, Modifier.fillMaxWidth(),
                    label = { Text("RTSP address") }, placeholder = { Text("rtsp://192.168.1.20:554/stream1") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        user, { user = it }, Modifier.weight(1f), label = { Text("Username") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    )
                    OutlinedTextField(
                        pass, { pass = it }, Modifier.weight(1f), label = { Text("Password") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        {
                            if (url.isNotEmpty() && !RtspUrl.isValid(url)) {
                                Toast.makeText(ctx, "The address should look like rtsp://host:554/path", Toast.LENGTH_LONG).show()
                            } else {
                                change { copy(name = name.trim().ifEmpty { cfg.name }, url = url, username = user.trim(), password = pass) }
                                Toast.makeText(ctx, "Saved", Toast.LENGTH_SHORT).show()
                            }
                        },
                        enabled = dirty,
                    ) { Text("Save") }
                    if (!cfg.builtIn) {
                        TextButton({
                            app.prefs.update { copy(sources = sources.filter { it.id != cfg.id }) }
                        }) { Text("Remove camera", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }

            SliderRow("Gain", "×%.1f".format(cfg.gain), cfg.gain, 1f..12f) { v ->
                change { copy(gain = (v * 10).roundToInt() / 10f) }
            }
        }
    }
}

@Composable
private fun StatusLine(cfg: SourceCfg, live: SourceStatus?, serviceRunning: Boolean) {
    val (text, color) = describe(cfg, live, serviceRunning)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Dot(color)
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** One line per source for the Live tab: state, level meter while live, and the reason when something is wrong. */
@Composable
fun SourceRows(sources: List<SourceCfg>, status: List<SourceStatus>, running: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        sources.forEach { cfg ->
            val live = status.firstOrNull { it.id == cfg.id }
            val (text, color) = describe(cfg, live, running)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Dot(color)
                    Spacer(Modifier.width(8.dp))
                    Text(cfg.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (running && live?.state == SourceState.LIVE) {
                    LinearProgressIndicator(
                        progress = { ((live.levelDb + 70f) / 70f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                val problem = live?.message
                if (running && problem != null) {
                    Text(problem, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun Dot(color: Color) {
    Box(Modifier.size(10.dp).background(color, CircleShape))
}

@Composable
private fun describe(cfg: SourceCfg, live: SourceStatus?, serviceRunning: Boolean): Pair<String, Color> {
    val scheme = MaterialTheme.colorScheme
    val grey = scheme.outline
    return when {
        !cfg.enabled -> "Off" to grey
        !cfg.ready -> "Needs an address" to grey
        !serviceRunning || live == null -> "Ready" to grey
        else -> when (live.state) {
            SourceState.LIVE -> (live.detail?.let { "Live · $it" } ?: "Live") to scheme.primary
            SourceState.CONNECTING -> "Connecting…" to scheme.tertiary
            SourceState.NO_AUDIO -> "No sound" to scheme.error
            SourceState.ERROR -> "Problem" to scheme.error
            SourceState.OFF -> "Off" to grey
        }
    }
}


/** Asks a Frigate server for its camera names and lets you tap which one is which. */
@Composable
private fun FrigateFinderCard() {
    val app = BirdApp.instance
    val ctx = LocalContext.current
    val s by app.prefs.flow.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var address by remember(s.frigateHost) { mutableStateOf(s.frigateHost) }
    var busy by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<FrigateFinder.Found?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun assign(name: String, sourceId: String?) {
        val f = found ?: return
        val url = FrigateFinder.restreamUrl(f.host, name)
        app.prefs.update {
            if (sourceId != null && sources.any { it.id == sourceId }) {
                copy(sources = sources.map { if (it.id == sourceId) it.copy(url = url, enabled = true) else it })
            } else {
                val id = Sources.newId(sources)
                copy(sources = sources + SourceCfg(id, name.replace('_', ' ').replaceFirstChar { it.uppercase() }, SourceCfg.TYPE_RTSP, url = url))
            }
        }
        val label = app.prefs.value.sources.firstOrNull { it.url == url }?.name ?: name
        Toast.makeText(ctx, "$label now listens to $name", Toast.LENGTH_SHORT).show()
    }

    OutlinedCard(Modifier.fillMaxWidth(), colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Find cameras in Frigate", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "Enter the address of the machine that runs Frigate. The phone asks it for its camera names, " +
                    "then you tap which one is which.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                address, { address = it }, Modifier.fillMaxWidth(),
                label = { Text("Frigate address") }, placeholder = { Text("192.168.1.50  or  frigate.local") },
                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            Button(
                {
                    busy = true
                    error = null
                    found = null
                    scope.launch {
                        try {
                            val result = FrigateFinder.find(address)
                            app.prefs.update { copy(frigateHost = address.trim()) }
                            found = result
                        } catch (e: FrigateFinder.NotFound) {
                            error = if (e.tried.isEmpty()) "That does not look like an address."
                            else "Frigate did not answer at ${e.tried.joinToString(", ")}. Is the phone on the same Wi-Fi " +
                                "(or Tailscale), and is Frigate's port 5000 or go2rtc's port 1984 open?"
                        } catch (e: Exception) {
                            error = e.message ?: e.javaClass.simpleName
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = address.isNotBlank() && !busy,
            ) { Text(if (busy) "Looking…" else "Find cameras") }
            error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }

            found?.let { f ->
                Text("Found via ${f.via}. Tap what each one is:", style = MaterialTheme.typography.bodyMedium)
                f.streams.forEach { name ->
                    val guess = FrigateFinder.guessSource(name)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ChoiceButton("Back deck", guess == SourceCfg.ID_BACK_DECK) { assign(name, SourceCfg.ID_BACK_DECK) }
                            ChoiceButton("Front porch", guess == SourceCfg.ID_FRONT_PORCH) { assign(name, SourceCfg.ID_FRONT_PORCH) }
                            ChoiceButton("Other", false) { assign(name, null) }
                        }
                    }
                }
                if (f.streams.isEmpty()) {
                    Text(
                        "Frigate answered, but none of its cameras has a go2rtc stream to listen to.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                    )
                }
                if (f.camerasWithoutStream.isNotEmpty()) {
                    Text(
                        "No go2rtc stream (add one in Frigate's config to listen to these): " +
                            f.camerasWithoutStream.joinToString(", "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    "Each choice fills in rtsp://${f.host}:${FrigateFinder.RTSP_PORT}/<name> below. " +
                        "Frigate's restream normally needs no login.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ChoiceButton(text: String, suggested: Boolean, onClick: () -> Unit) {
    if (suggested) Button(onClick, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp)) { Text(text) }
    else OutlinedButton(onClick, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp)) { Text(text) }
}

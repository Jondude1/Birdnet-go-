package com.jondude1.birdnetgo.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jondude1.birdnetgo.BirdApp
import com.jondude1.birdnetgo.engine.EngineStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val STORAGE_MB = listOf(512, 1024, 2048, 4096, 8192, 16384)
private val RETENTION_DAYS = listOf(0, 7, 14, 30, 60, 90, 180, 365)

@Composable
fun SettingsScreen() {
    val app = BirdApp.instance
    val ctx = LocalContext.current
    val s by app.prefs.flow.collectAsStateWithLifecycle()
    val status by EngineStatus.flow.collectAsStateWithLifecycle()

    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Section("Detection") {
            SliderRow("Confidence threshold", "${(s.threshold * 100).roundToInt()}%", s.threshold, 0.3f..0.99f) { v ->
                app.prefs.update { copy(threshold = (v * 100).roundToInt() / 100f) }
            }
            Hint("Only birds the model is at least this sure about are recorded. Raise it if you get false alarms.")
            SliderRow("Sensitivity", "%.2f".format(s.sensitivity), s.sensitivity, 0.5f..1.5f) { v ->
                app.prefs.update { copy(sensitivity = (v * 20).roundToInt() / 20f) }
            }
            SliderRow("Window overlap", "%.1f s".format(s.overlapSec), s.overlapSec, 0f..2.5f, steps = 4) { v ->
                app.prefs.update { copy(overlapSec = (v * 2).roundToInt() / 2f) }
            }
            Hint("More overlap catches calls that straddle two 3-second windows, at the cost of battery.")
            SliderRow("Microphone gain", "×%.1f".format(s.gain), s.gain, 1f..10f) { v ->
                app.prefs.update { copy(gain = (v * 10).roundToInt() / 10f) }
            }
            SliderRow("Same species again after", "${s.mergeSec} s", s.mergeSec.toFloat(), 5f..60f) { v ->
                app.prefs.update { copy(mergeSec = v.roundToInt()) }
            }
        }

        Section("Location filter") {
            SwitchRow("Only species expected here, this week", s.useRangeFilter) { on ->
                app.prefs.update { copy(useRangeFilter = on) }
            }
            Hint(
                "BirdNET's location model removes birds that don't live in your area at this time of year. " +
                    "It cuts false positives a lot, but needs your coordinates."
            )
            LocationFields()
            if (s.useRangeFilter) {
                SliderRow("Strictness", "%.2f".format(s.rangeThreshold), s.rangeThreshold, 0.01f..0.2f) { v ->
                    app.prefs.update { copy(rangeThreshold = (v * 100).roundToInt() / 100f) }
                }
                if (status.rangeSpecies >= 0) Hint("${status.rangeSpecies} species are allowed right now.")
            }
        }

        Section("Language") {
            val langs = remember { app.labels.available() }
            var open by remember { mutableStateOf(false) }
            Box {
                OutlinedButton({ open = true }) { Text(langs.firstOrNull { it.code == s.language }?.name ?: s.language) }
                DropdownMenu(open, { open = false }) {
                    langs.forEach { l ->
                        DropdownMenuItem(
                            text = { Text(l.name) },
                            onClick = {
                                app.prefs.update { copy(language = l.code) }
                                app.labels.reloadIfNeeded()
                                open = false
                            },
                        )
                    }
                }
            }
            Hint("Bird names in the app and on the dashboard.")
        }

        Section("Audio clips") {
            SwitchRow("Save a clip of every detection", s.saveClips) { on -> app.prefs.update { copy(saveClips = on) } }
            val usedBytes by produceState(0L, s.saveClips) { value = withContext(Dispatchers.IO) { app.clips.usedBytes() } }
            Hint("Using ${Fmt.bytes(usedBytes)} on this phone.")
            DiscreteRow("Keep at most", STORAGE_MB, s.maxClipMb, { if (it >= 1024) "${it / 1024} GB" else "$it MB" }) { v ->
                app.prefs.update { copy(maxClipMb = v) }
            }
            DiscreteRow("Delete clips after", RETENTION_DAYS, s.retentionDays, { if (it == 0) "never" else "$it days" }) { v ->
                app.prefs.update { copy(retentionDays = v) }
            }
            Hint("The detection stays in the list when its clip is cleaned up. The oldest clips go first.")
        }

        Section("Dashboard server") {
            ServerFields()
        }

        Section("Keep it running") {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
            val ignoring = pm.isIgnoringBatteryOptimizations(ctx.packageName)
            Text(
                if (ignoring) "Battery optimisation is off for this app."
                else "Android may stop the app in the background to save battery. Allow it to run unrestricted.",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (!ignoring) {
                OutlinedButton({
                    ctx.startActivity(
                        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }) { Text("Allow background running") }
            }
            Hint("Leave the phone plugged in: listening all day uses the processor continuously.")
        }

        UpdateCard()

        Section("About") {
            Text(
                "BirdNET-Go for Android runs BirdNET v2.4 on this phone. The model comes from the K. Lisa Yang Center " +
                    "for Conservation Bioacoustics (Cornell Lab of Ornithology) and Chemnitz University of Technology; " +
                    "the model files and labels are taken from BirdNET-Go by Tomi P. Hakala. " +
                    "Licensed CC BY-NC-SA 4.0: personal, non-commercial use.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "Bird pictures are loaded from Wikipedia when the phone is online.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ---------------------------------------------------------------------- groups with local state

@Composable
private fun LocationFields() {
    val app = BirdApp.instance
    val ctx = LocalContext.current
    val s by app.prefs.flow.collectAsStateWithLifecycle()
    var lat by remember(s.latitude) { mutableStateOf(if (s.latitude.isNaN()) "" else "%.4f".format(s.latitude)) }
    var lon by remember(s.longitude) { mutableStateOf(if (s.longitude.isNaN()) "" else "%.4f".format(s.longitude)) }

    fun useLocation() {
        val loc = lastLocation(ctx)
        if (loc == null) {
            Toast.makeText(ctx, "No location available yet. Open a maps app once, or type the coordinates.", Toast.LENGTH_LONG).show()
        } else {
            app.prefs.update { copy(latitude = loc.latitude, longitude = loc.longitude, useRangeFilter = true) }
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.any { it }) useLocation()
        else Toast.makeText(ctx, "Location permission denied. You can type the coordinates instead.", Toast.LENGTH_LONG).show()
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            lat, { lat = it }, Modifier.weight(1f), label = { Text("Latitude") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
        OutlinedTextField(
            lon, { lon = it }, Modifier.weight(1f), label = { Text("Longitude") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({
            val hasPermission = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (hasPermission) useLocation()
            else permission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
        }) { Text("Use phone location") }
        Button({
            val la = lat.trim().toDoubleOrNull()
            val lo = lon.trim().toDoubleOrNull()
            if (la == null || lo == null || la !in -90.0..90.0 || lo !in -180.0..180.0) {
                Toast.makeText(ctx, "Enter a latitude (-90 to 90) and longitude (-180 to 180)", Toast.LENGTH_LONG).show()
            } else {
                app.prefs.update { copy(latitude = la, longitude = lo) }
            }
        }) { Text("Save") }
    }
}

@Composable
private fun ServerFields() {
    val app = BirdApp.instance
    val ctx = LocalContext.current
    val s by app.prefs.flow.collectAsStateWithLifecycle()
    var port by remember(s.port) { mutableStateOf(s.port.toString()) }
    var password by remember(s.password) { mutableStateOf(s.password) }

    SwitchRow("Reachable from other devices on the network", s.bindAll) { on -> app.prefs.update { copy(bindAll = on) } }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            port, { port = it.filter(Char::isDigit).take(5) }, Modifier.weight(1f), label = { Text("Port") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        OutlinedTextField(
            password, { password = it }, Modifier.weight(2f), label = { Text("Password (optional)") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
        )
    }
    Button({
        val p = port.toIntOrNull()
        if (p == null || p !in 1024..65535) {
            Toast.makeText(ctx, "Port must be between 1024 and 65535", Toast.LENGTH_LONG).show()
        } else {
            app.prefs.update { copy(port = p, password = password) }
            Toast.makeText(ctx, "Saved", Toast.LENGTH_SHORT).show()
        }
    }) { Text("Save server settings") }
    Hint(
        "The dashboard shows live detections, species and audio clips in any browser, and offers a read-only " +
            "BirdNET-Go style API at /api/v2. The login name can be anything; with a password set, the browser asks for it. " +
            "The connection is plain HTTP, so keep it on your home network."
    )
}

private fun lastLocation(ctx: Context): Location? {
    val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    return lm.getProviders(true).mapNotNull {
        try {
            lm.getLastKnownLocation(it)
        } catch (_: SecurityException) {
            null
        }
    }.maxByOrNull { it.time }
}

// ---------------------------------------------------------------------- building blocks

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked, onChange)
    }
}

@Composable
private fun SliderRow(
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onChange: (Float) -> Unit,
) {
    Column {
        Row(Modifier.fillMaxWidth()) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(valueText, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value.coerceIn(range), onChange, valueRange = range, steps = steps)
    }
}

@Composable
private fun DiscreteRow(title: String, options: List<Int>, selected: Int, label: (Int) -> String, onChange: (Int) -> Unit) {
    val index = options.indexOfFirst { it == selected }.let { if (it >= 0) it else options.indexOfFirst { o -> o >= selected }.coerceAtLeast(0) }
    Column {
        Row(Modifier.fillMaxWidth()) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(label(options[index]), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            index.toFloat(), { onChange(options[it.roundToInt().coerceIn(0, options.lastIndex)]) },
            valueRange = 0f..options.lastIndex.toFloat(), steps = options.size - 2,
        )
    }
}

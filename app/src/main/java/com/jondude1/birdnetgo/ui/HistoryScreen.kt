package com.jondude1.birdnetgo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jondude1.birdnetgo.BirdApp
import com.jondude1.birdnetgo.data.Detection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(speciesFilter: String?, onClearFilter: () -> Unit, onOpen: (Long) -> Unit) {
    val app = BirdApp.instance
    val version by app.db.version.collectAsStateWithLifecycle()
    var dayText by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val day = LocalDate.parse(dayText)

    val rows by produceState(emptyList<Detection>(), version, dayText, speciesFilter) {
        value = withContext(Dispatchers.IO) {
            if (speciesFilter != null) {
                app.db.list(0L, Long.MAX_VALUE / 2, listOf(speciesFilter), null, 300, 0)
            } else {
                val (s, e) = Fmt.dayRange(day)
                app.db.list(s, e, null, null, 500, 0)
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (speciesFilter != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                InputChip(
                    selected = true, onClick = onClearFilter,
                    label = { Text(app.labels.commonFor(speciesFilter)) },
                    trailingIcon = { Text("✕") },
                )
                Text("  all days", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ dayText = day.minusDays(1).toString() }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous day") }
                TextButton({ picking = true }, Modifier.weight(1f)) {
                    Text(
                        when (day) {
                            LocalDate.now() -> "Today"
                            LocalDate.now().minusDays(1) -> "Yesterday"
                            else -> Fmt.date(day)
                        },
                        style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
                    )
                }
                IconButton({ dayText = day.plusDays(1).toString() }, enabled = day < LocalDate.now()) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next day")
                }
            }
        }

        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (rows.isEmpty()) {
                item {
                    Text(
                        "No detections.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(rows, key = { it.id }) { d -> DetectionRow(d) { onOpen(d.id) } }
        }
    }

    if (picking) {
        val state = rememberDatePickerState(initialSelectedDateMillis = day.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton({
                    state.selectedDateMillis?.let {
                        // The picker works in UTC midnight; read it back as a plain date.
                        val picked = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
                        dayText = minOf(picked, LocalDate.now()).toString()
                    }
                    picking = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton({ picking = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }
}

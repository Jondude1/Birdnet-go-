package com.jondude1.birdnetgo.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jondude1.birdnetgo.BirdApp
import com.jondude1.birdnetgo.data.SpeciesAgg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

private enum class Scope(val label: String) { Today("Today"), Week("7 days"), All("All time") }

@Composable
fun SpeciesScreen(onOpenSpecies: (String) -> Unit) {
    val app = BirdApp.instance
    val version by app.db.version.collectAsStateWithLifecycle()
    var scopeName by rememberSaveable { mutableStateOf(Scope.Today.name) }
    val scope = Scope.valueOf(scopeName)

    val rows by produceState(emptyList<SpeciesAgg>(), version, scopeName) {
        value = withContext(Dispatchers.IO) {
            val today = LocalDate.now()
            val (_, end) = Fmt.dayRange(today)
            val start = when (scope) {
                Scope.Today -> Fmt.dayRange(today).first
                Scope.Week -> Fmt.dayRange(today.minusDays(6)).first
                Scope.All -> 0L
            }
            app.db.speciesAgg(start, end)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Scope.entries.forEach { s ->
                FilterChip(selected = scope == s, onClick = { scopeName = s.name }, label = { Text(s.label) })
            }
        }
        Text(
            "${rows.size} species · ${rows.sumOf { it.count }} detections",
            Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyColumn(Modifier.fillMaxSize()) {
            if (rows.isEmpty()) {
                item {
                    Text(
                        "No species yet.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(rows, key = { it.sci }) { a ->
                Row(
                    Modifier.fillMaxWidth().clickable { onOpenSpecies(a.sci) }.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SpeciesThumb(a.sci)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            app.labels.commonFor(a.sci), style = MaterialTheme.typography.titleMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            a.sci, style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "Last ${Fmt.dateTime(a.lastMs)} · best ${Fmt.pct(a.maxConf)}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text("${a.count}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

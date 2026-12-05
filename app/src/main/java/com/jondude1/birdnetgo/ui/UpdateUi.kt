package com.jondude1.birdnetgo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jondude1.birdnetgo.BuildConfig
import com.jondude1.birdnetgo.update.UpdateState
import com.jondude1.birdnetgo.update.Updater
import kotlinx.coroutines.launch

/** "Update available - Update / Later" strip shown above every screen. */
@Composable
fun UpdateBanner() {
    val state by Updater.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    when (val s = state) {
        is UpdateState.Available -> BannerSurface {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Update available — v${s.info.build}",
                    Modifier.weight(1f), color = MaterialTheme.colorScheme.onPrimaryContainer,
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton({ Updater.dismiss() }) { Text("Later") }
                Button({ scope.launch { Updater.downloadAndInstall(ctx, s.info) } }) { Text("Update") }
            }
        }

        is UpdateState.Downloading -> BannerSurface {
            Column(Modifier.fillMaxWidth().padding(16.dp, 8.dp)) {
                Text("Downloading update…", color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.bodyMedium)
                if (s.progress >= 0f) LinearProgressIndicator(progress = { s.progress }, Modifier.fillMaxWidth().padding(top = 6.dp))
                else LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
            }
        }

        is UpdateState.Ready -> BannerSurface {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Update downloaded — allow installs from this app, then tap Install",
                    Modifier.weight(1f), color = MaterialTheme.colorScheme.onPrimaryContainer,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button({ Updater.installPending(ctx) }) { Text("Install") }
            }
        }

        else -> Unit
    }
}

@Composable
private fun BannerSurface(content: @Composable () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) { content() }
}

/** Settings card: installed version plus a manual "Check for updates". */
@Composable
fun UpdateCard() {
    val state by Updater.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("App updates", style = MaterialTheme.typography.titleMedium)
            Text("Installed version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium)
            val line = when (val s = state) {
                UpdateState.Idle -> "The app checks GitHub for new versions on its own."
                UpdateState.Checking -> "Checking…"
                is UpdateState.UpToDate -> "You have the latest version."
                is UpdateState.Available -> "Version ${s.info.build} is available."
                is UpdateState.Downloading -> "Downloading…"
                is UpdateState.Ready -> "Downloaded. Tap Install to finish."
                is UpdateState.Failed -> s.message
            }
            Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ scope.launch { Updater.check(force = true) } }) { Text("Check for updates") }
                when (val s = state) {
                    is UpdateState.Available -> Button({ scope.launch { Updater.downloadAndInstall(ctx, s.info) } }) { Text("Install v${s.info.build}") }
                    is UpdateState.Ready -> Button({ Updater.installPending(ctx) }) { Text("Install") }
                    else -> Unit
                }
            }
        }
    }
}

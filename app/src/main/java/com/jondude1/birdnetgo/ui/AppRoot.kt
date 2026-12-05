package com.jondude1.birdnetgo.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.jondude1.birdnetgo.update.Updater

private enum class Tab(val label: String, val icon: ImageVector) {
    Live("Live", Icons.Default.Home),
    History("History", Icons.AutoMirrored.Filled.List),
    Species("Species", Icons.Default.Star),
    Settings("Settings", Icons.Default.Settings),
}

@Composable
fun AppRoot() {
    var tabName by rememberSaveable { mutableStateOf(Tab.Live.name) }
    var detailId by rememberSaveable { mutableStateOf<Long?>(null) }
    var speciesFilter by rememberSaveable { mutableStateOf<String?>(null) }
    val tab = Tab.valueOf(tabName)

    // Quiet update check every time the app comes to the foreground (throttled to 30 min inside).
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { Updater.check(force = false) }
    }

    BackHandler(enabled = detailId != null) { detailId = null }
    BackHandler(enabled = detailId == null && tab != Tab.Live) { tabName = Tab.Live.name }

    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = {
                            if (t != Tab.History) speciesFilter = null
                            detailId = null
                            tabName = t.name
                        },
                        icon = { Icon(t.icon, contentDescription = t.label) },
                        label = { Text(t.label) },
                    )
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            UpdateBanner()
            Box(Modifier.weight(1f)) {
                val id = detailId
                when {
                    id != null -> DetailScreen(id) { detailId = null }
                    tab == Tab.Live -> LiveScreen(onOpen = { detailId = it }, onOpenSettings = { tabName = Tab.Settings.name })
                    tab == Tab.History -> HistoryScreen(
                        speciesFilter = speciesFilter,
                        onClearFilter = { speciesFilter = null },
                        onOpen = { detailId = it },
                    )
                    tab == Tab.Species -> SpeciesScreen(onOpenSpecies = {
                        speciesFilter = it
                        tabName = Tab.History.name
                    })
                    else -> SettingsScreen()
                }
            }
        }
    }
}

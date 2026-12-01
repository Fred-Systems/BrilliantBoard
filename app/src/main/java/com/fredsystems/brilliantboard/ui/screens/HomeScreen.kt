package com.fredsystems.brilliantboard.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.fredsystems.brilliantboard.data.repository.SyncGameLimits
import com.fredsystems.brilliantboard.domain.model.Platform
import com.fredsystems.brilliantboard.domain.model.PlayerProfile
import com.fredsystems.brilliantboard.ui.HomeViewModel
import com.fredsystems.brilliantboard.ui.SettingsViewModel
import com.fredsystems.brilliantboard.ui.common.EmptyState
import com.fredsystems.brilliantboard.ui.common.SectionCard
import com.fredsystems.brilliantboard.ui.common.StatTile
import com.fredsystems.brilliantboard.ui.navigation.Screen
import org.koin.androidx.compose.koinViewModel

@Composable
fun HomeScreen(
    onNavigate: (String) -> Unit,
    viewModel: HomeViewModel = koinViewModel(),
    searchViewModel: com.fredsystems.brilliantboard.ui.SearchViewModel = koinViewModel(),
    settingsViewModel: SettingsViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsState()
    val settings by settingsViewModel.state.collectAsState()
    var username by remember { mutableStateOf("") }
    var platform by remember { mutableStateOf(Platform.CHESS_COM) }
    var gameLimit by remember { mutableStateOf(settings.settings.syncGameLimit) }
    var customLimit by remember { mutableStateOf("") }
    var syncAllLimit by remember { mutableStateOf(SyncGameLimits.SYNC_ALL_DEFAULT) }
    var pendingUnlink by remember { mutableStateOf<PlayerProfile?>(null) }
    var limitLoaded by remember { mutableStateOf(false) }
    val resolvedLimit = if (gameLimit == SyncGameLimits.CUSTOM) {
        SyncGameLimits.parse(customLimit)
    } else gameLimit
    LaunchedEffect(settings.settings.syncGameLimit) {
        if (!limitLoaded) {
            gameLimit = settings.settings.syncGameLimit
            syncAllLimit = settings.settings.syncAllLimit
            limitLoaded = true
        }
    }
    LaunchedEffect(Unit) { viewModel.refresh() }

    LazyColumn(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            androidx.compose.foundation.layout.Box(
                Modifier
                    .fillMaxWidth()
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                    .background(
                        androidx.compose.ui.graphics.Brush.linearGradient(
                            listOf(
                                androidx.compose.ui.graphics.Color(0xFF123B3A),
                                androidx.compose.ui.graphics.Color(0xFF142133),
                                androidx.compose.ui.graphics.Color(0xFF0B0C10),
                            ),
                        ),
                    )
                    .padding(18.dp),
            ) {
                Column {
                    Text("BrilliantBoard", style = MaterialTheme.typography.headlineMedium,
                        color = com.fredsystems.brilliantboard.ui.theme.Accent)
                    Text("Chess intelligence · preparation · review",
                        style = MaterialTheme.typography.bodyMedium,
                        color = androidx.compose.ui.graphics.Color(0xFFB9C4CC))
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile("Accounts", state.accounts.size.toString(), modifier = Modifier.weight(1f))
                        StatTile("Games", state.totalGames.toString(), modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        item {
            SectionCard(title = "Link your account") {
                com.fredsystems.brilliantboard.ui.common.UsernameSearchField(
                    value = username,
                    onValueChange = { username = it },
                    label = "Username (smart search)",
                    searchViewModel = searchViewModel,
                    onSelected = { suggestion ->
                        username = suggestion.username
                        platform = suggestion.platform
                    },
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Platform.entries.forEach { option ->
                        FilterChip(
                            selected = platform == option,
                            onClick = { platform = option },
                            label = { Text(option.label) },
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("Games to check", style = MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    (SyncGameLimits.presets + SyncGameLimits.CUSTOM).forEach { option ->
                        FilterChip(
                            selected = gameLimit == option,
                            onClick = { gameLimit = option },
                            label = {
                                Text(if (option == SyncGameLimits.CUSTOM) "Custom" else SyncGameLimits.label(option))
                            },
                            modifier = Modifier.padding(end = 6.dp),
                        )
                    }
                }
                if (gameLimit == SyncGameLimits.CUSTOM) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = customLimit,
                        onValueChange = { customLimit = it },
                        label = { Text("Number of games (or 'all')") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Default: last 500 games. More games take longer to sync, but syncing runs in the " +
                        "background, so you don't have to keep the app open. Your 10 newest games are " +
                        "analysed automatically and every analysis is saved locally.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        resolvedLimit?.let { viewModel.link(username.trim(), platform, it) }
                    },
                    enabled = !state.busy && username.isNotBlank() && resolvedLimit != null,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (state.busy) "Linking…" else "Import & sync in background") }
            }
        }

        item {
            SectionCard(title = "My profiles") {
                Text("Sync all: latest ${SyncGameLimits.label(syncAllLimit)} games",
                    style = MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    SyncGameLimits.presets.forEach { limit ->
                        FilterChip(
                            selected = syncAllLimit == limit,
                            onClick = { syncAllLimit = limit },
                            label = { Text(SyncGameLimits.label(limit)) },
                            modifier = Modifier.padding(end = 6.dp),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { viewModel.syncAll(syncAllLimit) },
                    enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Sync all in background") }
                if (state.syncRunning) {
                    Spacer(Modifier.height(8.dp))
                    Text(state.syncStatus ?: "Syncing…", style = MaterialTheme.typography.bodySmall)
                    LinearProgressIndicator(
                        progress = { state.syncProgress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(
                        onClick = { viewModel.cancelSync() },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Cancel sync") }
                }
                Spacer(Modifier.height(8.dp))
                if (state.accounts.isEmpty()) {
                    EmptyState("Link a Chess.com or Lichess account to begin")
                } else {
                    state.accounts.forEach { account ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${account.displayLabel} · ${account.platform.label}")
                                if (account.lastSyncedAt > 0L) {
                                    val age = System.currentTimeMillis() - account.lastSyncedAt
                                    Text(
                                        if (age < 60 * 60 * 1000) "Synced ${age / 60000}m ago"
                                        else "Synced ${age / 3600000}h ago",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Text(account.ratings.values.sortedDescending().firstOrNull()?.toString() ?: "—")
                            Text(
                                "✕",
                                color = com.fredsystems.brilliantboard.ui.theme.Danger,
                                modifier = Modifier.padding(start = 10.dp).clickable {
                                    pendingUnlink = account
                                },
                            )
                        }
                    }
                }
            }
        }

        item {
            SectionCard(title = "Tools") {
                listOf(
                    Screen.MyProfile to "Opening leaks, clock IQ, tilt & phase analytics",
                    Screen.Scout to "Build an opponent preparation dossier",
                    Screen.Review to "Stockfish review with accuracy and badges",
                    Screen.Sandbox to "Free analysis, FEN/PGN and opening explorer",
                ).forEach { (screen, description) ->
                    Button(
                        onClick = { onNavigate(screen.route) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Column(horizontalAlignment = Alignment.Start) {
                        Text(screen.label)
                        Text(description, style = MaterialTheme.typography.bodySmall)
                    } }
                    Spacer(Modifier.height(4.dp))
                }
            }
        }

        state.message?.let { message ->
            item { Text(message, color = MaterialTheme.typography.bodySmall.color) }
        }
    }

    pendingUnlink?.let { account ->
        AlertDialog(
            onDismissRequest = { pendingUnlink = null },
            title = { Text("Remove ${account.displayLabel}?") },
            text = { Text("This deletes the linked account, its downloaded games and local sync state from this device.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.unlink(account)
                    pendingUnlink = null
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { pendingUnlink = null }) { Text("Cancel") } },
        )
    }
}

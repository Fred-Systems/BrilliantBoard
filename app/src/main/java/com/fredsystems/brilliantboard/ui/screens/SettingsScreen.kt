package com.fredsystems.brilliantboard.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.fredsystems.brilliantboard.BuildConfig
import com.fredsystems.brilliantboard.data.repository.SyncGameLimits
import com.fredsystems.brilliantboard.ui.HomeViewModel
import com.fredsystems.brilliantboard.ui.SettingsViewModel
import com.fredsystems.brilliantboard.ui.UpdateViewModel
import com.fredsystems.brilliantboard.ui.board.PieceImage
import com.fredsystems.brilliantboard.ui.common.SectionCard
import com.fredsystems.brilliantboard.ui.theme.BoardTheme
import com.fredsystems.brilliantboard.ui.theme.BoardThemes
import com.fredsystems.brilliantboard.ui.theme.Danger
import com.fredsystems.brilliantboard.ui.theme.Good
import com.fredsystems.brilliantboard.ui.theme.PieceSets
import org.koin.androidx.compose.koinViewModel

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    updateViewModel: UpdateViewModel = koinViewModel(),
    homeViewModel: HomeViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsState()
    val updateState by updateViewModel.state.collectAsState()
    val homeState by homeViewModel.state.collectAsState()
    val settings = state.settings
    val context = LocalContext.current
    var syncAllLimit by remember { mutableStateOf(settings.syncAllLimit) }
    var syncAllLoaded by remember { mutableStateOf(false) }
    var diagnosticsEpoch by remember { mutableStateOf(0) }
    val crashHistory = remember(diagnosticsEpoch) {
        com.fredsystems.brilliantboard.util.CrashLogger.history(context)
    }
    LaunchedEffect(settings.syncAllLimit) {
        if (!syncAllLoaded) {
            syncAllLimit = settings.syncAllLimit
            syncAllLoaded = true
        }
    }

    LaunchedEffect(settings.autoCheckUpdates) {
        if (settings.autoCheckUpdates && updateState.info == null) updateViewModel.check(manual = false)
    }

    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item {
            SectionCard(title = "Board & Pieces") {
                var expanded by remember { mutableStateOf(false) }
                Text("Piece style", style = MaterialTheme.typography.bodySmall)
                Box {
                    OutlinedButton(onClick = { expanded = true }, Modifier.fillMaxWidth()) {
                        Text(PieceSets.byId(settings.pieceSet).label)
                    }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        PieceSets.all.forEach { set ->
                            DropdownMenuItem(
                                text = { Text(set.label) },
                                onClick = { viewModel.setPieceSet(set.id); expanded = false },
                            )
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    listOf('K', 'Q', 'R', 'B', 'N', 'P', 'k', 'q', 'r', 'b', 'n', 'p').forEach { piece ->
                        PieceImage(piece, settings.pieceSet, Modifier.size(26.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("Board theme: ${BoardThemes.byId(settings.boardTheme).label}", style = MaterialTheme.typography.bodySmall)
                BoardThemes.all.chunked(5).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { theme -> ThemeSwatch(theme, settings.boardTheme) { viewModel.setTheme(it.id) } }
                    }
                    Spacer(Modifier.height(6.dp))
                }
                Text("Board size: ${(settings.boardScale * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = settings.boardScale,
                    onValueChange = { viewModel.setBoardScale(it) },
                    valueRange = 0.5f..2f,
                )
            }
        }

        item {
            SectionCard(title = "Engine") {
                ToggleRow("Use Stockfish (on by default)", settings.engineEnabled) {
                    viewModel.setEngineEnabled(it)
                }
                Text(
                    if (viewModel.engineReady) "Stockfish binary: ready" else
                        "Stockfish binary: missing — reviews use PGN/material estimates",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (viewModel.engineReady) Good else Danger,
                )
                Text("Search depth: ${settings.analysisDepth} (12–22)", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(12, 16, 18, 20, 22).forEach { depth ->
                        FilterChip(
                            selected = settings.analysisDepth == depth,
                            onClick = { viewModel.setDepth(depth) },
                            label = { Text("$depth") },
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("Lines (MultiPV): ${settings.multiPv}", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1, 3, 5).forEach { count ->
                        FilterChip(
                            selected = settings.multiPv == count,
                            onClick = { viewModel.setMultiPv(count) },
                            label = { Text("$count") },
                        )
                    }
                }
            }
        }

        item {
            SectionCard(title = "Display density & size") {
                Text("App density: ${(settings.uiDensity * 100).toInt()}%",
                    style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = settings.uiDensity,
                    onValueChange = { viewModel.setUiDensity(it) },
                    valueRange = 0.5f..3f,
                )
                Text(
                    "Changes text, spacing and controls everywhere. Board size is a separate " +
                        "scale in Board & Pieces.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item {
            SectionCard(title = "Sync & background analysis") {
                Text(
                    "Games checked per account: ${SyncGameLimits.label(settings.syncGameLimit)}",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    SyncGameLimits.presets.forEach { limit ->
                        FilterChip(
                            selected = settings.syncGameLimit == limit,
                            onClick = { viewModel.setSyncGameLimit(limit) },
                            label = { Text(SyncGameLimits.label(limit)) },
                            modifier = Modifier.padding(end = 6.dp),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "More games take longer to sync, but syncing runs in the background. " +
                        "The 10 newest games of every account are re-analysed automatically and " +
                        "all reviews are stored on this device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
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
                Button(onClick = {
                    viewModel.setSyncAllLimit(syncAllLimit)
                    homeViewModel.syncAll(syncAllLimit)
                }, Modifier.fillMaxWidth()                ) {
                    Text("Sync all in background")
                }
                if (homeState.syncRunning) {
                    Spacer(Modifier.height(8.dp))
                    Text(homeState.syncStatus ?: "Syncing…", style = MaterialTheme.typography.bodySmall)
                    LinearProgressIndicator(
                        progress = { homeState.syncProgress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(
                        onClick = { homeViewModel.cancelSync() },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Cancel sync") }
                }
            }
        }

        item {
            SectionCard(title = "Accent colour") {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    com.fredsystems.brilliantboard.ui.theme.AccentThemes.all.forEach { accent ->
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                                .border(
                                    if (accent.id == settings.accentTheme) 2.dp else 0.dp,
                                    Color.White,
                                    androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
                                )
                                .background(accent.color)
                                .clickable { viewModel.setAccent(accent.id) },
                        )
                    }
                }
            }
        }

        item {
            SectionCard(title = "Display & sound") {
                ToggleRow("Move sounds", settings.soundEnabled) { viewModel.setSound(it) }
                ToggleRow("Dynamic colour", settings.dynamicColor) { viewModel.setDynamic(it) }
                ToggleRow("Check for updates on launch", settings.autoCheckUpdates) { viewModel.setAutoUpdates(it) }
                ToggleRow("Show legal move hints", settings.showLegalMoves) { viewModel.setShowLegalMoves(it) }
                ToggleRow("Show analysis arrows", settings.arrowsEnabled) { viewModel.setArrowsEnabled(it) }
            }
        }

        item {
            SectionCard(title = "Diagnostics") {
                val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                if (crashHistory.isEmpty()) {
                    Text("No unexpected errors recorded.", style = MaterialTheme.typography.bodySmall)
                } else {
                    Text("Recent errors (${crashHistory.size}):", style = MaterialTheme.typography.bodySmall)
                    crashHistory.forEachIndexed { index, entry ->
                        val date = java.text.SimpleDateFormat("MMM d, yyyy · HH:mm:ss", java.util.Locale.US)
                            .format(java.util.Date(entry.timestampMillis))
                        Spacer(Modifier.height(6.dp))
                        Text("#${index + 1} · $date", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary)
                        Text(entry.text, style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(onClick = {
                                clipboard.setText(androidx.compose.ui.text.AnnotatedString(entry.text))
                            }) { Text("Copy") }
                            OutlinedButton(onClick = {
                                com.fredsystems.brilliantboard.util.CrashLogger.clearEntry(context, entry.name)
                                diagnosticsEpoch++
                            }) { Text("Delete") }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        com.fredsystems.brilliantboard.util.CrashLogger.clearAll(context)
                        diagnosticsEpoch++
                    },
                    Modifier.fillMaxWidth(),
                ) { Text("Clear all diagnostics") }
            }
        }

        item {
            SectionCard(title = "Updates · current v${BuildConfig.VERSION_NAME}") {
                Button(onClick = { updateViewModel.check() }, Modifier.fillMaxWidth()) {
                    Text(if (updateState.checking) "Checking…" else "Check for updates")
                }
                OutlinedButton(onClick = {
                    context.startActivity(
                        android.content.Intent(
                            android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse("https://github.com/Fred-Systems/BrilliantBoard/releases"),
                        ),
                    )
                }, Modifier.fillMaxWidth()) { Text("Open releases page (manual install)") }
                updateState.info?.let { info ->
                    Spacer(Modifier.height(8.dp))
                    Text("Latest: ${info.name} (${info.version})", style = MaterialTheme.typography.titleSmall)
                    if (info.isNewer) {
                        Text("A new version is available.", color = MaterialTheme.colorScheme.primary)
                        Button(onClick = { updateViewModel.install(context) }, Modifier.fillMaxWidth()) {
                            Text("Update now")
                        }
                    }
                    OutlinedButton(onClick = { updateViewModel.saveToDevice(context) }, Modifier.fillMaxWidth()) {
                        Text("Save latest APK to device")
                    }
                    if (info.notes.isNotBlank()) {
                        Text(info.notes.take(600), style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (updateState.downloading) {
                    LinearProgressIndicator(
                        progress = { updateState.progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                updateState.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                updateState.status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

@Composable
private fun ThemeSwatch(theme: BoardTheme, selectedId: String, onClick: (BoardTheme) -> Unit) {
    val selected = theme.id == selectedId
    Column(
        Modifier
            .size(52.dp)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
            .border(if (selected) 2.dp else 0.dp, androidx.compose.ui.graphics.Color(0xFFB9A8FF),
                androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
            .clickable { onClick(theme) },
    ) {
        Box(Modifier.fillMaxWidth().weight(1f).background(theme.light))
        Box(Modifier.fillMaxWidth().weight(1f).background(theme.dark))
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

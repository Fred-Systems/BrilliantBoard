package com.fredsystems.brilliantboard.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.fredsystems.brilliantboard.data.repository.SyncGameLimits
import com.fredsystems.brilliantboard.domain.model.Platform
import com.fredsystems.brilliantboard.ui.ScoutViewModel
import com.fredsystems.brilliantboard.util.ReportPrinter
import com.fredsystems.brilliantboard.ui.common.EmptyState
import com.fredsystems.brilliantboard.ui.common.ProgressRow
import com.fredsystems.brilliantboard.ui.common.SafeContent
import com.fredsystems.brilliantboard.ui.common.SectionCard
import com.fredsystems.brilliantboard.ui.common.WdlBar
import com.fredsystems.brilliantboard.ui.common.StatTile
import com.fredsystems.brilliantboard.ui.theme.Accent
import com.fredsystems.brilliantboard.ui.theme.Danger
import com.fredsystems.brilliantboard.ui.theme.Warning
import org.koin.androidx.compose.koinViewModel

@Composable
fun ScoutScreen(
    viewModel: ScoutViewModel = koinViewModel(),
    searchViewModel: com.fredsystems.brilliantboard.ui.SearchViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    var customGames by androidx.compose.runtime.remember { mutableStateOf("") }
    val resolvedLimit = if (state.gameLimit == SyncGameLimits.CUSTOM) {
        SyncGameLimits.parse(customGames)
    } else state.gameLimit

    SafeContent {
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item {
            SectionCard(title = "Opponent prep") {
                com.fredsystems.brilliantboard.ui.common.UsernameSearchField(
                    value = state.query,
                    onValueChange = { viewModel.setQuery(it) },
                    label = "Username to scout (smart search)",
                    searchViewModel = searchViewModel,
                    onSelected = { suggestion -> viewModel.searchFromSuggestion(suggestion, resolvedLimit) },
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Platform.entries.forEach { platform ->
                        FilterChip(
                            selected = state.platform == platform,
                            onClick = { viewModel.setPlatform(platform) },
                            label = { Text(platform.label) },
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("Games to check: ${SyncGameLimits.label(state.gameLimit)}",
                    style = MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    (SyncGameLimits.presets + SyncGameLimits.CUSTOM).forEach { limit ->
                        FilterChip(
                            selected = state.gameLimit == limit,
                            onClick = { viewModel.setGameLimit(limit) },
                            label = {
                                Text(if (limit == SyncGameLimits.CUSTOM) "Custom" else SyncGameLimits.label(limit))
                            },
                            modifier = Modifier.padding(end = 6.dp),
                        )
                    }
                }
                if (state.gameLimit == SyncGameLimits.CUSTOM) {
                    OutlinedTextField(
                        value = customGames,
                        onValueChange = { value -> customGames = value },
                        label = { Text("Number of games (or 'all')") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Text(
                    "More games take longer to prepare, but the dossier is built in the background — " +
                        "you can leave the app. It stays saved here until it finishes or you cancel.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { resolvedLimit?.let { viewModel.search(it) } },
                    enabled = !state.busy && state.query.isNotBlank() && resolvedLimit != null,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (state.busy) "Building dossier…" else "Generate gameplan card") }
                if (state.busy) {
                    LinearProgressIndicator(
                        progress = { state.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(
                        onClick = { viewModel.cancel() },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Cancel dossier") }
                }
                state.message?.let { Text(it, color = Danger, style = MaterialTheme.typography.bodySmall) }
            }
        }

        item {
            SectionCard(title = "Saved dossiers") {
                if (state.savedDossiers.isEmpty()) {
                    Text("No saved dossiers yet. Generated reports stay on this device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    state.savedDossiers.forEach { card ->
                        Row(
                            Modifier.fillMaxWidth().clickable { viewModel.openSaved(card) }.padding(vertical = 6.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            Text("${card.opponentName} · ${card.platform.label}",
                                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            Text("${card.gamesAnalyzed} games", style = MaterialTheme.typography.bodySmall,
                                color = Accent)
                        }
                    }
                }
            }
        }

        val dossier = state.dossier
        if (dossier == null) {
            item { EmptyState("Search for any player to reveal their weaknesses and a tailored gameplan") }
        } else {
            item {
                SectionCard(title = "Gameplan vs ${dossier.opponentName}") {
                    state.profile?.let { profile ->
                        Row(
                            Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            com.fredsystems.brilliantboard.ui.common.PlayerAvatar(
                                profile.avatarUrl, profile.username,
                            )
                            Spacer(Modifier.size(10.dp))
                            Text(
                                "${profile.displayLabel} · ${profile.platform.label}" +
                                    (profile.ratings.values.maxOrNull()?.let { " · $it" } ?: ""),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            ReportPrinter.print(
                                context = context,
                                title = "Gameplan vs ${dossier.opponentName}",
                                html = ReportPrinter.cardHtml(dossier),
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Print / save dossier report") }
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile("Games", dossier.gamesAnalyzed.toString(), modifier = Modifier.weight(1f))
                        StatTile("H2H", dossier.headToHead.games.toString(), Accent, Modifier.weight(1f))
                        StatTile("Score", "${dossier.headToHead.wdl.scorePercent.toInt()}%", modifier = Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(8.dp))
                    WdlBar(dossier.headToHead.wdl)
                    Text(
                        "Head-to-head: ${dossier.headToHead.wdl.wins} wins · ${dossier.headToHead.wdl.draws} draws · " +
                            "${dossier.headToHead.wdl.losses} losses across ${dossier.headToHead.games} games",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            item {
                SectionCard(title = "Recommended gameplan") {
                    dossier.recommendations.forEach { recommendation ->
                        Text("• $recommendation", style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(4.dp))
                    }
                }
            }

            item {
                SectionCard(title = "Opening traps & lines") {
                    Text("Weakest as White", style = MaterialTheme.typography.titleSmall)
                    dossier.worstAsWhite.forEach {
                        Text("${it.openingName.ifBlank { it.eco }} — ${it.wdl.scorePercent.toInt()}% (${it.games})",
                            style = MaterialTheme.typography.bodySmall, color = Danger)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Weakest as Black", style = MaterialTheme.typography.titleSmall)
                    dossier.worstAsBlack.forEach {
                        Text("${it.openingName.ifBlank { it.eco }} — ${it.wdl.scorePercent.toInt()}% (${it.games})",
                            style = MaterialTheme.typography.bodySmall, color = Danger)
                    }
                }
            }

            item {
                SectionCard(title = "Repertoire breadth & predictability") {
                    dossier.topFirstMoves.forEach { move ->
                        ProgressRow(move.move, move.percentage, Accent)
                    }
                    Text("Most played: ${dossier.style.mostPlayedFirstMove ?: "—"}",
                        style = MaterialTheme.typography.bodySmall)
                }
            }

            item {
                SectionCard(title = "Style & psychology") {
                    ProgressRow("Aggression", dossier.style.aggressionScore, Danger)
                    ProgressRow("Trade happiness", dossier.style.tradeHappiness)
                    ProgressRow("Flagging vulnerability", dossier.style.flaggingVulnerability, Warning)
                    ProgressRow("Tilt susceptibility", dossier.style.tiltSusceptibility, Danger)
                    ProgressRow("Score after 2 losses", dossier.tilt.afterTwoLosses, Warning)
                    Text(
                        "Average game length: ${dossier.style.averageGameLength.toInt()} moves · " +
                            "Predictability: ${dossier.style.predictability.toInt()}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
}

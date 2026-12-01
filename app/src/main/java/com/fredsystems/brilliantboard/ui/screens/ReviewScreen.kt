package com.fredsystems.brilliantboard.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fredsystems.brilliantboard.domain.model.GameResult
import com.fredsystems.brilliantboard.domain.model.MoveBadge
import com.fredsystems.brilliantboard.domain.model.startPosition
import com.fredsystems.brilliantboard.ui.HomeViewModel
import com.fredsystems.brilliantboard.ui.ReviewViewModel
import com.fredsystems.brilliantboard.ui.SettingsViewModel
import com.fredsystems.brilliantboard.ui.board.BoardWithCoords
import com.fredsystems.brilliantboard.ui.board.EvaluationBar
import com.fredsystems.brilliantboard.ui.common.EmptyState
import com.fredsystems.brilliantboard.ui.common.SectionCard
import com.fredsystems.brilliantboard.ui.common.StatTile
import com.fredsystems.brilliantboard.ui.theme.Accent
import com.fredsystems.brilliantboard.ui.theme.BoardThemes
import com.fredsystems.brilliantboard.ui.theme.Danger
import com.fredsystems.brilliantboard.ui.theme.Good
import com.fredsystems.brilliantboard.ui.theme.Warning
import com.fredsystems.brilliantboard.util.ReportPrinter
import org.koin.androidx.compose.koinViewModel
import java.util.Locale

@Composable
fun ReviewScreen(
    homeViewModel: HomeViewModel = koinViewModel(),
    viewModel: ReviewViewModel = koinViewModel(),
    settingsViewModel: SettingsViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsState()
    val accounts by homeViewModel.state.collectAsState()
    val settings by settingsViewModel.state.collectAsState()
    var query by remember { mutableStateOf("") }
    var resultFilter by remember { mutableStateOf("ALL") }
    var favouritesOnly by remember { mutableStateOf(false) }
    var analysedOnly by remember { mutableStateOf(false) }
    var visibleCount by remember { mutableStateOf(50) }
    var selectedYear by remember { mutableStateOf(0) }
    var selectedMonth by remember { mutableStateOf(0) }
    val context = androidx.compose.ui.platform.LocalContext.current

    LaunchedEffect(accounts.accounts.map { it.username }) {
        accounts.accounts.firstOrNull()?.let { viewModel.load(it.username) }
    }

    val years = remember(state.games) {
        state.games.mapNotNull { game ->
            java.util.Calendar.getInstance().apply { timeInMillis = game.playedAt }
                .get(java.util.Calendar.YEAR)
        }.distinct().sortedDescending()
    }
    val analysedIds = state.savedAnalyses.map { it.report.gameId }.toSet()
    val filtered = state.games.filter { game ->
        val calendar = java.util.Calendar.getInstance().apply { timeInMillis = game.playedAt }
        val year = calendar.get(java.util.Calendar.YEAR)
        val month = calendar.get(java.util.Calendar.MONTH) + 1
        val matchesQuery = query.isBlank() || game.opponent.contains(query, true) ||
            game.white.contains(query, true) || game.black.contains(query, true) ||
            game.opening?.name?.contains(query, true) == true || game.opening?.eco?.contains(query, true) == true
        val matchesResult = resultFilter == "ALL" || game.result.name == resultFilter
        val matchesFavourite = !favouritesOnly || game.id in settings.favorites
        val matchesAnalysed = !analysedOnly || game.id in analysedIds
        val matchesDate = (selectedYear == 0 || selectedYear == year) &&
            (selectedMonth == 0 || selectedMonth == month)
        matchesQuery && matchesResult && matchesFavourite && matchesAnalysed && matchesDate
    }

    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item {
            SectionCard(title = "Select a game") {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    accounts.accounts.forEach { account ->
                        FilterChip(
                            selected = state.selectedAccount == account.username,
                            onClick = { viewModel.load(account.username) },
                            label = { Text(account.username) },
                            modifier = Modifier.padding(end = 6.dp),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Filter by opponent or opening") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("ALL", "WIN", "DRAW", "LOSS").forEach { filter ->
                        FilterChip(
                            selected = resultFilter == filter,
                            onClick = { resultFilter = filter },
                            label = { Text(filter) },
                        )
                    }
                    FilterChip(
                        selected = favouritesOnly,
                        onClick = { favouritesOnly = !favouritesOnly },
                        label = { Text("★ Saved") },
                    )
                    FilterChip(
                        selected = analysedOnly,
                        onClick = { analysedOnly = !analysedOnly },
                        label = { Text("✓ Analysed") },
                    )
                }
                Text("Year", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = selectedYear == 0,
                        onClick = { selectedYear = 0; selectedMonth = 0 },
                        label = { Text("All") },
                    )
                    years.take(8).forEach { year ->
                        FilterChip(
                            selected = selectedYear == year,
                            onClick = { selectedYear = year; selectedMonth = 0 },
                            label = { Text("$year") },
                        )
                    }
                }
                if (selectedYear != 0) {
                    Text("Month", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = selectedMonth == 0,
                            onClick = { selectedMonth = 0 },
                            label = { Text("All") },
                        )
                        (1..12).forEach { month ->
                            FilterChip(
                                selected = selectedMonth == month,
                                onClick = { selectedMonth = month },
                                label = { Text("$month") },
                            )
                        }
                    }
                }
                Text("${filtered.size} games available", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(
                    onClick = {
                        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(
                                android.content.Intent.EXTRA_TEXT,
                                ReportPrinter.multiGamePgn(filtered),
                            )
                        }
                        context.startActivity(
                            android.content.Intent.createChooser(intent, "Export filtered games as PGN"),
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = filtered.isNotEmpty(),
                ) { Text("Export ${filtered.size} filtered games as PGN") }
            }
        }

        if (state.games.isEmpty()) {
            item {
                SectionCard(title = "No games yet") {
                    EmptyState("Import an account from Home, then sync to load its games")
                }
            }
        } else {
            items(filtered.take(visibleCount)) { game ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.select(game) }
                        .padding(horizontal = 18.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${game.opening?.eco ?: "?"}  ${game.white} vs ${game.black}",
                        Modifier.weight(1f),
                        fontWeight = if (state.selected?.id == game.id) FontWeight.Bold else FontWeight.Normal,
                        color = if (state.selected?.id == game.id) Accent else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        if (game.id in analysedIds) "✓" else "",
                        modifier = Modifier.padding(end = 4.dp),
                        color = Good,
                    )
                    Text(
                        if (game.id in settings.favorites) "★" else "☆",
                        modifier = Modifier
                            .padding(horizontal = 6.dp)
                            .clickable { settingsViewModel.toggleFavorite(game.id) },
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        game.result.name,
                        color = when (game.result) {
                            GameResult.WIN -> Good
                            GameResult.LOSS -> Danger
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
            if (visibleCount < filtered.size) {
                item {
                    OutlinedButton(
                        onClick = { visibleCount += 50 },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    ) { Text("Load 50 more games (${filtered.size - visibleCount} remaining)") }
                }
            }
        }

        state.report?.let { report ->
            item {
                SectionCard(title = "Game report") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile("White", "${report.whiteAccuracy.toInt()}%", Good, Modifier.weight(1f))
                        StatTile("Black", "${report.blackAccuracy.toInt()}%", Accent, Modifier.weight(1f))
                        StatTile("Moves", report.totalMoves.toString(), modifier = Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile("Blunders", report.blunders.toString(), Danger, Modifier.weight(1f))
                        StatTile("Mistakes", report.mistakes.toString(), MaterialTheme.colorScheme.tertiary,
                            Modifier.weight(1f))
                        StatTile("Brilliant", report.brilliancies.toString(), Accent, Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (state.usedEngine) "Engine: Stockfish" else "Engine: PGN/material fallback",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.usedEngine) Good else Warning,
                    )
                }
            }
        }

        state.selected?.let { game ->
            item {
                SectionCard(title = "${game.white} vs ${game.black} · ${game.timeClass.label}") {
                    val evalPoint = state.report?.evalGraph?.firstOrNull { it.ply >= state.currentPly }
                    val pointPly = evalPoint?.ply ?: 0
                    val whiteToMoveAtPoint = if (pointPly == 0) {
                        game.startPosition().whiteToMove
                    } else {
                        game.moves.getOrNull(pointPly - 1)?.side ==
                            com.fredsystems.brilliantboard.domain.model.Side.BLACK
                    }
                    val boardSize = (340 * settings.settings.boardScale).dp
                    val whiteCp = evalPoint?.cp?.let { if (whiteToMoveAtPoint) it else -it }
                    val whiteMate = evalPoint?.mate?.let { if (whiteToMoveAtPoint) it else -it }
                    Box(Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth()) {
                            EvaluationBar(
                                scoreCp = whiteCp,
                                mate = whiteMate,
                                modifier = Modifier.height(boardSize - 8.dp).align(Alignment.CenterVertically),
                            )
                            BoardWithCoords(
                                position = state.position,
                                pieceSet = settings.settings.pieceSet,
                                theme = BoardThemes.byId(settings.settings.boardTheme),
                                flipped = state.flipped,
                                lastMove = state.lastMove,
                                arrows = if (settings.settings.arrowsEnabled) state.arrows else emptyList(),
                                showLegalMoves = (state.drill != null && state.drill?.solved != true) || settings.settings.showLegalMoves,
                                boardSize = boardSize,
                                onSquareClick = {},
                                onMove = { move ->
                                    if (state.drill != null) viewModel.attemptDrill(move)
                                },
                            )
                        }
                        state.problem?.let { problem ->
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                                Column(
                                    Modifier.padding(6.dp).background(Color(0xCC000000)),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        if (problem.badge in setOf(
                                                MoveBadge.BRILLIANT, MoveBadge.GREAT,
                                            )) "★" else "⚠",
                                        color = problem.badge?.let { badgeColor(it) } ?: Warning,
                                        style = MaterialTheme.typography.titleLarge,
                                    )
                                    Text(problem.title, color = Color.White,
                                        style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    state.problem?.let { problem ->
                        Text(problem.description, style = MaterialTheme.typography.bodySmall)
                        if (state.problemExpanded) {
                            Text(
                                "Win probability lost: ${problem.winLoss.toInt()}%",
                                color = Danger,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            OutlinedButton(onClick = { viewModel.showProblem(problem.ply) }) {
                                Text("Show problem")
                            }
                            OutlinedButton(onClick = { viewModel.startDrill(problem.ply) }) {
                                Text("Retry")
                            }
                            OutlinedButton(onClick = { viewModel.playLine(problem.ply) }) {
                                Text("Correct line")
                            }
                            OutlinedButton(onClick = { viewModel.dismissProblem() }) { Text("Dismiss") }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedButton(onClick = { viewModel.firstMove() }) { Text("|◀") }
                        OutlinedButton(onClick = { viewModel.step(-1) }) { Text("◀") }
                        OutlinedButton(onClick = { viewModel.step(1) }) { Text("▶") }
                        OutlinedButton(onClick = { viewModel.lastMove() }) { Text("▶|") }
                        OutlinedButton(onClick = { viewModel.toggleFlip() }) { Text("Flip") }
                        Button(onClick = { viewModel.togglePlaythrough() }) {
                            Text(if (state.playingThrough) "Stop playthrough" else "Play through")
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val criticalReview = state.report?.reviews
                            ?.firstOrNull { it.ply == state.currentPly && it.isCritical }
                            ?: state.report?.reviews?.firstOrNull { it.isCritical }
                        criticalReview?.let { review ->
                            OutlinedButton(onClick = { viewModel.showBestLine(review.ply) }) {
                                Text("Show best line")
                            }
                            Button(onClick = { viewModel.playLine(review.ply) }) {
                                Text(if (state.linePlaying) "Playing…" else "Play best line")
                            }
                            OutlinedButton(onClick = { viewModel.startDrill(review.ply) }) {
                                Text("Retry mistake")
                            }
                        }
                    }
                    state.drill?.let { drill ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            drill.feedback ?: "Find the best move",
                            color = if (drill.solved) Good else MaterialTheme.colorScheme.tertiary,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (drill.solved) {
                                Button(onClick = { viewModel.continueAfterDrill() }) { Text("Continue game") }
                            }
                            OutlinedButton(onClick = { viewModel.stopDrill() }) { Text("Exit drill") }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    com.fredsystems.brilliantboard.ui.common.MoveList(
                        moves = game.moves,
                        reviews = state.report?.reviews?.associateBy { it.ply }.orEmpty(),
                        currentPly = state.currentPly,
                        onSelect = { viewModel.jumpTo(it) },
                    )
                }
            }

            item {
                SectionCard(title = "Game details") {
                    Text("${game.white} vs ${game.black} · ${game.result.name}",
                        style = MaterialTheme.typography.titleSmall)
                    Text("Opening: ${game.opening?.name ?: "—"} (${game.opening?.eco ?: "—"})",
                        style = MaterialTheme.typography.bodySmall)
                    Text("Time control: ${game.timeControl ?: "—"} · ${game.timeClass.label} · Rated: ${game.rated}",
                        style = MaterialTheme.typography.bodySmall)
                    Text("Termination: ${game.termination.name.lowercase().replaceFirstChar { it.uppercase() }}",
                        style = MaterialTheme.typography.bodySmall)
                }
            }

            item {
                SectionCard(title = "Analysis tools") {
                    OutlinedButton(onClick = {
                        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(android.content.Intent.EXTRA_TEXT, game.pgn ?: game.white + " vs " + game.black)
                        }
                        context.startActivity(
                            android.content.Intent.createChooser(intent, "Share PGN"),
                        )
                    }, Modifier.fillMaxWidth()) { Text("Share PGN") }
                    Spacer(Modifier.height(6.dp))
                    state.report?.let { report ->
                        OutlinedButton(onClick = {
                            ReportPrinter.print(
                                context,
                                "${game.white} vs ${game.black} · game review",
                                ReportPrinter.reviewHtml("${game.white} vs ${game.black}", report),
                            )
                        }, Modifier.fillMaxWidth()) { Text("Print / save game report") }
                        Spacer(Modifier.height(6.dp))
                    }
                    Button(
                        onClick = {
                            viewModel.analyse(settings.settings.analysisDepth, settings.settings.multiPv)
                        },
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (state.busy) "Analysing ${(state.progress * 100).toInt()}%" else "Analyse full game")
                    }
                    if (state.busy) {
                        LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
                        OutlinedButton(
                            onClick = { viewModel.cancelAnalysis() },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Cancel analysis") }
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = { viewModel.analyseAll() },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Analyse all unanalysed games in background") }
                    state.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }

        item {
            SectionCard(title = "Saved analyses (on this device)") {
                if (state.savedAnalyses.isEmpty()) {
                    Text(
                        "No saved analyses yet. Your newest games are analysed in the background, " +
                            "or use Analyse full game above.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    state.savedAnalyses.take(40).forEach { saved ->
                        val label = state.games.firstOrNull { it.id == saved.report.gameId }?.let {
                            "${it.white} vs ${it.black}"
                        } ?: saved.report.gameId
                        val date = java.text.SimpleDateFormat("MMM d, yyyy · HH:mm", Locale.US)
                            .format(java.util.Date(saved.analyzedAt))
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.openSaved(saved.report.gameId) }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(label, style = MaterialTheme.typography.bodySmall,
                                    color = if (state.selected?.id == saved.report.gameId) Accent
                                    else MaterialTheme.colorScheme.onSurface)
                                Text(
                                    "$date · W ${saved.report.whiteAccuracy.toInt()}% · " +
                                        "B ${saved.report.blackAccuracy.toInt()}% · " +
                                        "${saved.report.totalMoves} moves",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text("${saved.report.blunders + saved.report.mistakes} errors",
                                style = MaterialTheme.typography.bodySmall, color = Danger)
                            Text(
                                "✕",
                                color = Danger,
                                modifier = Modifier.padding(start = 8.dp).clickable {
                                    viewModel.deleteSaved(saved.report.gameId)
                                },
                            )
                        }
                    }
                }
            }
        }

        state.report?.let { report ->
            item {
                SectionCard(title = "Move quality") {
                    val badges = listOf(
                        MoveBadge.BRILLIANT, MoveBadge.GREAT, MoveBadge.BEST, MoveBadge.EXCELLENT,
                        MoveBadge.GOOD, MoveBadge.BOOK, MoveBadge.FORCED, MoveBadge.INACCURACY,
                        MoveBadge.MISTAKE, MoveBadge.MISSED_MATE, MoveBadge.BLUNDER,
                    )
                    badges.forEach { badge ->
                        val count = report.reviews.count { it.badge == badge }
                        QualityRow(badge.description, count, report.totalMoves, badgeColor(badge))
                    }
                    Spacer(Modifier.height(8.dp))
                    report.phaseAccuracy.forEach { phase ->
                        ProgressBar(phase.label, "${phase.accuracy.toInt()}%", phase.accuracy / 100f, Accent)
                    }
                    Text(
                        "Average win% lost per move: ${String.format(Locale.US, "%.1f", report.averageMoveLoss)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                SectionCard(title = "Accuracy & performance") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile("White accuracy", "${report.whiteAccuracy.toInt()}%", Good, Modifier.weight(1f))
                        StatTile("Black accuracy", "${report.blackAccuracy.toInt()}%", Accent, Modifier.weight(1f))
                        StatTile("Blunders", report.blunders.toString(), Danger, Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile("White Elo", report.whitePerformanceElo.toString(), modifier = Modifier.weight(1f))
                        StatTile("Black Elo", report.blackPerformanceElo.toString(), modifier = Modifier.weight(1f))
                        StatTile("Brilliant", report.brilliancies.toString(), Accent, Modifier.weight(1f))
                    }
                }
            }
            item {
                SectionCard(title = "Evaluation graph · drag to explore") {
                    com.fredsystems.brilliantboard.ui.common.InteractiveEvalGraph(
                        points = report.evalGraph,
                        currentPly = state.currentPly,
                        onScrub = { viewModel.jumpTo(it) },
                        reviews = report.reviews,
                    )
                }
            }
            item {
                SectionCard(title = "Critical moves") {
                    val critical = report.reviews.filter { it.isCritical }
                    if (critical.isEmpty()) {
                        Text("No critical moves — a very clean game.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    critical.take(40).forEach { review ->
                        val positive = review.badge in setOf(MoveBadge.BRILLIANT, MoveBadge.GREAT)
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                            Text(
                                "${review.ply / 2 + 1}. ${review.san} ${review.badge.symbol}" +
                                    "  ${review.badge.description}",
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                (if (positive) "+" else "-") + "${review.winLoss.toInt()}%",
                                color = if (positive) Good else Danger,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun badgeColor(badge: MoveBadge): Color = Color(android.graphics.Color.parseColor(badge.colorHex))

@Composable
private fun QualityRow(label: String, count: Int, total: Int, color: Color) {
    ProgressBar(label, count.toString(), if (total == 0) 0f else count.toFloat() / total, color)
}

@Composable
private fun ProgressBar(label: String, value: String, fraction: Float, color: Color) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.fillMaxWidth(0.55f), style = MaterialTheme.typography.bodySmall)
        Box(
            Modifier.weight(1f).height(8.dp).background(Color(0xFF101820), RoundedCornerShape(4.dp)),
        ) {
            Box(
                Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(8.dp)
                    .background(color, RoundedCornerShape(4.dp)),
            )
        }
        Text(value, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodySmall, color = color)
    }
}

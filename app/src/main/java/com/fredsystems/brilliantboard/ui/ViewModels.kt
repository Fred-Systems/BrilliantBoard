package com.fredsystems.brilliantboard.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fredsystems.brilliantboard.data.remote.MoveFrequencyLocal
import com.fredsystems.brilliantboard.data.remote.MoveSuggestion
import com.fredsystems.brilliantboard.data.remote.ExplorerApi
import com.fredsystems.brilliantboard.data.repository.ChessRepository
import com.fredsystems.brilliantboard.data.repository.SettingsRepository
import com.fredsystems.brilliantboard.data.repository.SmartSearchRepository
import com.fredsystems.brilliantboard.data.repository.PlayerSuggestion
import com.fredsystems.brilliantboard.data.repository.SyncEngine
import com.fredsystems.brilliantboard.data.repository.SyncGameLimits
import com.fredsystems.brilliantboard.data.work.BackgroundScheduler
import com.fredsystems.brilliantboard.domain.chess.ChessMove
import com.fredsystems.brilliantboard.domain.chess.Position
import com.fredsystems.brilliantboard.domain.model.GameRecord
import com.fredsystems.brilliantboard.domain.model.GameReviewReport
import com.fredsystems.brilliantboard.domain.model.Platform
import com.fredsystems.brilliantboard.domain.model.PlayerProfile
import com.fredsystems.brilliantboard.domain.model.SavedAnalysis
import com.fredsystems.brilliantboard.domain.model.Side
import com.fredsystems.brilliantboard.domain.model.TimeClass
import com.fredsystems.brilliantboard.domain.review.GameReviewEngine
import com.fredsystems.brilliantboard.domain.review.WinProbability
import com.fredsystems.brilliantboard.domain.scouting.ClockStats
import com.fredsystems.brilliantboard.domain.scouting.EndgameStat
import com.fredsystems.brilliantboard.domain.scouting.GameFeatureExtractor
import com.fredsystems.brilliantboard.domain.scouting.GameplanCard
import com.fredsystems.brilliantboard.domain.scouting.OpeningStat
import com.fredsystems.brilliantboard.domain.scouting.OpponentGameplan
import com.fredsystems.brilliantboard.domain.scouting.PhaseStat
import com.fredsystems.brilliantboard.domain.scouting.StyleProfile
import com.fredsystems.brilliantboard.domain.scouting.TiltProfile
import com.fredsystems.brilliantboard.domain.scouting.Wdl
import com.fredsystems.brilliantboard.engine.HybridEvaluator
import com.fredsystems.brilliantboard.engine.MaterialEvaluator
import com.fredsystems.brilliantboard.engine.PgnEvaluator
import com.fredsystems.brilliantboard.engine.StockfishEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SearchState(
    val suggestions: List<PlayerSuggestion> = emptyList(),
    val searching: Boolean = false,
)

class SearchViewModel(
    private val repository: SmartSearchRepository,
    private val sync: SyncEngine,
) : ViewModel() {
    private val _state = MutableStateFlow(SearchState())
    val state: StateFlow<SearchState> = _state.asStateFlow()
    private var job: Job? = null

    fun search(query: String) {
        job?.cancel()
        if (query.trim().length < 2) {
            _state.update { it.copy(suggestions = emptyList(), searching = false) }
            return
        }
        _state.update { it.copy(searching = true) }
        job = viewModelScope.launch {
            delay(400)
            val owner = runCatching { sync.ownAccounts().firstOrNull()?.username }.getOrNull()
            val results = runCatching { repository.suggest(query, owner) }.getOrDefault(emptyList())
            _state.update { it.copy(suggestions = results, searching = false) }
        }
    }

    fun clear() {
        job?.cancel()
        _state.update { SearchState() }
    }
}

data class HomeState(
    val accounts: List<PlayerProfile> = emptyList(),
    val totalGames: Int = 0,
    val busy: Boolean = false,
    val message: String? = null,
)

class HomeViewModel(
    private val sync: SyncEngine,
    private val repo: ChessRepository,
    private val settings: SettingsRepository,
    private val context: Context,
) : ViewModel() {
    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state.asStateFlow()

    init {
        refresh()
        viewModelScope.launch {
            sync.observeOwnAccounts().collect { accounts ->
                val counts = accounts.map { account -> runCatching { repo.count(account.username) }.getOrDefault(0) }
                _state.update { it.copy(accounts = accounts, totalGames = counts.sum()) }
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            runCatching {
                val accounts = sync.ownAccounts()
                val count = accounts.sumOf { runCatching { repo.count(it.username) }.getOrDefault(0) }
                _state.update { it.copy(accounts = accounts, totalGames = count) }
            }.onFailure { _state.update { it.copy(message = it.message) } }
        }
    }

    fun link(username: String, platform: Platform, gameLimit: Int) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null) }
            val linked = runCatching { sync.linkOwnAccount(username, platform) }
            if (linked.isFailure) {
                _state.update {
                    it.copy(
                        busy = false,
                        message = "Could not find $username on ${platform.label}: ${linked.exceptionOrNull()?.message}",
                    )
                }
                return@launch
            }
            runCatching { settings.setSyncGameLimit(gameLimit) }
            BackgroundScheduler.enqueueNow(context)
            val label = SyncGameLimits.label(gameLimit)
            _state.update {
                it.copy(
                    busy = false,
                    message = "$username linked. Syncing $label games in the background — " +
                        "you can leave the app. Your 10 newest games are analysed automatically.",
                )
            }
        }
    }

    fun syncAll() {
        viewModelScope.launch {
            BackgroundScheduler.enqueueNow(context)
            _state.update {
                it.copy(
                    busy = false,
                    message = "Sync and analysis are running in the background. " +
                        "You can leave the app; saved reviews appear automatically.",
                )
            }
        }
    }
}

data class RatingCurve(val label: String, val points: List<Float>)

data class ProfileDashboard(
    val profile: PlayerProfile? = null,
    val games: List<GameRecord> = emptyList(),
    val wdl: Wdl = Wdl(),
    val openings: List<OpeningStat> = emptyList(),
    val clock: ClockStats = ClockStats(0f, 0f, 0f, 0f, 0),
    val phases: List<PhaseStat> = emptyList(),
    val endgames: List<EndgameStat> = emptyList(),
    val tilt: TiltProfile = TiltProfile(0f, 0f, 0f, 0f, 0f, 0f, emptyList(), emptyList()),
    val tactics: com.fredsystems.brilliantboard.domain.scouting.TacticalProfile = com.fredsystems.brilliantboard.domain.scouting.TacticalProfile(),
    val style: StyleProfile? = null,
    val ratingCurves: List<RatingCurve> = emptyList(),
    val timeTroubleGames: Int = 0,
) {
    val blunderRate: Float get() = clock.timeTroubleBlunderRate
}

data class ProfileState(
    val accounts: List<PlayerProfile> = emptyList(),
    val selected: PlayerProfile? = null,
    val dashboard: ProfileDashboard = ProfileDashboard(),
    val busy: Boolean = false,
    val message: String? = null,
)

class MyProfileViewModel(
    private val sync: SyncEngine,
    private val repo: ChessRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(ProfileState())
    val state: StateFlow<ProfileState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val accounts = sync.ownAccounts()
            _state.update {
                it.copy(accounts = accounts, selected = it.selected ?: accounts.firstOrNull())
            }
            _state.value.selected?.let { select(it) }
        }
    }

    fun select(profile: PlayerProfile) {
        viewModelScope.launch {
            _state.update { it.copy(selected = profile, busy = true, message = null) }
            runCatching {
                val allGames = repo.observeGames(profile.username).first()
                val games = allGames.take(ANALYSIS_GAME_LIMIT)
                val notice = if (allGames.size > games.size) {
                    "Analysing the $ANALYSIS_GAME_LIMIT most recent games of ${allGames.size}"
                } else null
                _state.update { it.copy(message = notice) }
                val dashboard = withContext(Dispatchers.Default) { buildDashboard(profile, games) }
                _state.update { it.copy(busy = false, dashboard = dashboard) }
            }.onFailure { error ->
                _state.update {
                    it.copy(busy = false, message = "Dashboard error: ${error.message ?: "unknown error"}")
                }
            }
        }
    }

    private fun buildDashboard(profile: PlayerProfile, games: List<GameRecord>): ProfileDashboard {
        val features = games.map { runCatching { GameFeatureExtractor.extract(it, it.userSide) }.getOrNull() }
            .filterNotNull()
        val openingStats = features
            .groupBy { it.eco ?: "?" }
            .mapNotNull { (eco, group) ->
                val wdl = group.fold(Wdl()) { acc, f -> acc + Wdl(
                    if (f.result == com.fredsystems.brilliantboard.domain.model.GameResult.WIN) 1 else 0,
                    if (f.result == com.fredsystems.brilliantboard.domain.model.GameResult.DRAW) 1 else 0,
                    if (f.result == com.fredsystems.brilliantboard.domain.model.GameResult.LOSS) 1 else 0,
                ) }
                OpeningStat(eco, group.firstNotNullOfOrNull { it.openingName }.orEmpty(),
                    group.first().side, wdl, group.size, null, null)
            }
            .sortedBy { it.wdl.scorePercent }

        val tilt = com.fredsystems.brilliantboard.domain.scouting.TiltAnalytics.analyze(features, Side.WHITE)
        val style = com.fredsystems.brilliantboard.domain.scouting.StyleProfiler.analyze(features, Side.WHITE, tilt)
        val clock = com.fredsystems.brilliantboard.domain.scouting.ClockIQ.analyze(features, Side.WHITE)
        val wdl = games.map { it.result }.fold(Wdl()) { acc, r -> acc + Wdl(
            if (r == com.fredsystems.brilliantboard.domain.model.GameResult.WIN) 1 else 0,
            if (r == com.fredsystems.brilliantboard.domain.model.GameResult.DRAW) 1 else 0,
            if (r == com.fredsystems.brilliantboard.domain.model.GameResult.LOSS) 1 else 0,
        ) }

        return ProfileDashboard(
            profile = profile,
            games = games,
            wdl = wdl,
            openings = openingStats,
            clock = clock,
            phases = com.fredsystems.brilliantboard.domain.scouting.PhaseMastery.analyze(games, Side.WHITE),
            endgames = com.fredsystems.brilliantboard.domain.scouting.EndgameConversionLab.analyze(features),
            tilt = tilt,
            tactics = com.fredsystems.brilliantboard.domain.scouting.TacticalMotifs.analyze(games, Side.WHITE),
            style = style,
            ratingCurves = buildRatingCurves(profile),
            timeTroubleGames = features.count { it.timeTroubleBlunders > 0 },
        )
    }

    companion object {
        private const val ANALYSIS_GAME_LIMIT = 30
    }

    private fun buildRatingCurves(profile: PlayerProfile): List<RatingCurve> {
        val fromHistory = profile.ratingHistory
            .groupBy { it.timeClass }
            .map { (timeClass, points) ->
                RatingCurve(
                    "${profile.platform.label} ${timeClass.label}",
                    points.sortedBy { it.date }.map { it.rating.toFloat() },
                )
            }
        val fromStats = profile.ratings.map { (timeClass, rating) ->
            RatingCurve("${timeClass.label} current", listOf(rating.toFloat(), rating.toFloat()))
        }
        return fromHistory + fromStats
    }
}

data class ScoutState(
    val query: String = "",
    val platform: Platform = Platform.CHESS_COM,
    val profile: PlayerProfile? = null,
    val dossier: GameplanCard? = null,
    val busy: Boolean = false,
    val message: String? = null,
)

class ScoutViewModel(
    private val sync: SyncEngine,
    private val repo: ChessRepository,
    private val explorer: ExplorerApi,
) : ViewModel() {
    private val _state = MutableStateFlow(ScoutState())
    val state: StateFlow<ScoutState> = _state.asStateFlow()

    fun setQuery(value: String) = _state.update { it.copy(query = value) }
    fun setPlatform(platform: Platform) = _state.update { it.copy(platform = platform) }

    fun search() {
        val current = _state.value
        startScout(current.query.trim(), current.platform)
    }

    /** Auto-scouts the exact user returned by smart search, avoiding a second fuzzy lookup. */
    fun searchFromSuggestion(suggestion: PlayerSuggestion) {
        _state.update { it.copy(query = suggestion.username, platform = suggestion.platform) }
        startScout(suggestion.username, suggestion.platform)
    }

    private fun startScout(query: String, platform: Platform) {
        if (query.isBlank()) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null, profile = null, dossier = null) }
            runCatching {
                val profile = sync.fetchProfile(query, platform)
                    ?: error("Player not found on ${platform.label}. Try the other platform or check the spelling.")
                val allGames = sync.scoutGames(query, platform)
                val games = allGames.take(250)
                val own = sync.ownAccounts().map { it.username.lowercase() }.toSet()
                val dossier = withContext(Dispatchers.Default) {
                    OpponentGameplan.build(profile.username, platform, games, own)
                }
                _state.update {
                    it.copy(
                        busy = false,
                        profile = profile,
                        dossier = dossier,
                        message = if (allGames.size > games.size) {
                            "Dossier based on the 250 most recent games"
                        } else null,
                    )
                }
            }.onFailure { error ->
                _state.update {
                    it.copy(busy = false, message = "Scout error: ${error.message ?: "unknown error"}")
                }
            }
        }
    }

    suspend fun explorerSuggestions(fen: String): List<MoveSuggestion> = explorer.suggestions(fen)

    fun blendRepertoire(
        suggestions: List<MoveSuggestion>,
        ownGames: List<GameRecord>,
        side: Side,
    ): List<MoveSuggestion> {
        val frequencies = ownGames.mapNotNull { game ->
            val move = game.moves.firstOrNull { it.side == side }
            move?.uci?.let { uci ->
                val wdl = when (game.result) {
                    com.fredsystems.brilliantboard.domain.model.GameResult.WIN -> 100f
                    com.fredsystems.brilliantboard.domain.model.GameResult.DRAW -> 50f
                    else -> 0f
                }
                uci to MoveFrequencyLocal(1, wdl)
            }
        }.groupBy({ it.first }, { it.second }).mapValues { (_, values) ->
            MoveFrequencyLocal(values.size, values.sumOf { it.winPercent.toDouble() }.toFloat() / values.size)
        }
        return explorer.mergeWithRepertoire(suggestions, frequencies)
    }
}

data class ReviewState(
    val selectedAccount: String? = null,
    val games: List<GameRecord> = emptyList(),
    val selected: GameRecord? = null,
    val analysedGameId: String? = null,
    val report: GameReviewReport? = null,
    val savedAnalyses: List<SavedAnalysis> = emptyList(),
    val busy: Boolean = false,
    val progress: Float = 0f,
    val message: String? = null,
    val currentPly: Int = 0,
    val position: Position = Position.START,
    val lastMove: Pair<Int, Int>? = null,
    val arrows: List<com.fredsystems.brilliantboard.ui.board.BoardArrow> = emptyList(),
    val flipped: Boolean = false,
    val drill: DrillState? = null,
    val linePlaying: Boolean = false,
    val playingThrough: Boolean = false,
)

data class DrillState(
    val ply: Int,
    val expectedUci: String,
    val attempts: Int = 0,
    val feedback: String? = null,
    val solved: Boolean = false,
)

class ReviewViewModel(
    private val repo: ChessRepository,
    private val engine: StockfishEngine,
) : ViewModel() {
    private val _state = MutableStateFlow(ReviewState())
    val state: StateFlow<ReviewState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            repo.observeAnalyses().collect { analyses ->
                _state.update { it.copy(savedAnalyses = analyses) }
            }
        }
    }

    fun openSaved(gameId: String) = viewModelScope.launch {
        val game = runCatching { repo.findGame(gameId) }.getOrNull() ?: return@launch
        select(game)
    }

    fun load(username: String) {
        viewModelScope.launch {
            val games = repo.observeGames(username).first()
            val previous = _state.value
            val nextGame = if (previous.selectedAccount == username) previous.selected else games.firstOrNull()
            _state.update {
                it.copy(
                    selectedAccount = username,
                    games = games,
                    selected = nextGame,
                )
            }
            nextGame?.let { select(it) }
        }
    }

    fun select(game: GameRecord) {
        _state.update {
            it.copy(
                selected = game,
                report = null,
                currentPly = 0,
                position = Position.START,
                lastMove = null,
                arrows = emptyList(),
            )
        }
        viewModelScope.launch {
            val saved = runCatching { repo.analysisFor(game.id) }.getOrNull()
            if (saved != null && _state.value.selected?.id == game.id) {
                _state.update {
                    it.copy(
                        report = saved.report,
                        analysedGameId = game.id,
                        message = "Loaded a saved local analysis",
                    )
                }
            } else if (_state.value.analysedGameId != game.id) {
                analyse(12, 3)
            }
        }
    }

    fun toggleFlip() = _state.update { it.copy(flipped = !it.flipped) }

    fun step(delta: Int) {
        val game = _state.value.selected ?: return
        jumpTo((_state.value.currentPly + delta).coerceIn(0, game.moves.size))
    }

    fun firstMove() = jumpTo(0)

    fun lastMove() {
        _state.value.selected?.let { jumpTo(it.moves.size) }
    }

    fun analyse(depth: Int = 16, multiPv: Int = 3) {
        val game = _state.value.selected ?: return
        viewModelScope.launch(Dispatchers.Default) {
            _state.update { it.copy(busy = true, progress = 0.01f, message = null, report = null) }
            runCatching {
                val fallback = PgnEvaluator(game)
                val evaluator = if (engine.isAvailable) {
                    HybridEvaluator(engine, fallback)
                } else {
                    fallback
                }
                if (!engine.isAvailable) {
                    _state.update { it.copy(message = "Using PGN/material estimates (Stockfish unavailable)") }
                }
                val report = GameReviewEngine.analyse(
                    game = game,
                    evaluator = evaluator,
                    depth = depth.coerceIn(12, 22),
                    multiPv = multiPv.coerceIn(1, 5),
                    maxPlies = Int.MAX_VALUE,
                    onProgress = { progress -> _state.update { it.copy(progress = progress) } },
                )
                val analysedDepth = depth.coerceIn(12, 22)
                val analysedMultiPv = multiPv.coerceIn(1, 5)
                runCatching {
                    repo.saveAnalysis(
                        gameId = game.id,
                        ownerUsername = _state.value.selectedAccount.orEmpty(),
                        report = report,
                        pgnHash = game.pgn.hashCode(),
                        depth = analysedDepth,
                        multiPv = analysedMultiPv,
                    )
                }
                _state.update {
                    it.copy(
                        busy = false,
                        progress = 1f,
                        report = report,
                        analysedGameId = game.id,
                        message = "Analysis saved locally — available any time",
                    )
                }
            }.onFailure { error ->
                _state.update {
                    it.copy(
                        busy = false,
                        analysedGameId = game.id,
                        message = "Analysis failed: ${error.message ?: "unknown error"}",
                    )
                }
            }
        }
    }

    fun jumpTo(ply: Int) {
        val game = _state.value.selected ?: return
        val (position, lastMove) = positionAt(game, ply)
        _state.update { it.copy(currentPly = ply, position = position, lastMove = lastMove, arrows = emptyList()) }
    }

    fun showBestLine(ply: Int) {
        val game = _state.value.selected ?: return
        val review = _state.value.report?.reviews?.firstOrNull { it.ply == ply } ?: return
        var position = positionAt(game, ply).first
        val arrows = mutableListOf<com.fredsystems.brilliantboard.ui.board.BoardArrow>()
        var lastMove: Pair<Int, Int>? = null
        review.bestLine.take(6).forEach { uci ->
            val move = position.parseUci(uci) ?: return@forEach
            if (!position.isLegal(move)) return@forEach
            arrows += com.fredsystems.brilliantboard.ui.board.BoardArrow(move.from, move.to, com.fredsystems.brilliantboard.ui.theme.Accent)
            lastMove = move.from to move.to
            position = position.apply(move)
        }
        _state.update { it.copy(position = position, lastMove = lastMove, arrows = arrows) }
    }

    /** Plays Stockfish's top line one move every 500 ms with a growing arrow trail. */
    fun playLine(ply: Int) {
        val game = _state.value.selected ?: return
        val review = _state.value.report?.reviews?.firstOrNull { it.ply == ply } ?: return
        if (_state.value.linePlaying) return
        viewModelScope.launch(Dispatchers.Default) {
            _state.update { it.copy(linePlaying = true, drill = null) }
            var position = positionAt(game, ply).first
            var lastMove: Pair<Int, Int>? = null
            val arrows = mutableListOf<com.fredsystems.brilliantboard.ui.board.BoardArrow>()
            _state.update { it.copy(position = position, lastMove = null, arrows = emptyList()) }
            review.bestLine.take(8).forEach { uci ->
                val move = position.parseUci(uci) ?: return@forEach
                if (!position.isLegal(move)) return@forEach
                kotlinx.coroutines.delay(500)
                lastMove = move.from to move.to
                arrows += com.fredsystems.brilliantboard.ui.board.BoardArrow(
                    move.from, move.to, com.fredsystems.brilliantboard.ui.theme.Accent,
                )
                position = position.apply(move)
                _state.update {
                    it.copy(position = position, lastMove = lastMove, arrows = arrows.toList())
                }
            }
            _state.update { it.copy(linePlaying = false) }
        }
    }

    fun startDrill(ply: Int) {
        val review = _state.value.report?.reviews?.firstOrNull { it.ply == ply } ?: return
        val expected = review.bestMoveUci ?: return
        jumpTo(ply)
        _state.update {
            it.copy(
                drill = DrillState(ply = ply, expectedUci = expected, feedback = "Find the best move"),
                arrows = emptyList(),
            )
        }
    }

    fun attemptDrill(move: ChessMove) {
        val drill = _state.value.drill ?: return
        if (drill.solved) return
        val correct = move.uci.equals(drill.expectedUci, true)
        _state.update {
            it.copy(
                drill = drill.copy(
                    attempts = drill.attempts + 1,
                    solved = correct,
                    feedback = if (correct) "Correct — that's the engine's best move!" else
                        "Not the best move. Try another one.",
                ),
            )
        }
    }

    fun stopDrill() = _state.update { it.copy(drill = null) }

    /** Auto-plays the remaining game, pausing longer on mistakes and key moments. */
    fun togglePlaythrough() {
        if (_state.value.playingThrough) {
            _state.update { it.copy(playingThrough = false) }
            return
        }
        val game = _state.value.selected ?: return
        val report = _state.value.report
        viewModelScope.launch(Dispatchers.Default) {
            _state.update { it.copy(playingThrough = true, drill = null) }
            for (ply in (_state.value.currentPly + 1)..game.moves.size) {
                if (!_state.value.playingThrough) break
                val critical = report?.reviews?.firstOrNull { it.ply == ply }?.isCritical == true
                kotlinx.coroutines.delay(if (critical) 1200L else 450L)
                jumpTo(ply)
            }
            _state.update { it.copy(playingThrough = false) }
        }
    }

    private fun positionAt(game: GameRecord, ply: Int): Pair<Position, Pair<Int, Int>?> {
        var position = Position.START
        var last: Pair<Int, Int>? = null
        game.moves.take(ply).forEach { move ->
            val parsed = move.uci?.let { position.parseUci(it) } ?: position.parseSan(move.san)
            if (parsed != null && position.isLegal(parsed)) {
                last = parsed.from to parsed.to
                position = position.apply(parsed)
            }
        }
        return position to last
    }
}

data class SandboxState(
    val position: Position = Position.START,
    val flipped: Boolean = false,
    val lastMove: Pair<Int, Int>? = null,
    val fenInput: String = "",
    val pgnInput: String = "",
    val winPercent: Float? = null,
    val evalLabel: String = "0.00",
    val evalCp: Int? = null,
    val evalMate: Int? = null,
    val engineAvailable: Boolean = false,
    val message: String? = null,
    val explorerInfo: String = "",
    val suggestions: List<MoveSuggestion> = emptyList(),
    val explorerSource: String = "masters",
    val explorerLoading: Boolean = false,
    val history: List<Position> = emptyList(),
)

class SandboxViewModel(
    private val engine: StockfishEngine,
    private val parser: com.fredsystems.brilliantboard.data.scraper.PgnParser,
    private val explorer: ExplorerApi,
    private val sounds: com.fredsystems.brilliantboard.util.MoveSounds,
) : ViewModel() {
    private val _state = MutableStateFlow(SandboxState(engineAvailable = engine.isAvailable))
    val state: StateFlow<SandboxState> = _state.asStateFlow()

    fun onMove(move: ChessMove) {
        val current = _state.value
        val nextCheck = runCatching { current.position.apply(move).isCheck() }.getOrDefault(false)
        sounds.play(current.position.pieceAt(move.to) != '.', nextCheck)
        val next = current.position.apply(move)
        _state.update {
            it.copy(
                position = next,
                history = it.history + it.position,
                lastMove = move.from to move.to,
                winPercent = null,
                suggestions = emptyList(),
            )
        }
    }

    fun playUci(uci: String) {
        val move = _state.value.position.parseUci(uci) ?: return
        if (_state.value.position.isLegal(move)) onMove(move)
    }

    fun undo() = _state.update { state ->
        val previous = state.history.lastOrNull()
        if (previous == null) {
            state.copy(message = "Nothing to undo")
        } else {
            state.copy(
                position = previous,
                history = state.history.dropLast(1),
                lastMove = null,
                winPercent = null,
                suggestions = emptyList(),
            )
        }
    }

    fun setExplorerSource(source: String) {
        _state.update { it.copy(explorerSource = source, suggestions = emptyList()) }
    }

    fun loadExplorer() = viewModelScope.launch {
        _state.update { it.copy(explorerLoading = true, message = null) }
        runCatching { explorer.suggestions(_state.value.position.fen(), _state.value.explorerSource) }
            .onSuccess { moves ->
                _state.update {
                    it.copy(
                        explorerLoading = false,
                        suggestions = moves,
                        explorerInfo = if (moves.isEmpty()) {
                            "No explorer data for this position"
                        } else moves.firstOrNull()?.openingName.orEmpty(),
                    )
                }
            }
            .onFailure { error ->
                _state.update {
                    it.copy(explorerLoading = false, message = "Explorer unavailable: ${error.message}")
                }
            }
    }

    fun setFen(value: String) = _state.update { it.copy(fenInput = value) }
    fun setPgn(value: String) = _state.update { it.copy(pgnInput = value) }
    fun setExplorerInfo(value: String) = _state.update { it.copy(explorerInfo = value) }

    suspend fun explorerSuggestions(fen: String) = explorer.suggestions(fen)
    fun toggleFlip() = _state.update { it.copy(flipped = !it.flipped) }
    fun reset() = _state.update {
        it.copy(
            position = Position.START,
            lastMove = null,
            winPercent = null,
            message = null,
            suggestions = emptyList(),
            history = emptyList(),
        )
    }

    fun loadFen() = viewModelScope.launch {
        runCatching {
            val position = Position.fromFen(_state.value.fenInput.trim())
            _state.update { it.copy(position = position, lastMove = null, message = "Position loaded") }
        }.onFailure { _state.update { it.copy(message = "Invalid FEN") } }
    }

    fun loadPgn() = viewModelScope.launch {
        val game = parser.parse(_state.value.pgnInput, Platform.LICHESS) ?: run {
            _state.update { it.copy(message = "Could not parse that PGN") }
            return@launch
        }
        var position = Position.START
        var last: Pair<Int, Int>? = null
        game.moves.forEach { move ->
            val parsed = move.uci?.let { position.parseUci(it) } ?: position.parseSan(move.san)
            if (parsed != null && position.isLegal(parsed)) {
                last = parsed.from to parsed.to
                position = position.apply(parsed)
            }
        }
        _state.update { it.copy(position = position, lastMove = last, message = "Loaded ${game.moves.size} moves") }
    }

    fun evaluate() = viewModelScope.launch {
        runCatching {
            val position = _state.value.position
            val evaluator = HybridEvaluator(engine, MaterialEvaluator)
            val lines = evaluator.evaluate(position.fen(), emptyList(), 16, 3)
            val best = lines.firstOrNull()
            val win = WinProbability.from(best?.cp, best?.mate)?.let {
                if (position.whiteToMove) it else 100f - it
            }
            val label = when {
                best?.mate != null -> "M${kotlin.math.abs(best.mate!!)}"
                best?.cp != null -> "${best.cp!! / 100f}"
                else -> "0.00"
            }
            _state.update {
                it.copy(
                    winPercent = win ?: 50f,
                    evalLabel = label,
                    evalCp = best?.cp,
                    evalMate = best?.mate,
                    message = if (!engine.isAvailable) "Using material evaluation (Stockfish unavailable)" else it.message,
                )
            }
        }.onFailure { error ->
            _state.update { it.copy(message = "Evaluation failed: ${error.message}", winPercent = 50f) }
        }
    }
}

data class SettingsState(
    val settings: com.fredsystems.brilliantboard.data.repository.AppSettings = com.fredsystems.brilliantboard.data.repository.AppSettings(),
    val favorites: Set<String> = emptySet(),
)

class SettingsViewModel(private val repository: SettingsRepository) : ViewModel() {
    private val _state = MutableStateFlow(SettingsState())
    val state: StateFlow<SettingsState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            repository.settings.collect { _state.update { s -> s.copy(settings = it) } }
        }
        viewModelScope.launch {
            repository.favorites.collect { _state.update { s -> s.copy(favorites = it) } }
        }
    }

    fun setTheme(theme: String) = viewModelScope.launch { repository.setBoardTheme(theme) }
    fun setPieceSet(set: String) = viewModelScope.launch { repository.setPieceSet(set) }
    fun setBoardScale(scale: Float) = viewModelScope.launch { repository.setBoardScale(scale) }
    fun setSound(enabled: Boolean) = viewModelScope.launch { repository.setSound(enabled) }
    fun setDepth(depth: Int) = viewModelScope.launch { repository.setDepth(depth) }
    fun setSyncGameLimit(limit: Int) = viewModelScope.launch { repository.setSyncGameLimit(limit) }
    fun setDynamic(enabled: Boolean) = viewModelScope.launch { repository.setDynamicColor(enabled) }
    fun setAutoUpdates(enabled: Boolean) = viewModelScope.launch { repository.setAutoUpdates(enabled) }
    fun setAccent(theme: String) = viewModelScope.launch { repository.setAccent(theme) }
    fun toggleFavorite(gameId: String) = viewModelScope.launch { repository.toggleFavorite(gameId) }
}

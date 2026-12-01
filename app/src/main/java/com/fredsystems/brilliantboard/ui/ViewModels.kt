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
import com.fredsystems.brilliantboard.domain.model.startPosition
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
    val syncRunning: Boolean = false,
    val syncProgress: Float = 0f,
    val syncStatus: String? = null,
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
        viewModelScope.launch {
            BackgroundScheduler.observeSync(context).collect { infos ->
                val info = infos.firstOrNull()
                when (info?.state) {
                    androidx.work.WorkInfo.State.RUNNING, androidx.work.WorkInfo.State.ENQUEUED,
                    androidx.work.WorkInfo.State.BLOCKED -> _state.update {
                        it.copy(
                            syncRunning = true,
                            syncProgress = info.progress.getFloat(BackgroundScheduler.KEY_PROGRESS, 0f),
                            syncStatus = info.progress.getString(BackgroundScheduler.KEY_STATUS),
                        )
                    }
                    androidx.work.WorkInfo.State.SUCCEEDED -> _state.update {
                        it.copy(syncRunning = false, syncProgress = 1f, syncStatus = "Sync complete")
                    }
                    androidx.work.WorkInfo.State.FAILED -> _state.update {
                        it.copy(
                            syncRunning = false,
                            syncProgress = 0f,
                            syncStatus = info.outputData.getString(BackgroundScheduler.KEY_ERROR) ?: "Sync failed",
                        )
                    }
                    androidx.work.WorkInfo.State.CANCELLED -> _state.update {
                        it.copy(syncRunning = false, syncProgress = 0f, syncStatus = "Sync cancelled")
                    }
                    else -> _state.update { it.copy(syncRunning = false, syncProgress = 0f) }
                }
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
            BackgroundScheduler.enqueueNow(context, gameLimit)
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

    fun syncAll(limit: Int = SyncGameLimits.SYNC_ALL_DEFAULT) {
        viewModelScope.launch {
            runCatching { settings.setSyncAllLimit(limit) }
            BackgroundScheduler.enqueueNow(context, limit)
            _state.update {
                it.copy(
                    busy = false,
                    message = "Syncing the latest ${SyncGameLimits.label(limit)} games in the background. " +
                        "You can leave the app; saved reviews appear automatically.",
                )
            }
        }
    }

    fun cancelSync() {
        BackgroundScheduler.cancelSync(context)
        _state.update { it.copy(syncRunning = false, syncProgress = 0f, syncStatus = "Sync cancelled") }
    }

    fun unlink(account: PlayerProfile) {
        viewModelScope.launch {
            runCatching { sync.unlinkAccount(account.username, account.platform) }
            _state.update { it.copy(message = "${account.displayLabel} removed from this device") }
            refresh()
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

    private var gamesJob: Job? = null

    init {
        viewModelScope.launch {
            sync.observeOwnAccounts().collect { accounts ->
                _state.update {
                    it.copy(accounts = accounts, selected = it.selected ?: accounts.firstOrNull())
                }
                _state.value.selected?.let { select(it) }
            }
        }
    }

    fun select(profile: PlayerProfile) {
        gamesJob?.cancel()
        gamesJob = viewModelScope.launch {
            _state.update { it.copy(selected = profile, busy = true, message = null) }
            repo.observeGames(profile.username).collect { games ->
                val dashboard = withContext(Dispatchers.Default) { buildDashboard(profile, games) }
                _state.update {
                    it.copy(
                        busy = false,
                        dashboard = dashboard,
                        message = if (games.isEmpty()) "No games yet — sync this account to build your profile" else null,
                    )
                }
            }
        }
    }

    private fun buildDashboard(profile: PlayerProfile, games: List<GameRecord>): ProfileDashboard {
        val features = games.map { runCatching { GameFeatureExtractor.extract(it, it.userSide) }.getOrNull() }
            .filterNotNull()
        val normalized = features.map { it.copy(side = Side.WHITE) }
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

        val tilt = com.fredsystems.brilliantboard.domain.scouting.TiltAnalytics.analyze(normalized, Side.WHITE)
        val style = com.fredsystems.brilliantboard.domain.scouting.StyleProfiler.analyze(normalized, Side.WHITE, tilt)
        val clock = com.fredsystems.brilliantboard.domain.scouting.ClockIQ.analyze(
            normalized, Side.WHITE, respectUserSide = true,
        )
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
            phases = com.fredsystems.brilliantboard.domain.scouting.PhaseMastery.analyze(games, Side.WHITE, respectUserSide = true),
            endgames = com.fredsystems.brilliantboard.domain.scouting.EndgameConversionLab.analyze(features),
            tilt = tilt,
            tactics = com.fredsystems.brilliantboard.domain.scouting.TacticalMotifs.analyze(games, Side.WHITE, respectUserSide = true),
            style = style,
            ratingCurves = buildRatingCurves(profile),
            timeTroubleGames = features.count { it.timeTroubleBlunders > 0 },
        )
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
    val savedDossiers: List<GameplanCard> = emptyList(),
    val gameLimit: Int = 500,
    val busy: Boolean = false,
    val progress: Float = 0f,
    val message: String? = null,
)

class ScoutViewModel(
    private val sync: SyncEngine,
    private val repo: ChessRepository,
    private val explorer: ExplorerApi,
    private val context: Context,
) : ViewModel() {
    private val _state = MutableStateFlow(ScoutState())
    val state: StateFlow<ScoutState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            repo.observeDossiers().collect { cards ->
                _state.update { state ->
                    val newest = cards.firstOrNull()
                    val query = state.query.trim().ifBlank { newest?.opponentName.orEmpty() }
                    val platform = if (state.query.isBlank()) newest?.platform ?: state.platform else state.platform
                    val dossier = cards.firstOrNull {
                        it.opponentName.equals(query, true) && it.platform == platform
                    }
                    state.copy(
                        query = query,
                        platform = platform,
                        savedDossiers = cards,
                        dossier = dossier ?: state.dossier,
                    )
                }
            }
        }
        viewModelScope.launch {
            BackgroundScheduler.observeScout(context).collect { infos ->
                val info = infos.firstOrNull()
                when (info?.state) {
                    androidx.work.WorkInfo.State.RUNNING, androidx.work.WorkInfo.State.ENQUEUED,
                    androidx.work.WorkInfo.State.BLOCKED -> _state.update {
                        it.copy(
                            busy = true,
                            progress = info.progress.getFloat(BackgroundScheduler.KEY_PROGRESS, 0f),
                            message = null,
                        )
                    }
                    androidx.work.WorkInfo.State.SUCCEEDED -> {
                        val name = info.outputData.getString(BackgroundScheduler.KEY_SCOUT_NAME)
                        val platformName = info.outputData.getString(BackgroundScheduler.KEY_SCOUT_PLATFORM)
                        val platform = platformName?.let { runCatching { Platform.valueOf(it) }.getOrNull() }
                        _state.update {
                            it.copy(
                                busy = false,
                                progress = 1f,
                                message = "Dossier saved on this device",
                                profile = if (name != null && platform != null) {
                                    PlayerProfile(
                                        id = "${platform.name}:${name.lowercase()}",
                                        username = name,
                                        platform = platform,
                                    )
                                } else it.profile,
                            )
                        }
                    }
                    androidx.work.WorkInfo.State.FAILED -> _state.update {
                        it.copy(
                            busy = false,
                            progress = 0f,
                            message = info.outputData.getString(BackgroundScheduler.KEY_ERROR)
                                ?: "Scout failed — check your connection and try again",
                        )
                    }
                    androidx.work.WorkInfo.State.CANCELLED -> _state.update {
                        it.copy(busy = false, progress = 0f, message = "Scout cancelled")
                    }
                    else -> _state.update { it.copy(busy = false, progress = 0f) }
                }
            }
        }
    }

    fun setQuery(value: String) = _state.update { state ->
        state.copy(
            query = value,
            dossier = state.savedDossiers.firstOrNull {
                it.opponentName.equals(value.trim(), true) && it.platform == state.platform
            },
        )
    }

    fun setPlatform(platform: Platform) = _state.update { state ->
        state.copy(
            platform = platform,
            dossier = state.savedDossiers.firstOrNull {
                it.opponentName.equals(state.query.trim(), true) && it.platform == platform
            },
        )
    }

    fun setGameLimit(limit: Int) = _state.update { it.copy(gameLimit = limit) }

    fun search(limitOverride: Int? = null) {
        val current = _state.value
        enqueue(current.query.trim(), current.platform, limitOverride ?: current.gameLimit)
    }

    /** Auto-scouts the exact user returned by smart search, avoiding a second fuzzy lookup. */
    fun searchFromSuggestion(suggestion: PlayerSuggestion, limitOverride: Int? = null) {
        _state.update { it.copy(query = suggestion.username, platform = suggestion.platform) }
        enqueue(suggestion.username, suggestion.platform, limitOverride ?: _state.value.gameLimit)
    }

    fun openSaved(card: GameplanCard) {
        _state.update {
            it.copy(
                query = card.opponentName,
                platform = card.platform,
                dossier = card,
                message = "Opened a saved dossier",
            )
        }
    }

    private fun enqueue(username: String, platform: Platform, limit: Int) {
        if (username.isBlank()) return
        _state.update { it.copy(busy = true, progress = 0f, message = null, dossier = null) }
        BackgroundScheduler.enqueueScout(context, username, platform, SyncGameLimits.effective(limit))
    }

    fun cancel() {
        BackgroundScheduler.cancelScout(context)
        _state.update { it.copy(busy = false, progress = 0f, message = "Scout cancelled") }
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
    val problem: ProblemState? = null,
    val problemExpanded: Boolean = false,
    val linePlaying: Boolean = false,
    val playingThrough: Boolean = false,
    val usedEngine: Boolean = true,
)

data class ProblemState(
    val ply: Int,
    val badge: com.fredsystems.brilliantboard.domain.model.MoveBadge?,
    val title: String,
    val description: String,
    val winLoss: Float,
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
    private val settings: SettingsRepository,
    private val context: Context,
) : ViewModel() {
    private val _state = MutableStateFlow(ReviewState())
    val state: StateFlow<ReviewState> = _state.asStateFlow()
    private var gamesJob: Job? = null
    private var analysisJob: Job? = null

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
        gamesJob?.cancel()
        gamesJob = viewModelScope.launch {
            repo.observeGames(username).collect { games ->
                val previous = _state.value
                val nextGame = if (previous.selectedAccount == username) {
                    previous.selected?.let { selected -> games.firstOrNull { it.id == selected.id } }
                        ?: games.firstOrNull()
                } else games.firstOrNull()
                _state.update {
                    it.copy(selectedAccount = username, games = games, selected = nextGame)
                }
                if (nextGame != null && previous.selected?.id != nextGame.id) select(nextGame)
            }
        }
    }

    fun select(game: GameRecord) {
        analysisJob?.cancel()
        _state.update {
            it.copy(
                selected = game,
                report = null,
                analysedGameId = null,
                currentPly = 0,
                position = game.startPosition(),
                lastMove = null,
                arrows = emptyList(),
                problem = null,
                drill = null,
            )
        }
        viewModelScope.launch {
            val saved = runCatching { repo.analysisFor(game.id) }.getOrNull()
            if (saved != null && saved.pgnHash == game.pgn.hashCode() &&
                _state.value.selected?.id == game.id
            ) {
                _state.update {
                    it.copy(
                        report = saved.report,
                        analysedGameId = game.id,
                        usedEngine = saved.depth >= 12,
                        message = "Loaded a saved local analysis",
                    )
                }
            } else {
                val prefs = runCatching { settings.settings.first() }.getOrNull()
                analyse(prefs?.analysisDepth ?: 16, prefs?.multiPv ?: 3)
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
        analysisJob?.cancel()
        analysisJob = viewModelScope.launch(Dispatchers.Default) {
            _state.update { it.copy(busy = true, progress = 0.01f, message = null, report = null) }
            try {
                val fallback = PgnEvaluator(game)
                val useEngine = settings.settings.first().engineEnabled && engine.isAvailable
                val evaluator = if (useEngine) HybridEvaluator(engine, fallback) else fallback
                if (!useEngine) {
                    _state.update { it.copy(message = "Using PGN/material estimates (Stockfish unavailable or disabled)") }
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
                        message = if (useEngine) "Analysis saved locally — available any time"
                        else "Saved locally using PGN/material estimates (Stockfish unavailable)",
                        usedEngine = useEngine,
                    )
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                if (_state.value.selected?.id == game.id) {
                    _state.update {
                        it.copy(busy = false, message = "Analysis failed: ${error.message ?: "unknown error"}")
                    }
                }
            }
        }
    }

    fun deleteSaved(gameId: String) = viewModelScope.launch {
        runCatching { repo.deleteAnalysis(gameId) }
        if (_state.value.analysedGameId == gameId) {
            _state.update { it.copy(analysedGameId = null, report = null) }
        }
    }

    fun analyseAll() {
        BackgroundScheduler.enqueueAnalysis(context, analyseAll = true)
        _state.update {
            it.copy(message = "Analysing all games without a saved review in the background")
        }
    }

    fun cancelAnalysis() {
        analysisJob?.cancel()
        analysisJob = null
        _state.update { it.copy(busy = false, progress = 0f, message = "Analysis cancelled") }
    }

    fun jumpTo(ply: Int, keepProblem: Boolean = false) {
        val game = _state.value.selected ?: return
        val (position, lastMove) = positionAt(game, ply)
        _state.update {
            it.copy(
                currentPly = ply,
                position = position,
                lastMove = lastMove,
                arrows = emptyList(),
                problem = if (keepProblem) it.problem else null,
                problemExpanded = if (keepProblem) it.problemExpanded else false,
            )
        }
    }

    private fun problemFor(ply: Int): ProblemState? {
        val review = _state.value.report?.reviews?.firstOrNull { it.ply == ply } ?: return null
        return ProblemState(
            ply = ply,
            badge = review.badge,
            title = when {
                review.badge == com.fredsystems.brilliantboard.domain.model.MoveBadge.BRILLIANT -> "Brilliant move!"
                review.badge == com.fredsystems.brilliantboard.domain.model.MoveBadge.GREAT -> "Great move!"
                review.badge == com.fredsystems.brilliantboard.domain.model.MoveBadge.MISSED_MATE -> "Missed mate"
                else -> "Critical moment"
            },
            description = review.comment.orEmpty(),
            winLoss = review.winLoss,
        )
    }

    fun showProblem(ply: Int) {
        _state.update { it.copy(problem = problemFor(ply), problemExpanded = true) }
    }

    fun dismissProblem() = _state.update {
        it.copy(problem = null, problemExpanded = false, drill = null)
    }

    /** The engine PV is calculated before the move, so start from the pre-move position. */
    private fun positionBeforePly(ply: Int): Pair<Int, Position> {
        val game = _state.value.selected ?: return 0 to Position.START
        val beforePly = (ply - 1).coerceAtLeast(0)
        val (position, lastMove) = positionAt(game, beforePly)
        _state.update {
            it.copy(currentPly = beforePly, position = position, lastMove = lastMove, arrows = emptyList())
        }
        return beforePly to position
    }

    fun showBestLine(ply: Int) {
        val review = _state.value.report?.reviews?.firstOrNull { it.ply == ply } ?: return
        var position = positionBeforePly(ply).second
        val arrows = mutableListOf<com.fredsystems.brilliantboard.ui.board.BoardArrow>()
        var lastMove: Pair<Int, Int>? = null
        review.bestLine.take(6).forEach { uci ->
            val move = position.parseUci(uci)?.takeIf { position.isLegal(it) } ?: return@forEach
            arrows += com.fredsystems.brilliantboard.ui.board.BoardArrow(
                move.from, move.to, com.fredsystems.brilliantboard.ui.theme.Accent,
            )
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
            var position = positionBeforePly(ply).second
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
        positionBeforePly(ply)
        _state.update {
            it.copy(
                drill = DrillState(ply = ply, expectedUci = expected, feedback = "Find the best move"),
                problem = problemFor(ply),
                arrows = emptyList(),
            )
        }
    }

    fun attemptDrill(move: ChessMove) {
        val drill = _state.value.drill ?: return
        if (drill.solved) return
        val correct = move.uci.equals(drill.expectedUci, true)
        val applied = if (correct) _state.value.position.apply(move) else _state.value.position
        _state.update {
            it.copy(
                position = applied,
                lastMove = if (correct) move.from to move.to else it.lastMove,
                arrows = emptyList(),
                drill = drill.copy(
                    attempts = drill.attempts + 1,
                    solved = correct,
                    feedback = if (correct) "Correct — that's the engine's best move! Tap Continue game." else
                        "Not the best move — the board stayed put. Try another one.",
                ),
            )
        }
    }

    fun continueAfterDrill() {
        val ply = _state.value.drill?.ply ?: return
        jumpTo(ply)
        _state.update { it.copy(drill = null, problem = null, problemExpanded = false) }
    }

    fun stopDrill() = _state.update { it.copy(drill = null) }

    /** Auto-plays the game and stops at the first critical move so the user can train it. */
    fun togglePlaythrough() {
        if (_state.value.playingThrough) {
            _state.update { it.copy(playingThrough = false) }
            return
        }
        val game = _state.value.selected ?: return
        val report = _state.value.report
        viewModelScope.launch(Dispatchers.Default) {
            _state.update { it.copy(playingThrough = true, drill = null, problem = null, problemExpanded = false) }
            for (ply in (_state.value.currentPly + 1)..game.moves.size) {
                if (!_state.value.playingThrough) break
                kotlinx.coroutines.delay(450L)
                jumpTo(ply, keepProblem = true)
                val review = report?.reviews?.firstOrNull { it.ply == ply }
                if (review?.isCritical == true && review.bestMoveUci != null) {
                    _state.update { it.copy(playingThrough = false, problemExpanded = true) }
                    startDrill(ply)
                    break
                }
            }
            _state.update { it.copy(playingThrough = false) }
        }
    }

    private fun positionAt(game: GameRecord, ply: Int): Pair<Position, Pair<Int, Int>?> {
        var position = game.startPosition()
        var last: Pair<Int, Int>? = null
        game.moves.take(ply).forEach { move ->
            val parsed = move.uci?.let { position.parseUci(it) }?.takeIf { position.isLegal(it) }
                ?: position.parseSan(move.san)?.takeIf { position.isLegal(it) }
            if (parsed != null) {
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
    val explorerLoading: Boolean = false,
    val history: List<Position> = emptyList(),
)

class SandboxViewModel(
    private val engine: StockfishEngine,
    private val parser: com.fredsystems.brilliantboard.data.scraper.PgnParser,
    private val explorer: ExplorerApi,
    private val sounds: com.fredsystems.brilliantboard.util.MoveSounds,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(SandboxState(engineAvailable = engine.isAvailable))
    val state: StateFlow<SandboxState> = _state.asStateFlow()
    private var evalJob: Job? = null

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

    fun loadExplorer() = viewModelScope.launch {
        _state.update { it.copy(explorerLoading = true, message = null) }
        runCatching { explorer.suggestions(_state.value.position.fen()) }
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
        var position = game.startPosition()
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

    fun evaluate() {
        evalJob?.cancel()
        evalJob = viewModelScope.launch {
        runCatching {
            val position = _state.value.position
            val useEngine = settings.settings.first().engineEnabled && engine.isAvailable
            val evaluator = if (useEngine) HybridEvaluator(engine, MaterialEvaluator) else MaterialEvaluator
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
                    message = if (!useEngine) "Using material evaluation (Stockfish unavailable or disabled)" else it.message,
                )
            }
        }.onFailure { error ->
            if (error !is kotlinx.coroutines.CancellationException) {
                _state.update { it.copy(message = "Evaluation failed: ${error.message}", winPercent = 50f) }
            }
        }
        }
    }
}

data class SettingsState(
    val settings: com.fredsystems.brilliantboard.data.repository.AppSettings = com.fredsystems.brilliantboard.data.repository.AppSettings(),
    val favorites: Set<String> = emptySet(),
)

class SettingsViewModel(
    private val repository: SettingsRepository,
    engine: StockfishEngine,
) : ViewModel() {
    val engineReady: Boolean = engine.isAvailable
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
    fun setUiDensity(density: Float) = viewModelScope.launch { repository.setUiDensity(density) }
    fun setEngineEnabled(enabled: Boolean) = viewModelScope.launch { repository.setEngineEnabled(enabled) }
    fun setSound(enabled: Boolean) = viewModelScope.launch { repository.setSound(enabled) }
    fun setDepth(depth: Int) = viewModelScope.launch { repository.setDepth(depth) }
    fun setMultiPv(count: Int) = viewModelScope.launch { repository.setMultiPv(count) }
    fun setSyncGameLimit(limit: Int) = viewModelScope.launch { repository.setSyncGameLimit(limit) }
    fun setSyncAllLimit(limit: Int) = viewModelScope.launch { repository.setSyncAllLimit(limit) }
    fun setDynamic(enabled: Boolean) = viewModelScope.launch { repository.setDynamicColor(enabled) }
    fun setShowLegalMoves(enabled: Boolean) = viewModelScope.launch { repository.setShowLegalMoves(enabled) }
    fun setArrowsEnabled(enabled: Boolean) = viewModelScope.launch { repository.setArrowsEnabled(enabled) }
    fun setAutoUpdates(enabled: Boolean) = viewModelScope.launch { repository.setAutoUpdates(enabled) }
    fun setAccent(theme: String) = viewModelScope.launch { repository.setAccent(theme) }
    fun toggleFavorite(gameId: String) = viewModelScope.launch { repository.toggleFavorite(gameId) }
}

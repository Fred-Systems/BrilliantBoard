package com.fredsystems.brilliantboard.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.fredsystems.brilliantboard.data.local.AnalysisDao
import com.fredsystems.brilliantboard.data.local.AnalysisEntity
import com.fredsystems.brilliantboard.data.local.GameDao
import com.fredsystems.brilliantboard.data.local.ScoutDossierDao
import com.fredsystems.brilliantboard.data.local.ScoutDossierEntity
import com.fredsystems.brilliantboard.data.scraper.PgnParser
import com.fredsystems.brilliantboard.domain.scouting.GameplanCard
import com.fredsystems.brilliantboard.domain.model.EvalPoint
import com.fredsystems.brilliantboard.domain.model.GameRecord
import com.fredsystems.brilliantboard.domain.model.GameReviewReport
import com.fredsystems.brilliantboard.domain.model.MoveReview
import com.fredsystems.brilliantboard.domain.model.PhaseAccuracy
import com.fredsystems.brilliantboard.domain.model.Platform
import com.fredsystems.brilliantboard.domain.model.SavedAnalysis
import com.fredsystems.brilliantboard.domain.model.Side
import com.fredsystems.brilliantboard.domain.model.TimeClass
import com.fredsystems.brilliantboard.domain.review.AccuracyCalculator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object SyncGameLimits {
    const val ALL = -1
    const val CUSTOM = -2
    const val SYNC_ALL_DEFAULT = 50
    val presets = listOf(50, 100, 200, 300, 400, 500, 1000, ALL)
    fun label(limit: Int): String = if (limit == ALL) "All" else limit.toString()
    fun parse(value: String): Int? =
        if (value.trim().equals("all", true)) ALL else value.trim().toIntOrNull()?.coerceIn(10, 10_000)
    fun effective(limit: Int): Int = if (limit == ALL) Int.MAX_VALUE else limit.coerceIn(10, 10_000)
}

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore("brilliantboard_settings")

class ChessRepository(
    private val gameDao: GameDao,
    private val analysisDao: AnalysisDao,
    private val dossierDao: ScoutDossierDao,
    private val parser: PgnParser,
    private val json: Json,
) {
    fun observeGames(username: String): Flow<List<GameRecord>> = gameDao
        .observeGames(username.lowercase(), 50_000)
        .map { entities ->
            entities.mapNotNull { entity ->
                runCatching { entity.toRecord(parser) }.getOrNull()
            }.distinctBy { it.id }
        }
        .flowOn(Dispatchers.Default)

    suspend fun findGame(id: String): GameRecord? = gameDao.find(id)?.toRecord(parser)

    suspend fun filter(
        username: String,
        eco: String? = null,
        side: Side? = null,
        timeClass: TimeClass? = null,
        from: Long = 0L,
        to: Long = Long.MAX_VALUE,
    ): List<GameRecord> = gameDao.filter(
        username.lowercase(),
        eco,
        side?.name,
        timeClass?.takeIf { it != TimeClass.UNKNOWN }?.name,
        from,
        to,
    ).mapNotNull { it.toRecord(parser) }

    suspend fun count(username: String): Int = gameDao.count(username.lowercase())

    fun observeAnalyses(): Flow<List<SavedAnalysis>> = analysisDao.observeAll()
        .map { entities -> entities.mapNotNull { it.toSaved(json) } }
        .flowOn(Dispatchers.Default)

    suspend fun analysisFor(gameId: String): SavedAnalysis? = analysisDao.find(gameId)?.toSaved(json)

    suspend fun analysisCount(): Int = analysisDao.count()

    suspend fun deleteAnalysis(gameId: String) = analysisDao.delete(gameId)

    suspend fun saveAnalysis(
        gameId: String,
        ownerUsername: String,
        report: GameReviewReport,
        pgnHash: Int,
        depth: Int,
        multiPv: Int,
    ) {
        analysisDao.upsert(
            AnalysisEntity(
                gameId = gameId,
                ownerUsername = ownerUsername.lowercase(),
                whiteAccuracy = report.whiteAccuracy,
                blackAccuracy = report.blackAccuracy,
                whitePerformanceElo = report.whitePerformanceElo,
                blackPerformanceElo = report.blackPerformanceElo,
                reviewsJson = json.encodeToString(report.reviews),
                evalGraphJson = json.encodeToString(report.evalGraph),
                analyzedAt = System.currentTimeMillis(),
                pgnHash = pgnHash,
                depth = depth,
                multiPv = multiPv,
            )
        )
    }

    fun observeDossiers(): Flow<List<GameplanCard>> = dossierDao.observeAll()
        .map { rows -> rows.mapNotNull { row -> runCatching { json.decodeFromString<GameplanCard>(row.cardJson) }.getOrNull() } }
        .flowOn(Dispatchers.Default)

    suspend fun saveDossier(key: String, card: GameplanCard) {
        val sanitized = card.copy(
            tilt = card.tilt.copy(
                hourlyHeatmap = card.tilt.hourlyHeatmap.map { if (it.isNaN()) 0f else it },
                weekdayHeatmap = card.tilt.weekdayHeatmap.map { if (it.isNaN()) 0f else it },
            ),
        )
        val now = System.currentTimeMillis()
        val previous = dossierDao.find(key)
        dossierDao.upsert(
            ScoutDossierEntity(
                key = key,
                opponentName = sanitized.opponentName,
                platform = sanitized.platform.name,
                cardJson = json.encodeToString(sanitized),
                gamesAnalyzed = sanitized.gamesAnalyzed,
                createdAt = previous?.createdAt ?: now,
                updatedAt = now,
            )
        )
    }
}

private fun AnalysisEntity.toSaved(json: Json): SavedAnalysis? = runCatching {
    val reviews = json.decodeFromString<List<MoveReview>>(reviewsJson)
    val phases = listOf("Opening", "Middlegame", "Endgame").mapNotNull { label ->
        val losses = reviews.filter { review ->
            val phase = when {
                review.ply <= 20 -> "Opening"
                review.ply <= 60 -> "Middlegame"
                else -> "Endgame"
            }
            phase == label
        }.map { it.winLoss }
        if (losses.isEmpty()) null else PhaseAccuracy(label, AccuracyCalculator.gameAccuracy(losses))
    }
    SavedAnalysis(
        report = GameReviewReport(
            gameId = gameId,
            whiteAccuracy = whiteAccuracy,
            blackAccuracy = blackAccuracy,
            whitePerformanceElo = whitePerformanceElo,
            blackPerformanceElo = blackPerformanceElo,
            reviews = reviews,
            evalGraph = json.decodeFromString<List<EvalPoint>>(evalGraphJson),
            phaseAccuracy = phases,
        ),
        analyzedAt = analyzedAt,
        depth = depth,
        multiPv = multiPv,
        pgnHash = pgnHash,
    )
}.getOrNull()

data class AppSettings(
    val boardTheme: String = "brown",
    val pieceSet: String = "cburnett",
    val soundEnabled: Boolean = true,
    val analysisDepth: Int = 18,
    val multiPv: Int = 3,
    val dynamicColor: Boolean = false,
    val showLegalMoves: Boolean = true,
    val arrowsEnabled: Boolean = true,
    val boardScale: Float = 1f,
    val autoCheckUpdates: Boolean = true,
    val accentTheme: String = "teal",
    val syncGameLimit: Int = 500,
    val syncAllLimit: Int = SyncGameLimits.SYNC_ALL_DEFAULT,
    val uiDensity: Float = 1f,
    val engineEnabled: Boolean = true,
)

class SettingsRepository(private val context: Context) {
    private object Keys {
        val BOARD_THEME = stringPreferencesKey("board_theme")
        val PIECE_SET = stringPreferencesKey("piece_set")
        val SOUND = booleanPreferencesKey("sound")
        val DEPTH = intPreferencesKey("depth")
        val MULTI_PV = intPreferencesKey("multipv")
        val DYNAMIC = booleanPreferencesKey("dynamic_color")
        val LEGAL = booleanPreferencesKey("show_legal")
        val ARROWS = booleanPreferencesKey("arrows")
        val BOARD_SCALE = androidx.datastore.preferences.core.floatPreferencesKey("board_scale")
        val AUTO_UPDATES = booleanPreferencesKey("auto_updates")
        val ACCENT = stringPreferencesKey("accent_theme")
        val SYNC_LIMIT = intPreferencesKey("sync_game_limit")
        val SYNC_ALL_LIMIT = intPreferencesKey("sync_all_limit")
        val UI_DENSITY = androidx.datastore.preferences.core.floatPreferencesKey("ui_density")
        val ENGINE_ENABLED = booleanPreferencesKey("engine_enabled")
        val FAVORITES = androidx.datastore.preferences.core.stringSetPreferencesKey("favorite_games")
    }

    val settings: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        AppSettings(
            boardTheme = prefs[Keys.BOARD_THEME] ?: "brown",
            pieceSet = prefs[Keys.PIECE_SET] ?: "cburnett",
            soundEnabled = prefs[Keys.SOUND] != false,
            analysisDepth = prefs[Keys.DEPTH] ?: 18,
            multiPv = prefs[Keys.MULTI_PV] ?: 3,
            dynamicColor = prefs[Keys.DYNAMIC] == true,
            showLegalMoves = prefs[Keys.LEGAL] != false,
            arrowsEnabled = prefs[Keys.ARROWS] != false,
            boardScale = prefs[Keys.BOARD_SCALE] ?: 1f,
            autoCheckUpdates = prefs[Keys.AUTO_UPDATES] != false,
            accentTheme = prefs[Keys.ACCENT] ?: "teal",
            syncGameLimit = prefs[Keys.SYNC_LIMIT] ?: 500,
            syncAllLimit = prefs[Keys.SYNC_ALL_LIMIT] ?: SyncGameLimits.SYNC_ALL_DEFAULT,
            uiDensity = (prefs[Keys.UI_DENSITY] ?: 1f).coerceIn(0.5f, 3f),
            engineEnabled = prefs[Keys.ENGINE_ENABLED] != false,
        )
    }

    suspend fun setBoardTheme(theme: String) = context.settingsDataStore.edit { it[Keys.BOARD_THEME] = theme }
    suspend fun setPieceSet(set: String) = context.settingsDataStore.edit { it[Keys.PIECE_SET] = set }
    suspend fun setBoardScale(scale: Float) = context.settingsDataStore.edit {
        it[Keys.BOARD_SCALE] = scale.coerceIn(0.5f, 2f)
    }
    suspend fun setUiDensity(density: Float) = context.settingsDataStore.edit {
        it[Keys.UI_DENSITY] = density.coerceIn(0.5f, 3f)
    }
    suspend fun setEngineEnabled(enabled: Boolean) = context.settingsDataStore.edit {
        it[Keys.ENGINE_ENABLED] = enabled
    }
    suspend fun setAutoUpdates(enabled: Boolean) = context.settingsDataStore.edit { it[Keys.AUTO_UPDATES] = enabled }
    suspend fun setAccent(theme: String) = context.settingsDataStore.edit { it[Keys.ACCENT] = theme }

    suspend fun setSyncGameLimit(limit: Int) = context.settingsDataStore.edit { prefs ->
        prefs[Keys.SYNC_LIMIT] = if (limit == SyncGameLimits.ALL) SyncGameLimits.ALL else limit.coerceIn(10, 10_000)
    }

    suspend fun setSyncAllLimit(limit: Int) = context.settingsDataStore.edit { prefs ->
        prefs[Keys.SYNC_ALL_LIMIT] = if (limit == SyncGameLimits.ALL) SyncGameLimits.ALL else limit.coerceIn(10, 10_000)
    }

    val favorites: Flow<Set<String>> = context.settingsDataStore.data.map { prefs ->
        prefs[Keys.FAVORITES].orEmpty()
    }

    suspend fun toggleFavorite(gameId: String) = context.settingsDataStore.edit { prefs ->
        val current = prefs[Keys.FAVORITES].orEmpty().toMutableSet()
        if (!current.add(gameId)) current.remove(gameId)
        prefs[Keys.FAVORITES] = current
    }
    suspend fun setSound(enabled: Boolean) = context.settingsDataStore.edit { it[Keys.SOUND] = enabled }
    suspend fun setDepth(depth: Int) = context.settingsDataStore.edit { it[Keys.DEPTH] = depth.coerceIn(12, 22) }
    suspend fun setMultiPv(count: Int) = context.settingsDataStore.edit { it[Keys.MULTI_PV] = count.coerceIn(1, 5) }
    suspend fun setDynamicColor(enabled: Boolean) = context.settingsDataStore.edit { it[Keys.DYNAMIC] = enabled }
    suspend fun setShowLegalMoves(enabled: Boolean) = context.settingsDataStore.edit { it[Keys.LEGAL] = enabled }
    suspend fun setArrowsEnabled(enabled: Boolean) = context.settingsDataStore.edit { it[Keys.ARROWS] = enabled }
}

@Suppress("unused")
private val platformNames = listOf(Platform.CHESS_COM.name, Platform.LICHESS.name)

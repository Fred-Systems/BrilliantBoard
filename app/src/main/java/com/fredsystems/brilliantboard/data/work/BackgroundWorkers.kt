package com.fredsystems.brilliantboard.data.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.fredsystems.brilliantboard.data.repository.ChessRepository
import com.fredsystems.brilliantboard.data.repository.SettingsRepository
import com.fredsystems.brilliantboard.data.repository.SyncEngine
import com.fredsystems.brilliantboard.domain.model.Platform
import com.fredsystems.brilliantboard.domain.review.GameReviewEngine
import com.fredsystems.brilliantboard.domain.scouting.OpponentGameplan
import com.fredsystems.brilliantboard.engine.HybridEvaluator
import com.fredsystems.brilliantboard.engine.PgnEvaluator
import com.fredsystems.brilliantboard.engine.StockfishEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.concurrent.TimeUnit

/** Syncs every linked account in the background, then schedules fresh analysis. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params), KoinComponent {
    private val sync: SyncEngine by inject()
    private val settings: SettingsRepository by inject()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        runCatching {
            if (isStopped) return@withContext Result.failure()
            setProgress(workDataOf(BackgroundScheduler.KEY_PROGRESS to 0.05f, BackgroundScheduler.KEY_STATUS to "Preparing…"))
            sync.cleanupNonOwnData()
            val accounts = sync.ownAccounts()
            if (accounts.isNotEmpty()) {
                val requested = inputData.getInt(BackgroundScheduler.KEY_GAME_LIMIT, -999)
                val limit = if (requested == -999) {
                    com.fredsystems.brilliantboard.data.repository.SyncGameLimits.effective(
                        settings.settings.first().syncGameLimit,
                    )
                } else {
                    com.fredsystems.brilliantboard.data.repository.SyncGameLimits.effective(requested)
                }
                val failures = mutableListOf<String>()
                accounts.forEachIndexed { index, account ->
                    if (isStopped) return@withContext Result.failure()
                    setProgress(
                        workDataOf(
                            BackgroundScheduler.KEY_PROGRESS to (0.1f + 0.8f * index / accounts.size),
                            BackgroundScheduler.KEY_STATUS to "Syncing ${account.username}…",
                        )
                    )
                    val result = runCatching { sync.sync(account.username, account.platform, limit) }
                    if (result.isFailure) {
                        failures += "${account.username}: ${result.exceptionOrNull()?.message ?: "network error"}"
                    }
                    setProgress(
                        workDataOf(
                            BackgroundScheduler.KEY_PROGRESS to (0.1f + 0.8f * (index + 1) / accounts.size),
                            BackgroundScheduler.KEY_STATUS to if (result.isSuccess) {
                                "Synced ${account.username}"
                            } else "Failed ${account.username}",
                        )
                    )
                }
                if (failures.isNotEmpty()) {
                    return@withContext Result.failure(
                        workDataOf(BackgroundScheduler.KEY_ERROR to failures.joinToString(" · ")),
                    )
                }
                setProgress(
                    workDataOf(
                        BackgroundScheduler.KEY_PROGRESS to 0.95f,
                        BackgroundScheduler.KEY_STATUS to "Scheduling analysis…",
                    )
                )
                BackgroundScheduler.enqueueAnalysis(applicationContext)
            }
            Result.success(workDataOf(BackgroundScheduler.KEY_PROGRESS to 1f, BackgroundScheduler.KEY_STATUS to "Complete"))
        }.getOrDefault(Result.retry())
    }
}

/** Analyses the ten newest games of every linked account and caches every report on disk. */
class AutoAnalysisWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params), KoinComponent {
    private val sync: SyncEngine by inject()
    private val repo: ChessRepository by inject()
    private val engine: StockfishEngine by inject()
    private val settings: SettingsRepository by inject()

    override suspend fun doWork(): Result = withContext(Dispatchers.Default) {
        runCatching {
            val freshnessMs = 12L * 60 * 60 * 1000
            val prefs = settings.settings.first()
            val useEngine = prefs.engineEnabled && engine.isAvailable
            val depth = prefs.analysisDepth.coerceIn(12, 22)
            val multiPv = prefs.multiPv.coerceIn(1, 5)
            val analyseAll = inputData.getBoolean(BackgroundScheduler.KEY_ANALYSE_ALL, false)
            val existingIds = if (analyseAll) {
                runCatching { repo.observeAnalyses().first().map { it.report.gameId }.toSet() }
                    .getOrDefault(emptySet())
            } else emptySet()
            sync.ownAccounts().forEach { account ->
                if (isStopped) return@withContext Result.failure()
                val allGames = repo.observeGames(account.username).first()
                val games = if (analyseAll) {
                    allGames.filterNot { it.id in existingIds }.take(100)
                } else allGames.take(10)
                games.forEach { game ->
                    if (isStopped) return@withContext Result.failure()
                    val hash = game.pgn.hashCode()
                    val cached = runCatching { repo.analysisFor(game.id) }.getOrNull()
                    if (!analyseAll && cached != null && cached.pgnHash == hash &&
                        System.currentTimeMillis() - cached.analyzedAt < freshnessMs
                    ) {
                        return@forEach
                    }
                    runCatching {
                        val fallback = PgnEvaluator(game)
                        val evaluator = if (useEngine) HybridEvaluator(engine, fallback) else fallback
                        val report = GameReviewEngine.analyse(
                            game = game,
                            evaluator = evaluator,
                            depth = depth,
                            multiPv = multiPv,
                            maxPlies = Int.MAX_VALUE,
                        )
                        repo.saveAnalysis(game.id, account.username, report, hash, depth, multiPv)
                    }
                }
            }
            Result.success()
        }.getOrDefault(Result.retry())
    }
}

/** Builds an opponent dossier off the UI thread and stores it in Room. */
class ScoutWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params), KoinComponent {
    private val sync: SyncEngine by inject()
    private val repo: ChessRepository by inject()
    private val json: Json by inject()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        runCatching {
            val username = inputData.getString(BackgroundScheduler.KEY_SCOUT_USER).orBlank()
            val platform = Platform.valueOf(
                inputData.getString(BackgroundScheduler.KEY_SCOUT_PLATFORM) ?: Platform.CHESS_COM.name,
            )
            val limit = inputData.getInt(BackgroundScheduler.KEY_GAME_LIMIT, 500)
            if (username.isBlank() || isStopped) return@withContext Result.failure()

            setProgress(workDataOf(BackgroundScheduler.KEY_PROGRESS to 0.1f))
            val profile = sync.fetchProfile(username, platform)
                ?: return@withContext Result.failure(
                    workDataOf(BackgroundScheduler.KEY_ERROR to "Player not found on ${platform.label}"),
                )
            if (isStopped) return@withContext Result.failure()
            setProgress(workDataOf(BackgroundScheduler.KEY_PROGRESS to 0.4f))
            val games = sync.scoutGames(profile.username, platform, limit)
            if (isStopped) return@withContext Result.failure()
            if (games.isEmpty()) {
                return@withContext Result.failure(
                    workDataOf(
                        BackgroundScheduler.KEY_ERROR to
                            "No games found for ${profile.username} — try the other platform or check the name",
                    )
                )
            }
            setProgress(workDataOf(BackgroundScheduler.KEY_PROGRESS to 0.8f))
            val own = sync.ownAccounts().map { it.username.lowercase() }.toSet()
            val card = OpponentGameplan.build(profile.username, platform, games, own)
            repo.saveDossier("${platform.name}:${profile.username.lowercase()}", card)
            setProgress(workDataOf(BackgroundScheduler.KEY_PROGRESS to 1f))
            Result.success(
                workDataOf(
                    BackgroundScheduler.KEY_SCOUT_KEY to "${platform.name}:${profile.username.lowercase()}",
                    BackgroundScheduler.KEY_SCOUT_NAME to profile.username,
                    BackgroundScheduler.KEY_SCOUT_PLATFORM to platform.name,
                )
            )
        }.getOrElse { error ->
            if (runAttemptCount >= 2) {
                Result.failure(workDataOf(BackgroundScheduler.KEY_ERROR to (error.message ?: "Scout failed")))
            } else Result.retry()
        }
    }
}

private fun String?.orBlank(): String = this?.trim().orEmpty()

object BackgroundScheduler {
    const val KEY_GAME_LIMIT = "game_limit"
    const val KEY_SCOUT_USER = "scout_user"
    const val KEY_SCOUT_PLATFORM = "scout_platform"
    const val KEY_SCOUT_KEY = "scout_key"
    const val KEY_PROGRESS = "progress"
    const val KEY_ERROR = "error"
    const val KEY_STATUS = "status"
    const val KEY_SCOUT_NAME = "scout_name"
    const val KEY_ANALYSE_ALL = "analyse_all"

    private const val PERIODIC_SYNC = "brilliantboard_periodic_sync"
    private const val SYNC_NOW = "brilliantboard_sync_now"
    private const val ANALYSIS_NOW = "brilliantboard_auto_analysis"
    private const val SCOUT_NOW = "brilliantboard_scout_now"
    private const val SCOUT_TAG = "brilliantboard_scout"

    fun schedule(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val periodic = PeriodicWorkRequestBuilder<SyncWorker>(12, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(PERIODIC_SYNC, ExistingPeriodicWorkPolicy.KEEP, periodic)
        enqueueNow(context, policy = ExistingWorkPolicy.KEEP)
    }

    fun enqueueNow(
        context: Context,
        gameLimit: Int? = null,
        policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE,
    ) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraints)
            .setInputData(
                if (gameLimit == null) workDataOf() else workDataOf(KEY_GAME_LIMIT to gameLimit)
            )
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(SYNC_NOW, policy, request)
    }

    fun cancelSync(context: Context) {
        val manager = WorkManager.getInstance(context.applicationContext)
        manager.cancelUniqueWork(SYNC_NOW)
        manager.cancelUniqueWork(ANALYSIS_NOW)
    }

    fun enqueueAnalysis(context: Context, analyseAll: Boolean = false) {
        val request = OneTimeWorkRequestBuilder<AutoAnalysisWorker>()
            .setInputData(workDataOf(KEY_ANALYSE_ALL to analyseAll))
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(
                ANALYSIS_NOW,
                if (analyseAll) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                request,
            )
    }

    fun enqueueScout(context: Context, username: String, platform: Platform, gameLimit: Int) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<ScoutWorker>()
            .setConstraints(constraints)
            .addTag(SCOUT_TAG)
            .setInputData(
                workDataOf(
                    KEY_SCOUT_USER to username,
                    KEY_SCOUT_PLATFORM to platform.name,
                    KEY_GAME_LIMIT to gameLimit,
                )
            )
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(SCOUT_NOW, ExistingWorkPolicy.REPLACE, request)
    }

    fun cancelScout(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(SCOUT_NOW)
    }

    fun observeScout(context: Context): Flow<List<WorkInfo>> =
        WorkManager.getInstance(context.applicationContext).getWorkInfosForUniqueWorkFlow(SCOUT_NOW)

    fun observeSync(context: Context): Flow<List<WorkInfo>> =
        WorkManager.getInstance(context.applicationContext).getWorkInfosForUniqueWorkFlow(SYNC_NOW)
}

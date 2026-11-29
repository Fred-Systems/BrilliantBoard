package com.fredsystems.brilliantboard.data.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.fredsystems.brilliantboard.data.repository.ChessRepository
import com.fredsystems.brilliantboard.data.repository.SettingsRepository
import com.fredsystems.brilliantboard.data.repository.SyncEngine
import com.fredsystems.brilliantboard.domain.review.GameReviewEngine
import com.fredsystems.brilliantboard.engine.HybridEvaluator
import com.fredsystems.brilliantboard.engine.PgnEvaluator
import com.fredsystems.brilliantboard.engine.StockfishEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.concurrent.TimeUnit

/** Syncs every linked account in the background, then schedules fresh analysis. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params), KoinComponent {
    private val sync: SyncEngine by inject()
    private val settings: SettingsRepository by inject()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        runCatching {
            val accounts = sync.ownAccounts()
            if (accounts.isNotEmpty()) {
                val limit = settings.settings.first().syncGameLimit
                accounts.forEach { account ->
                    runCatching { sync.sync(account.username, account.platform, limit) }
                }
                BackgroundScheduler.enqueueAnalysis(applicationContext)
            }
            Result.success()
        }.getOrDefault(Result.retry())
    }
}

/** Analyses the ten newest games of every linked account and caches every report on disk. */
class AutoAnalysisWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params), KoinComponent {
    private val sync: SyncEngine by inject()
    private val repo: ChessRepository by inject()
    private val engine: StockfishEngine by inject()

    override suspend fun doWork(): Result = withContext(Dispatchers.Default) {
        runCatching {
            val freshnessMs = 12L * 60 * 60 * 1000
            sync.ownAccounts().forEach { account ->
                repo.observeGames(account.username).first().take(10).forEach { game ->
                    val hash = game.pgn.hashCode()
                    val cached = runCatching { repo.analysisFor(game.id) }.getOrNull()
                    if (cached != null && cached.pgnHash == hash &&
                        System.currentTimeMillis() - cached.analyzedAt < freshnessMs
                    ) {
                        return@forEach
                    }
                    runCatching {
                        val evaluator = HybridEvaluator(engine, PgnEvaluator(game))
                        val report = GameReviewEngine.analyse(
                            game = game,
                            evaluator = evaluator,
                            depth = 12,
                            multiPv = 3,
                            maxPlies = Int.MAX_VALUE,
                        )
                        repo.saveAnalysis(game.id, account.username, report, hash, 12, 3)
                    }
                }
            }
            Result.success()
        }.getOrDefault(Result.retry())
    }
}

object BackgroundScheduler {
    private const val PERIODIC_SYNC = "brilliantboard_periodic_sync"
    private const val SYNC_NOW = "brilliantboard_sync_now"
    private const val ANALYSIS_NOW = "brilliantboard_auto_analysis"

    fun schedule(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val periodic = PeriodicWorkRequestBuilder<SyncWorker>(12, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(PERIODIC_SYNC, ExistingPeriodicWorkPolicy.KEEP, periodic)
        enqueueNow(context)
    }

    fun enqueueNow(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(SYNC_NOW, ExistingWorkPolicy.REPLACE, request)
    }

    fun enqueueAnalysis(context: Context) {
        val request = OneTimeWorkRequestBuilder<AutoAnalysisWorker>().build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(ANALYSIS_NOW, ExistingWorkPolicy.REPLACE, request)
    }
}

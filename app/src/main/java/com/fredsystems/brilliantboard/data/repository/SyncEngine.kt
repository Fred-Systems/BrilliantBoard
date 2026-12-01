package com.fredsystems.brilliantboard.data.repository

import com.fredsystems.brilliantboard.data.local.AccountDao
import com.fredsystems.brilliantboard.data.local.GameDao
import com.fredsystems.brilliantboard.data.local.RatingDao
import com.fredsystems.brilliantboard.data.local.SyncStateDao
import com.fredsystems.brilliantboard.data.local.SyncStateEntity
import com.fredsystems.brilliantboard.data.remote.ChessComApi
import com.fredsystems.brilliantboard.data.remote.LichessApi
import com.fredsystems.brilliantboard.data.remote.dto.ChessComGame
import com.fredsystems.brilliantboard.data.scraper.PgnParser
import com.fredsystems.brilliantboard.domain.model.GameRecord
import com.fredsystems.brilliantboard.domain.model.Platform
import com.fredsystems.brilliantboard.domain.model.PlayerProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.withContext
import java.util.Calendar

data class SyncResult(val gamesImported: Int, val platform: Platform, val username: String)

/** Imports and incrementally synchronises Chess.com and Lichess accounts. */
class SyncEngine(
    private val chessComApi: ChessComApi,
    private val lichessApi: LichessApi,
    private val parser: PgnParser,
    private val accountDao: AccountDao,
    private val gameDao: GameDao,
    private val ratingDao: RatingDao,
    private val syncStateDao: SyncStateDao,
) {
    suspend fun linkOwnAccount(username: String, platform: Platform) = withContext(Dispatchers.IO) {
        val profile = fetchProfile(username, platform) ?: return@withContext null
        accountDao.upsert(
            com.fredsystems.brilliantboard.data.local.AccountEntity(
                id = "${platform.name}:${profile.username.lowercase()}",
                username = profile.username.lowercase(),
                platform = platform.name,
                displayName = profile.displayName,
                avatarUrl = profile.avatarUrl,
                country = profile.country,
                isOwn = true,
                lastSyncedAt = System.currentTimeMillis(),
            )
        )
        profile.copy(isOwnAccount = true)
    }

    suspend fun unlinkAccount(username: String, platform: Platform) = withContext(Dispatchers.IO) {
        val key = "${platform.name}:${username.lowercase()}"
        accountDao.delete(key)
        gameDao.deleteFor(username.lowercase())
        syncStateDao.delete(key)
    }

    /** Removes games/accounts left behind by previous versions' scouting imports. */
    suspend fun cleanupNonOwnData() = withContext(Dispatchers.IO) {
        accountDao.all().filter { !it.isOwn }.forEach { account ->
            gameDao.deleteFor(account.username.lowercase())
            accountDao.delete(account.id)
            syncStateDao.delete(account.id)
        }
    }

    suspend fun ownAccounts(): List<PlayerProfile> = withContext(Dispatchers.IO) {
        accountDao.ownAccounts().map { it.toProfile() }
    }

    fun observeOwnAccounts(): Flow<List<PlayerProfile>> = accountDao.observeAll()
        .map { rows -> rows.filter { it.isOwn }.map { it.toProfile() } }
        .flowOn(Dispatchers.IO)

    suspend fun fetchProfile(username: String, platform: Platform): PlayerProfile? =
        withContext(Dispatchers.IO) {
            when (platform) {
                Platform.CHESS_COM -> chessComApi.profile(username)?.let { profile ->
                    profile.toProfile(platform, chessComApi.stats(username))
                }
                Platform.LICHESS -> lichessApi.profile(username)?.let { user ->
                    user.toProfile(lichessApi.ratingHistory(username))
                }
            }
        }

    suspend fun sync(username: String, platform: Platform, maxGames: Int = 500): SyncResult =
        withContext(Dispatchers.IO) {
        val key = "${platform.name}:${username.lowercase()}"
        val state = syncStateDao.find(key)
        val limit = SyncGameLimits.effective(maxGames)
        val previousLimit = state?.cursor?.toIntOrNull() ?: 500
        val lastSync = if (limit > SyncGameLimits.effective(previousLimit)) 0L else state?.lastSyncedAt ?: 0L
        val count = when (platform) {
            Platform.CHESS_COM -> syncChessCom(username, lastSync, limit)
            Platform.LICHESS -> syncLichess(username, lastSync, limit)
        }
        syncStateDao.upsert(
            state?.copy(lastSyncedAt = System.currentTimeMillis(), cursor = maxGames.toString())
                ?: SyncStateEntity(key = key, lastSyncedAt = System.currentTimeMillis(), cursor = maxGames.toString())
        )
        val existing = accountDao.find(username.lowercase(), platform.name)
        accountDao.upsert(
            com.fredsystems.brilliantboard.data.local.AccountEntity(
                id = key,
                username = username.lowercase(),
                platform = platform.name,
                displayName = existing?.displayName,
                avatarUrl = existing?.avatarUrl,
                country = existing?.country,
                isOwn = existing?.isOwn ?: false,
                lastSyncedAt = System.currentTimeMillis(),
            )
        )
        SyncResult(count, platform, username)
    }

    private suspend fun syncChessCom(username: String, lastSync: Long, maxGames: Int): Int {
        val archives = chessComApi.archives(username)
        var imported = 0
        for (url in archives.sortedByDescending { archiveEnd(it) }) {
            if (imported >= maxGames) break
            if (lastSync > 0 && archiveEnd(url) < lastSync) break
            runCatching {
                val games = chessComApi.monthlyGames(url).sortedByDescending { it.endTime }
                val records = games.take(maxGames - imported).mapNotNull { game ->
                    runCatching { game.toRecord(username, url) }.getOrNull()
                }
                val unique = records.distinctBy { it.id }
                if (unique.isNotEmpty()) {
                    gameDao.upsertAll(unique.map { it.toEntity(username.lowercase()) })
                }
                imported += unique.size
            }.onFailure {
                // A single bad month must not abort the whole import.
            }
        }
        return imported
    }

    private suspend fun syncLichess(username: String, lastSync: Long, maxGames: Int): Int {
        lichessApi.profile(username)?.let { user ->
            val history = lichessApi.ratingHistory(username)
            ratingDao.deleteFor(username.lowercase(), Platform.LICHESS.name)
            ratingDao.upsertAll(history.map { (date, timeClass, rating) ->
                com.fredsystems.brilliantboard.domain.model.RatingPoint(
                    date, rating, com.fredsystems.brilliantboard.domain.model.TimeClass.from(timeClass), Platform.LICHESS
                ).toEntity(username, Platform.LICHESS)
            })
            accountDao.upsert(
                com.fredsystems.brilliantboard.data.local.AccountEntity(
                    id = "${Platform.LICHESS.name}:${username.lowercase()}",
                    username = username.lowercase(),
                    platform = Platform.LICHESS.name,
                    displayName = user.name,
                    country = user.country,
                    isOwn = accountDao.find(username.lowercase(), Platform.LICHESS.name)?.isOwn ?: false,
                )
            )
        }

        var imported = 0
        val batch = mutableListOf<GameRecord>()
        lichessApi.games(
            username,
            since = lastSync.takeIf { it > 0 },
            max = maxGames.takeIf { it != Int.MAX_VALUE },
        ).take(maxGames).collect { game ->
            val pgn = game.pgn ?: return@collect
            val record = runCatching {
                parser.parse(
                    pgn,
                    Platform.LICHESS,
                    user = username,
                    fallbackId = "${Platform.LICHESS.name}:${game.id ?: pgn.hashCode()}",
                    preferredId = game.id?.let { "${Platform.LICHESS.name}:$it" },
                )
            }.getOrNull() ?: return@collect
            batch += record
            if (batch.size >= 250) {
                gameDao.upsertAll(batch.map { it.toEntity(username.lowercase()) })
                imported += batch.size
                batch.clear()
            }
        }
        if (batch.isNotEmpty()) {
            gameDao.upsertAll(batch.map { it.toEntity(username.lowercase()) })
            imported += batch.size
        }
        return imported
    }

    private fun ChessComGame.toRecord(username: String, archiveUrl: String): GameRecord? {
        val pgn = pgn ?: return null
        return parser.parse(
            pgn,
            Platform.CHESS_COM,
            user = username,
            fallbackId = url ?: "$archiveUrl:$endTime",
            preferredId = url?.let { "${Platform.CHESS_COM.name}:$it" },
        )
    }

    private fun archiveEnd(url: String): Long {
        val parts = url.trimEnd('/').split('/').takeLast(2)
        val year = parts.getOrNull(0)?.toIntOrNull() ?: return Long.MAX_VALUE
        val month = parts.getOrNull(1)?.toIntOrNull() ?: return Long.MAX_VALUE
        return Calendar.getInstance().apply { clear(); set(year, month, 1) }.timeInMillis
    }

    /** Fetches opponent games straight from the API so scouting never touches local game data. */
    suspend fun scoutGames(username: String, platform: Platform, maxGames: Int = 500): List<GameRecord> =
        withContext(Dispatchers.IO) {
            val limit = SyncGameLimits.effective(maxGames)
            when (platform) {
                Platform.CHESS_COM -> {
                    val games = mutableListOf<GameRecord>()
                    for (url in chessComApi.archives(username, useEtag = false).sortedByDescending { archiveEnd(it) }) {
                        if (games.size >= limit) break
                        val month = runCatching {
                            chessComApi.monthlyGames(url, useEtag = false).sortedByDescending { it.endTime }
                        }.getOrDefault(emptyList())
                        month.take(limit - games.size).forEach { entry ->
                            runCatching { entry.toRecord(username, url) }.getOrNull()?.let { games += it }
                        }
                    }
                    games
                }
                Platform.LICHESS -> {
                    val games = mutableListOf<GameRecord>()
                    lichessApi.games(username, max = limit.takeIf { it != Int.MAX_VALUE })
                        .take(limit)
                        .collect { entry ->
                            val pgn = entry.pgn ?: return@collect
                            runCatching {
                                parser.parse(
                                    pgn,
                                    Platform.LICHESS,
                                    user = username,
                                    fallbackId = "${Platform.LICHESS.name}:${entry.id ?: pgn.hashCode()}",
                                    preferredId = entry.id?.let { "${Platform.LICHESS.name}:$it" },
                                )
                            }.getOrNull()?.let { games += it }
                        }
                    games
                }
            }.distinctBy { it.id }
        }
}

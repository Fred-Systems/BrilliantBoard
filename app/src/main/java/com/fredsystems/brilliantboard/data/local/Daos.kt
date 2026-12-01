package com.fredsystems.brilliantboard.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

data class NamePlatform(val name: String, val platform: String)

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts ORDER BY isOwn DESC, username ASC")
    fun observeAll(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts WHERE isOwn = 1")
    suspend fun ownAccounts(): List<AccountEntity>

    @Query("SELECT * FROM accounts")
    suspend fun all(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE username = :username AND platform = :platform LIMIT 1")
    suspend fun find(username: String, platform: String): AccountEntity?

    @Query("SELECT * FROM accounts WHERE username LIKE :pattern ORDER BY isOwn DESC LIMIT 20")
    suspend fun search(pattern: String): List<AccountEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(account: AccountEntity)

    @Query("DELETE FROM accounts WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface GameDao {
    @Query("SELECT * FROM games WHERE ownerUsername = :username ORDER BY playedAt DESC LIMIT :limit")
    fun observeGames(username: String, limit: Int = 10_000): Flow<List<GameEntity>>

    @Query(
        """SELECT * FROM games WHERE ownerUsername = :username AND (:eco IS NULL OR eco = :eco)
        AND (:side IS NULL OR userSide = :side) AND (:timeClass IS NULL OR timeClass = :timeClass)
        AND playedAt BETWEEN :from AND :to ORDER BY playedAt DESC"""
    )
    suspend fun filter(
        username: String,
        eco: String?,
        side: String?,
        timeClass: String?,
        from: Long,
        to: Long,
    ): List<GameEntity>

    @Query("SELECT * FROM games WHERE id = :id LIMIT 1")
    suspend fun find(id: String): GameEntity?

    @Query("SELECT COUNT(*) FROM games WHERE ownerUsername = :username")
    suspend fun count(username: String): Int

    @Query("SELECT DISTINCT white AS name, platform FROM games WHERE white LIKE :pattern ORDER BY name LIMIT 15")
    suspend fun whiteNames(pattern: String): List<NamePlatform>

    @Query("SELECT DISTINCT black AS name, platform FROM games WHERE black LIKE :pattern ORDER BY name LIMIT 15")
    suspend fun blackNames(pattern: String): List<NamePlatform>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(games: List<GameEntity>)

    @Query("DELETE FROM games WHERE ownerUsername = :username")
    suspend fun deleteFor(username: String)
}

@Dao
interface RatingDao {
    @Query("SELECT * FROM rating_points WHERE username = :username AND platform = :platform ORDER BY date ASC")
    suspend fun forPlayer(username: String, platform: String): List<RatingEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(points: List<RatingEntity>)

    @Query("DELETE FROM rating_points WHERE username = :username AND platform = :platform")
    suspend fun deleteFor(username: String, platform: String)
}

@Dao
interface SyncStateDao {
    @Query("SELECT * FROM sync_state WHERE key = :key LIMIT 1")
    suspend fun find(key: String): SyncStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: SyncStateEntity)

    @Query("DELETE FROM sync_state WHERE key = :key")
    suspend fun delete(key: String)
}

@Dao
interface AnalysisDao {
    @Query("SELECT * FROM analyses ORDER BY analyzedAt DESC")
    fun observeAll(): Flow<List<AnalysisEntity>>

    @Query("SELECT * FROM analyses WHERE gameId = :gameId LIMIT 1")
    suspend fun find(gameId: String): AnalysisEntity?

    @Query("SELECT * FROM analyses WHERE ownerUsername = :owner ORDER BY analyzedAt DESC LIMIT :limit")
    suspend fun latest(owner: String, limit: Int = 100): List<AnalysisEntity>

    @Query("SELECT COUNT(*) FROM analyses")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(analysis: AnalysisEntity)

    @Query("DELETE FROM analyses WHERE gameId = :gameId")
    suspend fun delete(gameId: String)
}

@Dao
interface ScoutDossierDao {
    @Query("SELECT * FROM scout_dossiers ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ScoutDossierEntity>>

    @Query("SELECT * FROM scout_dossiers WHERE key = :key LIMIT 1")
    suspend fun find(key: String): ScoutDossierEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(dossier: ScoutDossierEntity)

    @Query("DELETE FROM scout_dossiers WHERE key = :key")
    suspend fun delete(key: String)
}

@androidx.room.Database(
    entities = [
        AccountEntity::class, GameEntity::class, RatingEntity::class,
        SyncStateEntity::class, AnalysisEntity::class, ScoutDossierEntity::class,
    ],
    version = 4,
    exportSchema = false,
)
abstract class AppDatabase : androidx.room.RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun gameDao(): GameDao
    abstract fun ratingDao(): RatingDao
    abstract fun syncStateDao(): SyncStateDao
    abstract fun analysisDao(): AnalysisDao
    abstract fun scoutDossierDao(): ScoutDossierDao
}

val ANALYSIS_MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS analyses (
                gameId TEXT NOT NULL PRIMARY KEY,
                ownerUsername TEXT NOT NULL,
                whiteAccuracy REAL NOT NULL,
                blackAccuracy REAL NOT NULL,
                whitePerformanceElo INTEGER NOT NULL,
                blackPerformanceElo INTEGER NOT NULL,
                reviewsJson TEXT NOT NULL,
                evalGraphJson TEXT NOT NULL,
                analyzedAt INTEGER NOT NULL,
                pgnHash INTEGER NOT NULL,
                depth INTEGER NOT NULL,
                multiPv INTEGER NOT NULL
            )"""
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_analyses_ownerUsername ON analyses(ownerUsername)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_analyses_analyzedAt ON analyses(analyzedAt)")
    }
}

val DOSSIER_MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS scout_dossiers (
                key TEXT NOT NULL PRIMARY KEY,
                opponentName TEXT NOT NULL,
                platform TEXT NOT NULL,
                cardJson TEXT NOT NULL,
                gamesAnalyzed INTEGER NOT NULL,
                createdAt INTEGER NOT NULL,
                updatedAt INTEGER NOT NULL
            )"""
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_scout_dossiers_updatedAt ON scout_dossiers(updatedAt)")
    }
}

val GAME_ID_MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("DELETE FROM games WHERE id LIKE '%:Chess.com'")
        db.execSQL("DELETE FROM analyses WHERE gameId LIKE '%:Chess.com'")
        db.execSQL("DELETE FROM sync_state WHERE key LIKE 'CHESS_COM:%'")
    }
}

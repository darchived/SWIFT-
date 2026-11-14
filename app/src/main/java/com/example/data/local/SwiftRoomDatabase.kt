package com.example.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "cached_profiles")
data class CachedProfileEntity(
    @PrimaryKey val userId: String,
    val username: String,
    val displayName: String,
    val email: String,
    val emailVerified: Boolean,
    val bio: String,
    val avatarType: String,
    val builtinAvatarId: String,
    val avatarUrl: String?,
    val avatarBgHex: String,
    val avatarAccentHex: String,
    val avatarDecoration: String,
    val profileTheme: String,
    val lastUsernameChangeAt: Long?,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(tableName = "cached_preferences")
data class CachedPreferencesEntity(
    @PrimaryKey val userId: String,
    val themeMode: String,
    val reducedMotion: Boolean,
    val privacyProfileVisibility: String,
    val privacyShowStats: Boolean,
    val privacyShowBio: Boolean,
    val privacyChatHistoryCloudSync: Boolean,
    val privacySaveMemory: Boolean,
    val privacyAllowDiagnostics: Boolean,
    val voiceProvider: String,
    val voiceId: String,
    val voiceName: String,
    val voiceGender: String,
    val voiceStyle: String,
    val voiceSpeed: Float,
    val voicePitch: Float,
    val voiceVolume: Float,
    val voiceLanguage: String,
    val voiceAccent: String,
    val elevenLabsVoiceId: String,
    val updatedAt: Long
)

@Entity(tableName = "cached_stats")
data class CachedStatsEntity(
    @PrimaryKey val userId: String,
    val commandsCount: Long,
    val conversationCount: Long,
    val messageCount: Long,
    val activityCount: Long,
    val daysActive: Long,
    val hoursSaved: Double,
    val dailyCommands: Long,
    val statsResetAt: Long?,
    val updatedAt: Long
)

@Entity(
    tableName = "cached_threads",
    indices = [Index(value = ["userId", "updatedAt"])]
)
data class CachedThreadEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val title: String,
    val source: String,
    val isDeleted: Boolean,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "cached_messages",
    indices = [Index(value = ["userId", "threadId", "timestamp"])]
)
data class CachedMessageEntity(
    @PrimaryKey val id: String,
    val threadId: String,
    val userId: String,
    val sender: String,
    val text: String,
    val timestamp: Long,
    val sourceLabel: String?,
    val isError: Boolean,
    val isLocalFallback: Boolean,
    val attachedFileName: String?
)

@Entity(
    tableName = "cached_memories",
    indices = [Index(value = ["userId", "updatedAt"])]
)
data class CachedMemoryEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val memoryKey: String,
    val memoryValue: String,
    val category: String,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "cached_connections",
    indices = [Index(value = ["userId", "provider"])]
)
data class CachedConnectionEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val provider: String,
    val title: String,
    val description: String,
    val status: String,
    val accountName: String?,
    val accountEmail: String?,
    val scopesCsv: String,
    val syncStatus: String,
    val lastSyncedAt: Long?,
    val updatedAt: Long
)

@Entity(
    tableName = "sync_queue",
    indices = [Index(value = ["userId", "createdAt"])]
)
data class SyncQueueEntity(
    @PrimaryKey(autoGenerate = true) val queueId: Long = 0,
    val userId: String,
    val entityType: String, // "profile", "preferences", "stats", "thread", "message", "memory", "connection"
    val entityId: String,
    val operation: String, // "upsert", "delete"
    val payloadJson: String,
    val createdAt: Long = System.currentTimeMillis(),
    val retryCount: Int = 0,
    val lastError: String? = null
)

@Dao
interface SwiftAccountDao {
    @Query("SELECT * FROM cached_profiles WHERE userId = :userId LIMIT 1")
    fun observeProfile(userId: String): Flow<CachedProfileEntity?>

    @Query("SELECT * FROM cached_profiles WHERE userId = :userId LIMIT 1")
    suspend fun getProfile(userId: String): CachedProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProfile(profile: CachedProfileEntity)

    @Query("SELECT * FROM cached_preferences WHERE userId = :userId LIMIT 1")
    fun observePreferences(userId: String): Flow<CachedPreferencesEntity?>

    @Query("SELECT * FROM cached_preferences WHERE userId = :userId LIMIT 1")
    suspend fun getPreferences(userId: String): CachedPreferencesEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPreferences(prefs: CachedPreferencesEntity)

    @Query("SELECT * FROM cached_stats WHERE userId = :userId LIMIT 1")
    fun observeStats(userId: String): Flow<CachedStatsEntity?>

    @Query("SELECT * FROM cached_stats WHERE userId = :userId LIMIT 1")
    suspend fun getStats(userId: String): CachedStatsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStats(stats: CachedStatsEntity)

    @Query("DELETE FROM cached_profiles WHERE userId = :userId")
    suspend fun deleteProfileForUser(userId: String)

    @Query("DELETE FROM cached_preferences WHERE userId = :userId")
    suspend fun deletePreferencesForUser(userId: String)

    @Query("DELETE FROM cached_stats WHERE userId = :userId")
    suspend fun deleteStatsForUser(userId: String)

    @Query("DELETE FROM cached_profiles WHERE userId <> :activeUserId")
    suspend fun deleteProfilesExcept(activeUserId: String)

    @Query("DELETE FROM cached_preferences WHERE userId <> :activeUserId")
    suspend fun deletePreferencesExcept(activeUserId: String)

    @Query("DELETE FROM cached_stats WHERE userId <> :activeUserId")
    suspend fun deleteStatsExcept(activeUserId: String)
}

@Dao
interface SwiftChatDao {
    @Query("SELECT * FROM cached_threads WHERE userId = :userId AND isDeleted = 0 ORDER BY updatedAt DESC")
    suspend fun getThreadsForUser(userId: String): List<CachedThreadEntity>

    @Query("SELECT * FROM cached_threads WHERE userId = :userId AND isDeleted = 1 ORDER BY updatedAt DESC")
    suspend fun getDeletedThreadsForUser(userId: String): List<CachedThreadEntity>

    @Query("SELECT * FROM cached_messages WHERE userId = :userId AND threadId = :threadId ORDER BY timestamp ASC")
    suspend fun getMessagesForThread(userId: String, threadId: String): List<CachedMessageEntity>

    @Query("SELECT * FROM cached_messages WHERE userId = :userId ORDER BY timestamp ASC")
    suspend fun getAllMessagesForUser(userId: String): List<CachedMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertThread(thread: CachedThreadEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertThreads(threads: List<CachedThreadEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMessage(message: CachedMessageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMessages(messages: List<CachedMessageEntity>)

    @Query("UPDATE cached_threads SET isDeleted = :deleted, updatedAt = :updatedAt WHERE userId = :userId AND id = :threadId")
    suspend fun setThreadDeleted(userId: String, threadId: String, deleted: Boolean, updatedAt: Long)

    @Query("UPDATE cached_threads SET title = :title, updatedAt = :updatedAt WHERE userId = :userId AND id = :threadId")
    suspend fun renameThread(userId: String, threadId: String, title: String, updatedAt: Long)

    @Query("DELETE FROM cached_messages WHERE userId = :userId")
    suspend fun deleteMessagesForUser(userId: String)

    @Query("DELETE FROM cached_threads WHERE userId = :userId")
    suspend fun deleteThreadsForUser(userId: String)

    @Query("DELETE FROM cached_messages WHERE userId <> :activeUserId")
    suspend fun deleteMessagesExcept(activeUserId: String)

    @Query("DELETE FROM cached_threads WHERE userId <> :activeUserId")
    suspend fun deleteThreadsExcept(activeUserId: String)
}

@Dao
interface SwiftMemoryDao {
    @Query("SELECT * FROM cached_memories WHERE userId = :userId ORDER BY updatedAt DESC")
    suspend fun getMemoriesForUser(userId: String): List<CachedMemoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMemories(memories: List<CachedMemoryEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMemory(memory: CachedMemoryEntity)

    @Query("DELETE FROM cached_memories WHERE userId = :userId AND id = :memoryId")
    suspend fun deleteMemoryById(userId: String, memoryId: String)

    @Query("DELETE FROM cached_memories WHERE userId = :userId")
    suspend fun deleteAllMemoriesForUser(userId: String)

    @Query("DELETE FROM cached_memories WHERE userId <> :activeUserId")
    suspend fun deleteMemoriesExcept(activeUserId: String)
}

@Dao
interface SwiftConnectionDao {
    @Query("SELECT * FROM cached_connections WHERE userId = :userId ORDER BY provider ASC")
    fun observeConnectionsForUser(userId: String): Flow<List<CachedConnectionEntity>>

    @Query("SELECT * FROM cached_connections WHERE userId = :userId ORDER BY provider ASC")
    suspend fun getConnectionsForUser(userId: String): List<CachedConnectionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConnection(connection: CachedConnectionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConnections(connections: List<CachedConnectionEntity>)

    @Query("DELETE FROM cached_connections WHERE userId = :userId")
    suspend fun deleteConnectionsForUser(userId: String)

    @Query("DELETE FROM cached_connections WHERE userId <> :activeUserId")
    suspend fun deleteConnectionsExcept(activeUserId: String)
}

@Dao
interface SwiftSyncQueueDao {
    @Query("SELECT * FROM sync_queue WHERE userId = :userId ORDER BY queueId ASC")
    suspend fun getPendingForUser(userId: String): List<SyncQueueEntity>

    @Query("SELECT COUNT(*) FROM sync_queue WHERE userId = :userId")
    fun observePendingCount(userId: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM sync_queue WHERE userId = :userId")
    suspend fun getPendingCount(userId: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun enqueue(item: SyncQueueEntity): Long

    @Query("DELETE FROM sync_queue WHERE queueId = :queueId")
    suspend fun deleteById(queueId: Long)

    @Query("UPDATE sync_queue SET retryCount = retryCount + 1, lastError = :error WHERE queueId = :queueId")
    suspend fun markRetryError(queueId: Long, error: String?)

    @Query("DELETE FROM sync_queue WHERE userId = :userId")
    suspend fun clearForUser(userId: String)

    @Query("DELETE FROM sync_queue WHERE userId <> :activeUserId")
    suspend fun clearExcept(activeUserId: String)
}

@Database(
    entities = [
        CachedProfileEntity::class,
        CachedPreferencesEntity::class,
        CachedStatsEntity::class,
        CachedThreadEntity::class,
        CachedMessageEntity::class,
        CachedMemoryEntity::class,
        CachedConnectionEntity::class,
        SyncQueueEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class SwiftRoomDatabase : RoomDatabase() {
    abstract fun accountDao(): SwiftAccountDao
    abstract fun chatDao(): SwiftChatDao
    abstract fun memoryDao(): SwiftMemoryDao
    abstract fun connectionDao(): SwiftConnectionDao
    abstract fun syncQueueDao(): SwiftSyncQueueDao

    suspend fun wipeUser(userId: String) {
        accountDao().deleteProfileForUser(userId)
        accountDao().deletePreferencesForUser(userId)
        accountDao().deleteStatsForUser(userId)
        chatDao().deleteMessagesForUser(userId)
        chatDao().deleteThreadsForUser(userId)
        memoryDao().deleteAllMemoriesForUser(userId)
        connectionDao().deleteConnectionsForUser(userId)
        syncQueueDao().clearForUser(userId)
    }

    suspend fun isolateActiveUser(activeUserId: String) {
        accountDao().deleteProfilesExcept(activeUserId)
        accountDao().deletePreferencesExcept(activeUserId)
        accountDao().deleteStatsExcept(activeUserId)
        chatDao().deleteMessagesExcept(activeUserId)
        chatDao().deleteThreadsExcept(activeUserId)
        memoryDao().deleteMemoriesExcept(activeUserId)
        connectionDao().deleteConnectionsExcept(activeUserId)
        syncQueueDao().clearExcept(activeUserId)
    }

    companion object {
        @Volatile
        private var instance: SwiftRoomDatabase? = null

        fun getInstance(context: Context): SwiftRoomDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SwiftRoomDatabase::class.java,
                    "swift_account_cache_v1.db"
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { instance = it }
            }
        }

        fun createInMemoryForTesting(context: Context): SwiftRoomDatabase {
            return Room.inMemoryDatabaseBuilder(
                context.applicationContext,
                SwiftRoomDatabase::class.java
            )
                .allowMainThreadQueries()
                .build()
        }
    }
}

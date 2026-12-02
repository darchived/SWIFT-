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
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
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
    val updatedAt: Long,
    val parentThreadId: String? = null,
    val branchAnchorMessageId: String? = null,
    val archived: Boolean = false,
    val pinned: Boolean = false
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
    val attachedFileName: String?,
    val editedAt: Long? = null,
    val feedback: String? = null,
    val sourcesJson: String? = null,
    val codeProjectId: String? = null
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
    val entityType: String,
    val entityId: String,
    val operation: String,
    val payloadJson: String,
    val createdAt: Long = System.currentTimeMillis(),
    val retryCount: Int = 0,
    val lastError: String? = null
)

@Entity(
    tableName = "library_items",
    indices = [Index(value = ["userId", "updatedAt"]), Index(value = ["userId", "folderId"])]
)
data class LibraryItemEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val title: String,
    val fileName: String,
    val mimeType: String,
    val itemType: String,
    val origin: String,
    val syncState: String,
    val localPath: String?,
    val localUri: String?,
    val thumbnailPath: String?,
    val remoteUrl: String?,
    val sourcePageUrl: String?,
    val sourceDomain: String?,
    val licenseInfo: String?,
    val folderId: String?,
    val isFavorite: Boolean,
    val byteSize: Long,
    val sha256: String?,
    val linkedThreadId: String?,
    val tagsCsv: String,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "library_folders",
    indices = [Index(value = ["userId", "updatedAt"])]
)
data class LibraryFolderEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val name: String,
    val parentFolderId: String?,
    val colorHex: String,
    val iconKey: String,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "code_projects",
    indices = [Index(value = ["userId", "updatedAt"])]
)
data class CodeProjectEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val title: String,
    val primaryLanguageId: String,
    val description: String,
    val filesJson: String,
    val revisionsJson: String,
    val lastSandboxOutput: String,
    val linkedThreadId: String?,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "paired_devices",
    indices = [Index(value = ["userId", "lastSeenAt"])]
)
data class PairedDeviceEntity(
    @PrimaryKey val deviceId: String,
    val userId: String,
    val deviceName: String,
    val platform: String,
    val appVersion: String,
    val localIp: String,
    val lanPort: Int,
    val transportMode: String,
    val isOnline: Boolean,
    val allowRemoteControl: Boolean,
    val allowFileTransfer: Boolean,
    val allowScreenStream: Boolean,
    val steamDetected: Boolean,
    val pairedAt: Long,
    val lastSeenAt: Long,
    val aliasName: String = "",
    val batteryPercent: Int = -1,
    val isScreenOn: Boolean = true,
    val isDeviceLocked: Boolean = false,
    val capabilitiesCsv: String = "",
    val connectionLatencyMs: Int = 0
)

@Entity(
    tableName = "file_transfers",
    indices = [Index(value = ["userId", "createdAt"])]
)
data class FileTransferEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val targetDeviceId: String,
    val targetDeviceName: String,
    val direction: String,
    val fileName: String,
    val totalBytes: Long,
    val transferredBytes: Long,
    val speedBytesPerSec: Long,
    val sha256: String,
    val sha256Verified: Boolean,
    val status: String,
    val localPath: String?,
    val errorMessage: String?,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "changelog_reads",
    indices = [Index(value = ["userId", "version"])]
)
data class ChangelogReadEntity(
    @PrimaryKey val id: String, // "$userId::$version"
    val userId: String,
    val version: String,
    val readAtMs: Long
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

@Dao
interface SwiftLibraryDao {
    @Query("SELECT * FROM library_items WHERE userId = :userId ORDER BY updatedAt DESC")
    fun observeItemsForUser(userId: String): Flow<List<LibraryItemEntity>>

    @Query("SELECT * FROM library_items WHERE userId = :userId ORDER BY updatedAt DESC")
    suspend fun getItemsForUser(userId: String): List<LibraryItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertItem(item: LibraryItemEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertItems(items: List<LibraryItemEntity>)

    @Query("DELETE FROM library_items WHERE userId = :userId AND id = :itemId")
    suspend fun deleteItem(userId: String, itemId: String)

    @Query("DELETE FROM library_items WHERE userId = :userId")
    suspend fun deleteAllItemsForUser(userId: String)

    @Query("DELETE FROM library_items WHERE userId <> :activeUserId")
    suspend fun deleteItemsExcept(activeUserId: String)

    @Query("SELECT * FROM library_folders WHERE userId = :userId ORDER BY name ASC")
    fun observeFoldersForUser(userId: String): Flow<List<LibraryFolderEntity>>

    @Query("SELECT * FROM library_folders WHERE userId = :userId ORDER BY name ASC")
    suspend fun getFoldersForUser(userId: String): List<LibraryFolderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFolder(folder: LibraryFolderEntity)

    @Query("DELETE FROM library_folders WHERE userId = :userId AND id = :folderId")
    suspend fun deleteFolder(userId: String, folderId: String)

    @Query("DELETE FROM library_folders WHERE userId = :userId")
    suspend fun deleteAllFoldersForUser(userId: String)

    @Query("DELETE FROM library_folders WHERE userId <> :activeUserId")
    suspend fun deleteFoldersExcept(activeUserId: String)
}

@Dao
interface SwiftEcosystemDao {
    @Query("SELECT * FROM code_projects WHERE userId = :userId ORDER BY updatedAt DESC")
    fun observeProjectsForUser(userId: String): Flow<List<CodeProjectEntity>>

    @Query("SELECT * FROM code_projects WHERE userId = :userId ORDER BY updatedAt DESC")
    suspend fun getProjectsForUser(userId: String): List<CodeProjectEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProject(project: CodeProjectEntity)

    @Query("DELETE FROM code_projects WHERE userId = :userId AND id = :projectId")
    suspend fun deleteProject(userId: String, projectId: String)

    @Query("DELETE FROM code_projects WHERE userId = :userId")
    suspend fun deleteAllProjectsForUser(userId: String)

    @Query("DELETE FROM code_projects WHERE userId <> :activeUserId")
    suspend fun deleteProjectsExcept(activeUserId: String)

    @Query("SELECT * FROM paired_devices WHERE userId = :userId ORDER BY lastSeenAt DESC")
    fun observeDevicesForUser(userId: String): Flow<List<PairedDeviceEntity>>

    @Query("SELECT * FROM paired_devices WHERE userId = :userId ORDER BY lastSeenAt DESC")
    suspend fun getDevicesForUser(userId: String): List<PairedDeviceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDevice(device: PairedDeviceEntity)

    @Query("DELETE FROM paired_devices WHERE userId = :userId AND deviceId = :deviceId")
    suspend fun deleteDevice(userId: String, deviceId: String)

    @Query("DELETE FROM paired_devices WHERE userId = :userId")
    suspend fun deleteAllDevicesForUser(userId: String)

    @Query("DELETE FROM paired_devices WHERE userId <> :activeUserId")
    suspend fun deleteDevicesExcept(activeUserId: String)

    @Query("SELECT * FROM file_transfers WHERE userId = :userId ORDER BY createdAt DESC")
    fun observeTransfersForUser(userId: String): Flow<List<FileTransferEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTransfer(transfer: FileTransferEntity)

    @Query("DELETE FROM file_transfers WHERE userId = :userId")
    suspend fun deleteAllTransfersForUser(userId: String)

    @Query("DELETE FROM file_transfers WHERE userId <> :activeUserId")
    suspend fun deleteTransfersExcept(activeUserId: String)

    @Query("SELECT version FROM changelog_reads WHERE userId = :userId")
    suspend fun getReadVersionsForUser(userId: String): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun markVersionRead(entry: ChangelogReadEntity)

    @Query("DELETE FROM changelog_reads WHERE userId = :userId")
    suspend fun deleteReadsForUser(userId: String)

    @Query("DELETE FROM changelog_reads WHERE userId <> :activeUserId")
    suspend fun deleteReadsExcept(activeUserId: String)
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
        SyncQueueEntity::class,
        LibraryItemEntity::class,
        LibraryFolderEntity::class,
        CodeProjectEntity::class,
        PairedDeviceEntity::class,
        FileTransferEntity::class,
        ChangelogReadEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class SwiftRoomDatabase : RoomDatabase() {
    abstract fun accountDao(): SwiftAccountDao
    abstract fun chatDao(): SwiftChatDao
    abstract fun memoryDao(): SwiftMemoryDao
    abstract fun connectionDao(): SwiftConnectionDao
    abstract fun syncQueueDao(): SwiftSyncQueueDao
    abstract fun libraryDao(): SwiftLibraryDao
    abstract fun ecosystemDao(): SwiftEcosystemDao

    suspend fun wipeUser(userId: String) {
        accountDao().deleteProfileForUser(userId)
        accountDao().deletePreferencesForUser(userId)
        accountDao().deleteStatsForUser(userId)
        chatDao().deleteMessagesForUser(userId)
        chatDao().deleteThreadsForUser(userId)
        memoryDao().deleteAllMemoriesForUser(userId)
        connectionDao().deleteConnectionsForUser(userId)
        syncQueueDao().clearForUser(userId)
        libraryDao().deleteAllItemsForUser(userId)
        libraryDao().deleteAllFoldersForUser(userId)
        ecosystemDao().deleteAllProjectsForUser(userId)
        ecosystemDao().deleteAllDevicesForUser(userId)
        ecosystemDao().deleteAllTransfersForUser(userId)
        ecosystemDao().deleteReadsForUser(userId)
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
        libraryDao().deleteItemsExcept(activeUserId)
        libraryDao().deleteFoldersExcept(activeUserId)
        ecosystemDao().deleteProjectsExcept(activeUserId)
        ecosystemDao().deleteDevicesExcept(activeUserId)
        ecosystemDao().deleteTransfersExcept(activeUserId)
        ecosystemDao().deleteReadsExcept(activeUserId)
    }

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cached_threads ADD COLUMN parentThreadId TEXT")
                db.execSQL("ALTER TABLE cached_threads ADD COLUMN branchAnchorMessageId TEXT")
                db.execSQL("ALTER TABLE cached_threads ADD COLUMN archived INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE cached_threads ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0")

                db.execSQL("ALTER TABLE cached_messages ADD COLUMN editedAt INTEGER")
                db.execSQL("ALTER TABLE cached_messages ADD COLUMN feedback TEXT")
                db.execSQL("ALTER TABLE cached_messages ADD COLUMN sourcesJson TEXT")
                db.execSQL("ALTER TABLE cached_messages ADD COLUMN codeProjectId TEXT")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `library_items` (
                        `id` TEXT NOT NULL PRIMARY KEY,
                        `userId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `fileName` TEXT NOT NULL,
                        `mimeType` TEXT NOT NULL,
                        `itemType` TEXT NOT NULL,
                        `origin` TEXT NOT NULL,
                        `syncState` TEXT NOT NULL,
                        `localPath` TEXT,
                        `localUri` TEXT,
                        `thumbnailPath` TEXT,
                        `remoteUrl` TEXT,
                        `sourcePageUrl` TEXT,
                        `sourceDomain` TEXT,
                        `licenseInfo` TEXT,
                        `folderId` TEXT,
                        `isFavorite` INTEGER NOT NULL,
                        `byteSize` INTEGER NOT NULL,
                        `sha256` TEXT,
                        `linkedThreadId` TEXT,
                        `tagsCsv` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_library_items_userId_updatedAt` ON `library_items` (`userId`, `updatedAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_library_items_userId_folderId` ON `library_items` (`userId`, `folderId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `library_folders` (
                        `id` TEXT NOT NULL PRIMARY KEY,
                        `userId` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `parentFolderId` TEXT,
                        `colorHex` TEXT NOT NULL,
                        `iconKey` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_library_folders_userId_updatedAt` ON `library_folders` (`userId`, `updatedAt`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `code_projects` (
                        `id` TEXT NOT NULL PRIMARY KEY,
                        `userId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `primaryLanguageId` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `filesJson` TEXT NOT NULL,
                        `revisionsJson` TEXT NOT NULL,
                        `lastSandboxOutput` TEXT NOT NULL,
                        `linkedThreadId` TEXT,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_code_projects_userId_updatedAt` ON `code_projects` (`userId`, `updatedAt`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `paired_devices` (
                        `deviceId` TEXT NOT NULL PRIMARY KEY,
                        `userId` TEXT NOT NULL,
                        `deviceName` TEXT NOT NULL,
                        `platform` TEXT NOT NULL,
                        `appVersion` TEXT NOT NULL,
                        `localIp` TEXT NOT NULL,
                        `lanPort` Int NOT NULL DEFAULT 57420,
                        `transportMode` TEXT NOT NULL,
                        `isOnline` INTEGER NOT NULL,
                        `allowRemoteControl` INTEGER NOT NULL,
                        `allowFileTransfer` INTEGER NOT NULL,
                        `allowScreenStream` INTEGER NOT NULL,
                        `steamDetected` INTEGER NOT NULL,
                        `pairedAt` INTEGER NOT NULL,
                        `lastSeenAt` INTEGER NOT NULL
                    )
                    """.trimIndent().replace("Int NOT NULL", "INTEGER NOT NULL")
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_paired_devices_userId_lastSeenAt` ON `paired_devices` (`userId`, `lastSeenAt`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `file_transfers` (
                        `id` TEXT NOT NULL PRIMARY KEY,
                        `userId` TEXT NOT NULL,
                        `targetDeviceId` TEXT NOT NULL,
                        `targetDeviceName` TEXT NOT NULL,
                        `direction` TEXT NOT NULL,
                        `fileName` TEXT NOT NULL,
                        `totalBytes` INTEGER NOT NULL,
                        `transferredBytes` INTEGER NOT NULL,
                        `speedBytesPerSec` INTEGER NOT NULL,
                        `sha256` TEXT NOT NULL,
                        `sha256Verified` INTEGER NOT NULL,
                        `status` TEXT NOT NULL,
                        `localPath` TEXT,
                        `errorMessage` TEXT,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_file_transfers_userId_createdAt` ON `file_transfers` (`userId`, `createdAt`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `changelog_reads` (
                        `id` TEXT NOT NULL PRIMARY KEY,
                        `userId` TEXT NOT NULL,
                        `version` TEXT NOT NULL,
                        `readAtMs` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_changelog_reads_userId_version` ON `changelog_reads` (`userId`, `version`)")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE paired_devices ADD COLUMN aliasName TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE paired_devices ADD COLUMN batteryPercent INTEGER NOT NULL DEFAULT -1")
                db.execSQL("ALTER TABLE paired_devices ADD COLUMN isScreenOn INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE paired_devices ADD COLUMN isDeviceLocked INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE paired_devices ADD COLUMN capabilitiesCsv TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE paired_devices ADD COLUMN connectionLatencyMs INTEGER NOT NULL DEFAULT 0")
            }
        }

        @Volatile
        private var instance: SwiftRoomDatabase? = null

        fun getInstance(context: Context): SwiftRoomDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SwiftRoomDatabase::class.java,
                    "swift_account_cache_v1.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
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

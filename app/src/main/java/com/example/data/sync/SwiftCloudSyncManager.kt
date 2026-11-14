package com.example.data.sync

import android.content.Context
import com.example.data.auth.SwiftAuthManager
import com.example.data.chat.SwiftChatHistoryStore
import com.example.data.local.CachedMemoryEntity
import com.example.data.local.CachedMessageEntity
import com.example.data.local.CachedPreferencesEntity
import com.example.data.local.CachedProfileEntity
import com.example.data.local.CachedStatsEntity
import com.example.data.local.CachedThreadEntity
import com.example.data.local.SwiftRoomDatabase
import com.example.data.local.SyncQueueEntity
import com.example.data.memory.MemoryRecord
import com.example.data.memory.SwiftMemoryManager
import com.example.data.model.ChatMessage
import com.example.data.model.ChatThread
import com.example.data.model.CloudSyncStatus
import com.example.data.model.SwiftAccountStats
import com.example.data.model.SwiftPrivacySettings
import com.example.data.model.SwiftUserProfile
import com.example.data.model.SwiftVoicePreferences
import com.example.data.model.SyncStateSnapshot
import com.example.data.profile.SwiftAvatarManager
import com.example.data.supabase.ApiOutcome
import com.example.data.supabase.SupabaseApiClient
import com.example.util.SwiftNetworkMonitor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Coordinates offline-first Room persistence with Supabase Postgres + Storage sync.
 * Ensures zero cross-user data leakage, honest sync status reporting, and offline queue replay.
 */
class SwiftCloudSyncManager(
    private val context: Context,
    private val authManager: SwiftAuthManager,
    private val roomDb: SwiftRoomDatabase = SwiftRoomDatabase.getInstance(context),
    private val chatStore: SwiftChatHistoryStore = SwiftChatHistoryStore.getInstance(context),
    private val memoryManager: SwiftMemoryManager = SwiftMemoryManager.getInstance(context),
    private val isOnlineProvider: () -> Boolean = { SwiftNetworkMonitor.getInstance(context).refresh().isOnline }
) {
    companion object {
        val THIRTY_DAYS_MS = TimeUnit.DAYS.toMillis(30)
    }

    private val _profile = MutableStateFlow<SwiftUserProfile?>(null)
    val profile: StateFlow<SwiftUserProfile?> = _profile.asStateFlow()

    private val _privacy = MutableStateFlow(SwiftPrivacySettings())
    val privacy: StateFlow<SwiftPrivacySettings> = _privacy.asStateFlow()

    private val _voicePrefs = MutableStateFlow(SwiftVoicePreferences())
    val voicePrefs: StateFlow<SwiftVoicePreferences> = _voicePrefs.asStateFlow()

    private val _stats = MutableStateFlow(SwiftAccountStats())
    val stats: StateFlow<SwiftAccountStats> = _stats.asStateFlow()

    private val _syncState = MutableStateFlow(SyncStateSnapshot())
    val syncState: StateFlow<SyncStateSnapshot> = _syncState.asStateFlow()

    private val _localAvatarFileVersion = MutableStateFlow(0L)
    val localAvatarFileVersion: StateFlow<Long> = _localAvatarFileVersion.asStateFlow()

    private val _themeMode = MutableStateFlow("dark")
    val themeMode: StateFlow<String> = _themeMode.asStateFlow()

    suspend fun bindUserAndLoadLocal(userId: String, isolateOtherUsers: Boolean = true) {
        if (isolateOtherUsers) {
            roomDb.isolateActiveUser(userId)
        }
        chatStore.bindToUser(userId)
        memoryManager.bindToUser(userId)

        val cachedProf = roomDb.accountDao().getProfile(userId)
        if (cachedProf != null) {
            _profile.value = fromEntity(cachedProf)
        } else {
            val session = authManager.getActiveSession()
            if (session != null && session.userId == userId) {
                val seeded = SwiftUserProfile(
                    userId = userId,
                    username = session.username.ifBlank { session.email.substringBefore("@") },
                    displayName = session.name,
                    email = session.email,
                    emailVerified = session.emailVerified
                )
                roomDb.accountDao().upsertProfile(toEntity(seeded))
                _profile.value = seeded
            }
        }

        val cachedPrefs = roomDb.accountDao().getPreferences(userId)
        if (cachedPrefs != null) {
            _themeMode.value = cachedPrefs.themeMode
            _privacy.value = SwiftPrivacySettings(
                profileVisibility = cachedPrefs.privacyProfileVisibility,
                showStats = cachedPrefs.privacyShowStats,
                showBio = cachedPrefs.privacyShowBio,
                chatHistoryCloudSync = cachedPrefs.privacyChatHistoryCloudSync,
                saveLongTermMemory = cachedPrefs.privacySaveMemory,
                allowDiagnostics = cachedPrefs.privacyAllowDiagnostics
            )
            _voicePrefs.value = SwiftVoicePreferences(
                provider = cachedPrefs.voiceProvider,
                voiceId = cachedPrefs.voiceId,
                voiceName = cachedPrefs.voiceName,
                gender = cachedPrefs.voiceGender,
                style = cachedPrefs.voiceStyle,
                speed = cachedPrefs.voiceSpeed,
                pitch = cachedPrefs.voicePitch,
                volume = cachedPrefs.voiceVolume,
                languageCode = cachedPrefs.voiceLanguage,
                accentLabel = cachedPrefs.voiceAccent,
                elevenLabsVoiceId = cachedPrefs.elevenLabsVoiceId
            )
        }

        val cachedStats = roomDb.accountDao().getStats(userId)
        _stats.value = if (cachedStats != null) fromEntity(cachedStats) else SwiftAccountStats()

        val cachedThreads = loadThreadsFromRoom(userId)
        val deletedThreads = loadDeletedThreadsFromRoom(userId)
        if (cachedThreads.isNotEmpty() || deletedThreads.isNotEmpty()) {
            chatStore.replaceThreadsFromSync(cachedThreads, deletedThreads)
        }

        val cachedMemories = roomDb.memoryDao().getMemoriesForUser(userId)
        if (cachedMemories.isNotEmpty()) {
            memoryManager.replaceAll(cachedMemories.map { fromMemoryEntity(it) })
        }

        refreshSyncSnapshot(userId)
    }

    fun clearInMemoryState() {
        memoryManager.bindToUser(null)
        _profile.value = null
        _privacy.value = SwiftPrivacySettings()
        _voicePrefs.value = SwiftVoicePreferences()
        _stats.value = SwiftAccountStats()
        _syncState.value = SyncStateSnapshot(status = CloudSyncStatus.WAITING_FOR_CONNECTION)
    }

    suspend fun refreshSyncSnapshot(userId: String, overrideStatus: CloudSyncStatus? = null, error: String? = null) {
        val pending = roomDb.syncQueueDao().getPendingCount(userId)
        val configured = authManager.isBackendConfigured()
        val online = isOnlineProvider()
        val computedStatus = overrideStatus ?: when {
            !configured -> CloudSyncStatus.NOT_CONFIGURED
            !online && pending > 0 -> CloudSyncStatus.OFFLINE_CHANGES_PENDING
            !online -> CloudSyncStatus.WAITING_FOR_CONNECTION
            pending > 0 -> CloudSyncStatus.OFFLINE_CHANGES_PENDING
            else -> CloudSyncStatus.SYNCED
        }
        _syncState.value = _syncState.value.copy(
            status = computedStatus,
            pendingCount = pending,
            errorMessage = error,
            activeUserId = userId
        )
    }

    suspend fun syncFullNow(userId: String): Result<Unit> {
        if (!authManager.isBackendConfigured()) {
            refreshSyncSnapshot(userId, CloudSyncStatus.NOT_CONFIGURED, "Supabase backend URL/key not configured.")
            return Result.failure(IllegalStateException("Supabase is not configured."))
        }
        if (!isOnlineProvider()) {
            val pending = roomDb.syncQueueDao().getPendingCount(userId)
            refreshSyncSnapshot(
                userId,
                if (pending > 0) CloudSyncStatus.OFFLINE_CHANGES_PENDING else CloudSyncStatus.WAITING_FOR_CONNECTION,
                "Device is offline."
            )
            return Result.failure(IllegalStateException("Waiting for internet connection."))
        }
        val token = authManager.ensureValidAccessToken()
        if (token == null) {
            refreshSyncSnapshot(userId, CloudSyncStatus.BACKUP_FAILED, "Authentication session expired.")
            return Result.failure(IllegalStateException("Session expired. Sign in again."))
        }

        _syncState.value = _syncState.value.copy(status = CloudSyncStatus.SYNCING, errorMessage = null, activeUserId = userId)

        // 1. Flush outbound offline queue first so local edits are not overwritten
        val queueError = flushPendingQueueLocked(userId, token)
        if (queueError != null) {
            refreshSyncSnapshot(userId, CloudSyncStatus.BACKUP_FAILED, queueError)
            return Result.failure(IllegalStateException(queueError))
        }

        val api = authManager.apiClient
        // 2. Pull profile
        when (val pRes = api.fetchProfile(token, userId)) {
            is ApiOutcome.Success -> pRes.data?.let { remoteProf ->
                roomDb.accountDao().upsertProfile(toEntity(remoteProf))
                _profile.value = remoteProf
                if (remoteProf.avatarType == "custom" && !remoteProf.avatarUrl.isNullOrBlank()) {
                    val dl = api.downloadAvatarBytes(token, remoteProf.avatarUrl)
                    if (dl is ApiOutcome.Success && dl.data.isNotEmpty()) {
                        SwiftAvatarManager.saveLocalAvatarBytes(context, userId, dl.data)
                        _localAvatarFileVersion.value = System.currentTimeMillis()
                    }
                }
            }
            is ApiOutcome.Failure -> {
                refreshSyncSnapshot(userId, CloudSyncStatus.BACKUP_FAILED, pRes.message)
                return Result.failure(IllegalStateException(pRes.message))
            }
        }

        // 3. Pull preferences
        when (val prefRes = api.fetchPreferences(token, userId)) {
            is ApiOutcome.Success -> prefRes.data?.let { (theme, priv, voice) ->
                _themeMode.value = theme
                _privacy.value = priv
                _voicePrefs.value = voice
                savePreferencesToRoom(userId, theme, false, priv, voice)
            }
            is ApiOutcome.Failure -> Unit
        }

        // 4. Pull stats
        when (val statsRes = api.fetchStats(token, userId)) {
            is ApiOutcome.Success -> statsRes.data?.let { remoteStats ->
                _stats.value = remoteStats
                roomDb.accountDao().upsertStats(toEntity(userId, remoteStats))
            }
            is ApiOutcome.Failure -> Unit
        }

        // 5. Pull cloud chat threads & messages if cloud chat sync enabled
        if (_privacy.value.chatHistoryCloudSync) {
            pullAndMergeChats(userId, token)
        }

        // 6. Pull long-term memories if memory persistence is enabled
        if (_privacy.value.saveLongTermMemory) {
            pullAndMergeMemories(userId, token)
        }

        val pendingLeft = roomDb.syncQueueDao().getPendingCount(userId)
        _syncState.value = SyncStateSnapshot(
            status = if (pendingLeft == 0) CloudSyncStatus.SYNCED else CloudSyncStatus.OFFLINE_CHANGES_PENDING,
            lastSyncedAt = System.currentTimeMillis(),
            pendingCount = pendingLeft,
            errorMessage = null,
            activeUserId = userId
        )
        return Result.success(Unit)
    }

    private suspend fun flushPendingQueueLocked(userId: String, token: String): String? {
        val pending = roomDb.syncQueueDao().getPendingForUser(userId)
        val api = authManager.apiClient
        for (item in pending) {
            val outcome: ApiOutcome<Any> = when (item.entityType) {
                "profile" -> {
                    val prof = roomDb.accountDao().getProfile(userId)?.let { fromEntity(it) }
                    if (prof != null) api.updateProfileCustomization(token, prof) else ApiOutcome.Success(Unit)
                }
                "preferences" -> {
                    api.upsertPreferences(token, userId, _themeMode.value, false, _privacy.value, _voicePrefs.value)
                }
                "stats" -> {
                    api.upsertStats(token, userId, _stats.value)
                }
                "thread" -> {
                    api.upsertTableRow(token, "conversations", "id", item.payloadJson)
                }
                "message" -> {
                    api.upsertTableRow(token, "messages", "id", item.payloadJson)
                }
                "memory" -> {
                    if (item.operation == "delete") {
                        api.deleteTableRow(token, "user_memories?id=eq.${item.entityId}")
                    } else {
                        api.upsertTableRow(token, "user_memories", "id", item.payloadJson)
                    }
                }
                else -> ApiOutcome.Success(Unit)
            }

            if (outcome is ApiOutcome.Success) {
                roomDb.syncQueueDao().deleteById(item.queueId)
            } else if (outcome is ApiOutcome.Failure) {
                roomDb.syncQueueDao().markRetryError(item.queueId, outcome.message)
                return outcome.message
            }
        }
        return null
    }

    private suspend fun pullAndMergeChats(userId: String, token: String) {
        val api = authManager.apiClient
        val convRes = api.fetchTableRows(token, "conversations?user_id=eq.$userId&order=updated_at.desc")
        val msgRes = api.fetchTableRows(token, "messages?user_id=eq.$userId&order=created_at.asc")
        if (convRes !is ApiOutcome.Success || msgRes !is ApiOutcome.Success) return

        val messagesByConv = mutableMapOf<String, MutableList<CachedMessageEntity>>()
        for (i in 0 until msgRes.data.length()) {
            val m = msgRes.data.optJSONObject(i) ?: continue
            val cid = m.optString("conversation_id", "").ifBlank { continue }
            val entity = CachedMessageEntity(
                id = m.optString("id"),
                threadId = cid,
                userId = userId,
                sender = m.optString("sender", "swift"),
                text = m.optString("content", ""),
                timestamp = SupabaseApiClient.parseIsoTimestamp(m.optString("created_at")) ?: System.currentTimeMillis(),
                sourceLabel = if (m.isNull("source_label")) null else m.optString("source_label"),
                isError = m.optBoolean("is_error", false),
                isLocalFallback = m.optBoolean("is_local_fallback", false),
                attachedFileName = if (m.isNull("attached_file_name")) null else m.optString("attached_file_name")
            )
            messagesByConv.getOrPut(cid) { mutableListOf() }.add(entity)
        }

        val threadsEntities = mutableListOf<CachedThreadEntity>()
        val msgEntities = mutableListOf<CachedMessageEntity>()
        for (i in 0 until convRes.data.length()) {
            val c = convRes.data.optJSONObject(i) ?: continue
            val tid = c.optString("id", "").ifBlank { continue }
            threadsEntities.add(
                CachedThreadEntity(
                    id = tid,
                    userId = userId,
                    title = c.optString("title", "New Chat"),
                    source = c.optString("source", "app"),
                    isDeleted = c.optBoolean("is_deleted", false),
                    createdAt = SupabaseApiClient.parseIsoTimestamp(c.optString("created_at")) ?: System.currentTimeMillis(),
                    updatedAt = SupabaseApiClient.parseIsoTimestamp(c.optString("updated_at")) ?: System.currentTimeMillis()
                )
            )
            msgEntities.addAll(messagesByConv[tid].orEmpty())
        }

        if (threadsEntities.isNotEmpty()) {
            roomDb.chatDao().upsertThreads(threadsEntities)
            if (msgEntities.isNotEmpty()) roomDb.chatDao().upsertMessages(msgEntities)
            val active = loadThreadsFromRoom(userId)
            val deleted = loadDeletedThreadsFromRoom(userId)
            chatStore.replaceThreadsFromSync(active, deleted)
        }
    }

    private suspend fun pullAndMergeMemories(userId: String, token: String) {
        val api = authManager.apiClient
        val memRes = api.fetchTableRows(token, "user_memories?user_id=eq.$userId&order=updated_at.desc")
        if (memRes !is ApiOutcome.Success) return
        val entities = mutableListOf<CachedMemoryEntity>()
        for (i in 0 until memRes.data.length()) {
            val obj = memRes.data.optJSONObject(i) ?: continue
            val id = obj.optString("id", "").ifBlank { continue }
            val createdMs = SupabaseApiClient.parseIsoTimestamp(obj.optString("created_at")) ?: System.currentTimeMillis()
            val updatedMs = SupabaseApiClient.parseIsoTimestamp(obj.optString("updated_at")) ?: createdMs
            entities.add(
                CachedMemoryEntity(
                    id = id,
                    userId = userId,
                    memoryKey = obj.optString("memory_key", "General"),
                    memoryValue = obj.optString("memory_value", ""),
                    category = obj.optString("category", "PREFERENCE"),
                    createdAt = createdMs,
                    updatedAt = updatedMs
                )
            )
        }
        if (entities.isNotEmpty()) {
            roomDb.memoryDao().upsertMemories(entities)
        }
        val merged = roomDb.memoryDao().getMemoriesForUser(userId).map { fromMemoryEntity(it) }
        if (merged.isNotEmpty()) {
            memoryManager.replaceAll(merged)
        }
    }

    // ------------------------------------------------------------------------
    // PART 3: USERNAME 30-DAY RULE + ATOMIC STATS RESET TO ZERO
    // ------------------------------------------------------------------------

    fun getUsernameChangeRemainingDays(profile: SwiftUserProfile): Int {
        val last = profile.lastUsernameChangeAt ?: return 0
        val remainingMs = (last + THIRTY_DAYS_MS) - System.currentTimeMillis()
        if (remainingMs <= 0L) return 0
        return ((remainingMs + TimeUnit.DAYS.toMillis(1) - 1) / TimeUnit.DAYS.toMillis(1)).toInt()
    }

    suspend fun changeUsernameWithStatsReset(newUsername: String): Result<Pair<SwiftUserProfile, SwiftAccountStats>> {
        val curr = _profile.value ?: return Result.failure(IllegalStateException("No active profile loaded."))
        val clean = newUsername.trim()
        authManager.validateUsername(clean)?.let { return Result.failure(IllegalArgumentException(it)) }
        if (clean.equals(curr.username, ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("Enter a different username than your current one."))
        }
        val remainingDays = getUsernameChangeRemainingDays(curr)
        if (remainingDays > 0) {
            return Result.failure(IllegalStateException("You can change your username again in $remainingDays day(s)."))
        }

        val token = authManager.ensureValidAccessToken()
            ?: return Result.failure(IllegalStateException("Changing your username requires an active online session."))

        return when (val res = authManager.apiClient.changeUsernameAndResetStats(token, clean)) {
            is ApiOutcome.Failure -> Result.failure(IllegalStateException(res.message))
            is ApiOutcome.Success -> {
                val (updatedProfile, resetStats) = res.data
                // Persist locally in Room immediately; chat history & memories remain untouched!
                roomDb.accountDao().upsertProfile(toEntity(updatedProfile))
                roomDb.accountDao().upsertStats(toEntity(updatedProfile.userId, resetStats))
                _profile.value = updatedProfile
                _stats.value = resetStats
                authManager.getCurrentSupabaseSession()?.let { s ->
                    authManager.persistSession(s, updatedProfile.username, updatedProfile.displayName)
                }
                Result.success(Pair(updatedProfile, resetStats))
            }
        }
    }

    // ------------------------------------------------------------------------
    // PART 4: PROFILE CUSTOMIZATION & AVATAR UPLOAD
    // ------------------------------------------------------------------------

    suspend fun updateProfileDetails(
        displayName: String,
        bio: String,
        builtinAvatarId: String,
        avatarType: String,
        avatarBgHex: String,
        avatarAccentHex: String,
        avatarDecoration: String,
        profileTheme: String
    ): Result<SwiftUserProfile> {
        val curr = _profile.value ?: return Result.failure(IllegalStateException("Profile not loaded."))
        val now = System.currentTimeMillis()
        val updated = curr.copy(
            displayName = displayName.trim().ifBlank { curr.username }.take(60),
            bio = bio.trim().take(300),
            builtinAvatarId = builtinAvatarId,
            avatarType = avatarType,
            avatarBgHex = avatarBgHex,
            avatarAccentHex = avatarAccentHex,
            avatarDecoration = avatarDecoration,
            profileTheme = profileTheme,
            updatedAt = now
        )
        roomDb.accountDao().upsertProfile(toEntity(updated))
        _profile.value = updated
        enqueueAndTrySync(curr.userId, "profile", curr.userId, "upsert", "{}")
        return Result.success(updated)
    }

    suspend fun uploadCustomAvatar(jpegBytes: ByteArray): Result<SwiftUserProfile> {
        val curr = _profile.value ?: return Result.failure(IllegalStateException("Profile not loaded."))
        SwiftAvatarManager.saveLocalAvatarBytes(context, curr.userId, jpegBytes)
        _localAvatarFileVersion.value = System.currentTimeMillis()

        val token = authManager.ensureValidAccessToken()
        var remotePath = "${curr.userId}/avatar.jpg"
        if (token != null && isOnlineProvider()) {
            when (val up = authManager.apiClient.uploadAvatarBytes(token, curr.userId, jpegBytes)) {
                is ApiOutcome.Success -> remotePath = up.data
                is ApiOutcome.Failure -> {
                    val offlineProf = curr.copy(avatarType = "custom", avatarUrl = remotePath, updatedAt = System.currentTimeMillis())
                    roomDb.accountDao().upsertProfile(toEntity(offlineProf))
                    _profile.value = offlineProf
                    enqueueAndTrySync(curr.userId, "profile", curr.userId, "upsert", "{}")
                    return Result.success(offlineProf)
                }
            }
        }
        val updated = curr.copy(
            avatarType = "custom",
            avatarUrl = remotePath,
            updatedAt = System.currentTimeMillis()
        )
        roomDb.accountDao().upsertProfile(toEntity(updated))
        _profile.value = updated
        enqueueAndTrySync(curr.userId, "profile", curr.userId, "upsert", "{}")
        return Result.success(updated)
    }

    suspend fun removeCustomAvatar(fallbackBuiltinId: String = "neural_core"): Result<SwiftUserProfile> {
        val curr = _profile.value ?: return Result.failure(IllegalStateException("Profile not loaded."))
        SwiftAvatarManager.deleteLocalAvatar(context, curr.userId)
        _localAvatarFileVersion.value = System.currentTimeMillis()
        val token = authManager.ensureValidAccessToken()
        val oldPath = curr.avatarUrl
        if (token != null && !oldPath.isNullOrBlank() && isOnlineProvider()) {
            authManager.apiClient.deleteAvatarObject(token, oldPath)
        }
        val updated = curr.copy(
            avatarType = "builtin",
            builtinAvatarId = fallbackBuiltinId,
            avatarUrl = null,
            updatedAt = System.currentTimeMillis()
        )
        roomDb.accountDao().upsertProfile(toEntity(updated))
        _profile.value = updated
        enqueueAndTrySync(curr.userId, "profile", curr.userId, "upsert", "{}")
        return Result.success(updated)
    }

    // ------------------------------------------------------------------------
    // PART 5 & 6: PRIVACY, VOICE PREFERENCES & REAL ACTIVITY STATS
    // ------------------------------------------------------------------------

    suspend fun savePrivacyAndVoicePreferences(
        privacy: SwiftPrivacySettings = _privacy.value,
        voice: SwiftVoicePreferences = _voicePrefs.value,
        themeMode: String = _themeMode.value,
        reducedMotion: Boolean = false
    ) {
        val userId = authManager.getCurrentSupabaseSession()?.userId ?: return
        _privacy.value = privacy
        _voicePrefs.value = voice
        _themeMode.value = themeMode
        savePreferencesToRoom(userId, themeMode, reducedMotion, privacy, voice)
        enqueueAndTrySync(userId, "preferences", userId, "upsert", "{}")
    }

    suspend fun recordCommandExecuted(commandsDelta: Long = 1L, messagesDelta: Long = 0L, newConversation: Boolean = false) {
        val userId = authManager.getCurrentSupabaseSession()?.userId ?: return
        val curr = _stats.value
        val next = curr.copy(
            commandsCount = curr.commandsCount + commandsDelta,
            messageCount = curr.messageCount + messagesDelta,
            conversationCount = curr.conversationCount + if (newConversation) 1L else 0L,
            activityCount = curr.activityCount + 1L,
            dailyCommands = curr.dailyCommands + commandsDelta,
            hoursSaved = curr.hoursSaved + (commandsDelta * 0.02)
        )
        _stats.value = next
        roomDb.accountDao().upsertStats(toEntity(userId, next))
        enqueueAndTrySync(userId, "stats", userId, "upsert", "{}")
    }

    // ------------------------------------------------------------------------
    // PART 9: CHAT THREAD & MESSAGE CLOUD SYNC
    // ------------------------------------------------------------------------

    suspend fun syncThread(thread: ChatThread, isDeleted: Boolean = false) {
        val userId = authManager.getCurrentSupabaseSession()?.userId ?: return
        roomDb.chatDao().upsertThread(
            CachedThreadEntity(
                id = thread.id,
                userId = userId,
                title = thread.title,
                source = thread.source,
                isDeleted = isDeleted,
                createdAt = thread.createdAt,
                updatedAt = thread.updatedAt
            )
        )
        if (!_privacy.value.chatHistoryCloudSync) return
        val payload = JSONObject().apply {
            put("id", thread.id)
            put("user_id", userId)
            put("title", thread.title)
            put("source", thread.source)
            put("is_deleted", isDeleted)
            put("created_at", SupabaseApiClient.formatIsoTimestamp(thread.createdAt))
            put("updated_at", SupabaseApiClient.formatIsoTimestamp(thread.updatedAt))
        }
        enqueueAndTrySync(userId, "thread", thread.id, "upsert", payload.toString())
    }

    suspend fun syncMessage(threadId: String, msg: ChatMessage) {
        val userId = authManager.getCurrentSupabaseSession()?.userId ?: return
        roomDb.chatDao().upsertMessage(
            CachedMessageEntity(
                id = msg.id,
                threadId = threadId,
                userId = userId,
                sender = msg.sender,
                text = msg.text,
                timestamp = msg.timestamp,
                sourceLabel = msg.sourceLabel,
                isError = msg.isError,
                isLocalFallback = msg.isLocalFallback,
                attachedFileName = msg.attachedFileName
            )
        )
        if (!_privacy.value.chatHistoryCloudSync) return
        val payload = JSONObject().apply {
            put("id", msg.id)
            put("conversation_id", threadId)
            put("user_id", userId)
            put("sender", if (msg.sender == "user") "user" else "swift")
            put("content", msg.text)
            if (msg.sourceLabel != null) put("source_label", msg.sourceLabel) else put("source_label", JSONObject.NULL)
            put("is_error", msg.isError)
            put("is_local_fallback", msg.isLocalFallback)
            if (msg.attachedFileName != null) put("attached_file_name", msg.attachedFileName) else put("attached_file_name", JSONObject.NULL)
            put("created_at", SupabaseApiClient.formatIsoTimestamp(msg.timestamp))
        }
        enqueueAndTrySync(userId, "message", msg.id, "upsert", payload.toString())
    }

    suspend fun syncMemory(record: MemoryRecord) {
        val userId = authManager.getCurrentSupabaseSession()?.userId ?: return
        val now = System.currentTimeMillis()
        roomDb.memoryDao().upsertMemory(
            CachedMemoryEntity(
                id = record.id,
                userId = userId,
                memoryKey = record.key,
                memoryValue = record.value,
                category = record.category,
                createdAt = record.createdAt,
                updatedAt = now
            )
        )
        val payload = JSONObject().apply {
            put("id", record.id)
            put("user_id", userId)
            put("memory_key", record.key)
            put("memory_value", record.value)
            put("category", record.category)
            put("created_at", SupabaseApiClient.formatIsoTimestamp(record.createdAt))
            put("updated_at", SupabaseApiClient.formatIsoTimestamp(now))
        }
        enqueueAndTrySync(userId, "memory", record.id, "upsert", payload.toString())
    }

    suspend fun deleteMemory(memoryId: String) {
        val userId = authManager.getCurrentSupabaseSession()?.userId ?: return
        roomDb.memoryDao().deleteMemoryById(userId, memoryId)
        enqueueAndTrySync(userId, "memory", memoryId, "delete", "{}")
    }

    suspend fun clearAllMemories() {
        val userId = authManager.getCurrentSupabaseSession()?.userId ?: return
        val existingIds = roomDb.memoryDao().getMemoriesForUser(userId).map { it.id }
        roomDb.memoryDao().deleteAllMemoriesForUser(userId)
        existingIds.forEach { id ->
            roomDb.syncQueueDao().enqueue(
                SyncQueueEntity(
                    userId = userId,
                    entityType = "memory",
                    entityId = id,
                    operation = "delete",
                    payloadJson = "{}"
                )
            )
        }
        if (existingIds.isNotEmpty() && authManager.isBackendConfigured() && isOnlineProvider()) {
            val token = authManager.ensureValidAccessToken()
            if (token != null) {
                val err = flushPendingQueueLocked(userId, token)
                refreshSyncSnapshot(userId, if (err == null) CloudSyncStatus.SYNCED else CloudSyncStatus.BACKUP_FAILED, err)
                return
            }
        }
        refreshSyncSnapshot(userId)
    }

    private fun fromMemoryEntity(e: CachedMemoryEntity): MemoryRecord = MemoryRecord(
        id = e.id,
        key = e.memoryKey,
        value = e.memoryValue,
        category = e.category,
        createdAt = e.createdAt
    )

    suspend fun exportUserDataJson(userId: String): String {
        val prof = roomDb.accountDao().getProfile(userId)
        val stats = roomDb.accountDao().getStats(userId)
        val threads = loadThreadsFromRoom(userId)
        val memories = roomDb.memoryDao().getMemoriesForUser(userId)
        return JSONObject().apply {
            put("exportedAt", SupabaseApiClient.formatIsoTimestamp(System.currentTimeMillis()))
            put("userId", userId)
            put("username", prof?.username ?: "")
            put("displayName", prof?.displayName ?: "")
            put("email", prof?.email ?: "")
            put("bio", prof?.bio ?: "")
            put("stats", JSONObject().apply {
                put("commandsCount", stats?.commandsCount ?: 0L)
                put("conversationCount", stats?.conversationCount ?: 0L)
                put("messageCount", stats?.messageCount ?: 0L)
                put("daysActive", stats?.daysActive ?: 0L)
            })
            put("threadsCount", threads.size)
            put("memoriesCount", memories.size)
        }.toString(2)
    }

    private suspend fun enqueueAndTrySync(
        userId: String,
        entityType: String,
        entityId: String,
        operation: String,
        payloadJson: String
    ) {
        roomDb.syncQueueDao().enqueue(
            SyncQueueEntity(
                userId = userId,
                entityType = entityType,
                entityId = entityId,
                operation = operation,
                payloadJson = payloadJson
            )
        )
        if (authManager.isBackendConfigured() && isOnlineProvider()) {
            val token = authManager.ensureValidAccessToken()
            if (token != null) {
                val err = flushPendingQueueLocked(userId, token)
                refreshSyncSnapshot(userId, if (err == null) CloudSyncStatus.SYNCED else CloudSyncStatus.BACKUP_FAILED, err)
                if (err == null) {
                    _syncState.value = _syncState.value.copy(lastSyncedAt = System.currentTimeMillis())
                }
                return
            }
        }
        refreshSyncSnapshot(userId)
    }

    private suspend fun savePreferencesToRoom(
        userId: String,
        theme: String,
        reducedMotion: Boolean,
        privacy: SwiftPrivacySettings,
        voice: SwiftVoicePreferences
    ) {
        roomDb.accountDao().upsertPreferences(
            CachedPreferencesEntity(
                userId = userId,
                themeMode = theme,
                reducedMotion = reducedMotion,
                privacyProfileVisibility = privacy.profileVisibility,
                privacyShowStats = privacy.showStats,
                privacyShowBio = privacy.showBio,
                privacyChatHistoryCloudSync = privacy.chatHistoryCloudSync,
                privacySaveMemory = privacy.saveLongTermMemory,
                privacyAllowDiagnostics = privacy.allowDiagnostics,
                voiceProvider = voice.provider,
                voiceId = voice.voiceId,
                voiceName = voice.voiceName,
                voiceGender = voice.gender,
                voiceStyle = voice.style,
                voiceSpeed = voice.speed,
                voicePitch = voice.pitch,
                voiceVolume = voice.volume,
                voiceLanguage = voice.languageCode,
                voiceAccent = voice.accentLabel,
                elevenLabsVoiceId = voice.elevenLabsVoiceId,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    private suspend fun loadThreadsFromRoom(userId: String): List<ChatThread> {
        val threadEntities = roomDb.chatDao().getThreadsForUser(userId)
        return mapThreadEntities(userId, threadEntities)
    }

    private suspend fun loadDeletedThreadsFromRoom(userId: String): List<ChatThread> {
        val threadEntities = roomDb.chatDao().getDeletedThreadsForUser(userId)
        return mapThreadEntities(userId, threadEntities)
    }

    private suspend fun mapThreadEntities(userId: String, threadEntities: List<CachedThreadEntity>): List<ChatThread> {
        val msgsByThread = roomDb.chatDao().getAllMessagesForUser(userId).groupBy { it.threadId }
        return threadEntities.map { t ->
            val msgs = msgsByThread[t.id].orEmpty().map { m ->
                ChatMessage(
                    id = m.id,
                    sender = m.sender,
                    text = m.text,
                    timestamp = m.timestamp,
                    sourceLabel = m.sourceLabel,
                    isError = m.isError,
                    isLocalFallback = m.isLocalFallback,
                    attachedFileName = m.attachedFileName
                )
            }
            ChatThread(
                id = t.id,
                title = t.title,
                messages = if (msgs.isEmpty()) listOf(SwiftChatHistoryStore.defaultWelcomeMessage()) else msgs,
                createdAt = t.createdAt,
                updatedAt = t.updatedAt,
                source = t.source
            )
        }
    }

    private fun toEntity(p: SwiftUserProfile): CachedProfileEntity = CachedProfileEntity(
        userId = p.userId,
        username = p.username,
        displayName = p.displayName,
        email = p.email,
        emailVerified = p.emailVerified,
        bio = p.bio,
        avatarType = p.avatarType,
        builtinAvatarId = p.builtinAvatarId,
        avatarUrl = p.avatarUrl,
        avatarBgHex = p.avatarBgHex,
        avatarAccentHex = p.avatarAccentHex,
        avatarDecoration = p.avatarDecoration,
        profileTheme = p.profileTheme,
        lastUsernameChangeAt = p.lastUsernameChangeAt,
        createdAt = p.createdAt,
        updatedAt = p.updatedAt
    )

    private fun fromEntity(e: CachedProfileEntity): SwiftUserProfile = SwiftUserProfile(
        userId = e.userId,
        username = e.username,
        displayName = e.displayName,
        email = e.email,
        emailVerified = e.emailVerified,
        bio = e.bio,
        avatarType = e.avatarType,
        builtinAvatarId = e.builtinAvatarId,
        avatarUrl = e.avatarUrl,
        avatarBgHex = e.avatarBgHex,
        avatarAccentHex = e.avatarAccentHex,
        avatarDecoration = e.avatarDecoration,
        profileTheme = e.profileTheme,
        lastUsernameChangeAt = e.lastUsernameChangeAt,
        createdAt = e.createdAt,
        updatedAt = e.updatedAt
    )

    private fun toEntity(userId: String, s: SwiftAccountStats): CachedStatsEntity = CachedStatsEntity(
        userId = userId,
        commandsCount = s.commandsCount,
        conversationCount = s.conversationCount,
        messageCount = s.messageCount,
        activityCount = s.activityCount,
        daysActive = s.daysActive,
        hoursSaved = s.hoursSaved,
        dailyCommands = s.dailyCommands,
        statsResetAt = s.statsResetAt,
        updatedAt = System.currentTimeMillis()
    )

    private fun fromEntity(e: CachedStatsEntity): SwiftAccountStats = SwiftAccountStats(
        commandsCount = e.commandsCount,
        conversationCount = e.conversationCount,
        messageCount = e.messageCount,
        activityCount = e.activityCount,
        daysActive = e.daysActive,
        hoursSaved = e.hoursSaved,
        dailyCommands = e.dailyCommands,
        statsResetAt = e.statsResetAt
    )
}

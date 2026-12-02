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
import com.example.util.OkHttpSwiftTransport
import com.example.util.OperationType
import com.example.util.SwiftNetworkMonitor
import com.example.util.handleFirestoreError
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import java.util.Date
import java.util.concurrent.TimeUnit

private class DuplicateUsernameException(val username: String) : Exception("Username @$username is already taken.")

/**
 * Coordinates offline-first Room persistence with Cloud Firestore sync.
 * Strictly auth-gated, preserves cross-user isolation, tracks pending offline queue items,
 * and ensures atomic username changes with 30-day cooldown + stats reset.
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
        private val _globalSyncState = MutableStateFlow(SyncStateSnapshot())
        val activeSyncState: StateFlow<SyncStateSnapshot> = _globalSyncState.asStateFlow()
    }

    private val firestore: FirebaseFirestore
        get() = authManager.firestore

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

    private fun setSyncState(snapshot: SyncStateSnapshot) {
        _syncState.value = snapshot
        _globalSyncState.value = snapshot
    }

    private val _localAvatarFileVersion = MutableStateFlow(0L)
    val localAvatarFileVersion: StateFlow<Long> = _localAvatarFileVersion.asStateFlow()

    private val _themeMode = MutableStateFlow("dark")
    val themeMode: StateFlow<String> = _themeMode.asStateFlow()

    private fun activeUidOrNull(): String? = authManager.getActiveSession()?.userId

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
            val loadedVoice = SwiftVoicePreferences(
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
            _voicePrefs.value = loadedVoice
            com.example.util.SwiftVoicePrefsStore.save(context, loadedVoice)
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
        setSyncState(SyncStateSnapshot(status = CloudSyncStatus.WAITING_FOR_CONNECTION))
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
        setSyncState(
            _syncState.value.copy(
                status = computedStatus,
                pendingCount = pending,
                errorMessage = error,
                activeUserId = userId
            )
        )
    }

    suspend fun syncFullNow(userId: String): Result<Unit> {
        if (!authManager.isBackendConfigured()) {
            refreshSyncSnapshot(userId, CloudSyncStatus.NOT_CONFIGURED, "Firebase configuration missing.")
            return Result.failure(IllegalStateException("Firebase is not configured."))
        }
        val currentSession = authManager.getActiveSession()
        if (currentSession == null || currentSession.userId != userId) {
            refreshSyncSnapshot(userId, CloudSyncStatus.BACKUP_FAILED, "Sign in with Google to sync.")
            return Result.failure(IllegalStateException("Authentication required."))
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

        setSyncState(_syncState.value.copy(status = CloudSyncStatus.SYNCING, errorMessage = null, activeUserId = userId))

        // 1. Flush outbound offline queue first so local edits are not overwritten
        val queueError = flushPendingQueueLocked(userId)
        if (queueError != null) {
            refreshSyncSnapshot(userId, CloudSyncStatus.OFFLINE_CHANGES_PENDING, queueError)
            return Result.failure(IllegalStateException(queueError))
        }

        // 2. Pull user root document (profile, preferences, stats, avatar thumbnail)
        val userRef = firestore.collection("users").document(userId)
        try {
            val userSnap = userRef.get().await()
            if (userSnap.exists()) {
                val remoteProf = authManager.snapshotToSwiftProfile(userSnap, authManager.firebaseAuth.currentUser)
                roomDb.accountDao().upsertProfile(toEntity(remoteProf))
                _profile.value = remoteProf
                authManager.cacheProfileIdentity(remoteProf.username, remoteProf.displayName)

                val thumbB64 = userSnap.getString("avatarDataBase64")
                if (remoteProf.avatarType == "custom" && !thumbB64.isNullOrBlank()) {
                    val localFile = SwiftAvatarManager.getLocalAvatarFile(context, userId)
                    if (!localFile.exists()) {
                        SwiftAvatarManager.decodeBase64Bytes(thumbB64)?.let { bytes ->
                            SwiftAvatarManager.saveLocalAvatarBytes(context, userId, bytes)
                            _localAvatarFileVersion.value = System.currentTimeMillis()
                        }
                    }
                }

                val remoteFloatingJson = userSnap.getString("floatingConfigJson")
                val remoteFloatingIconB64 = userSnap.getString("floatingIconBase64")
                if (!remoteFloatingIconB64.isNullOrBlank()) {
                    com.example.system.SwiftFloatingPreferences.restoreCustomIconFromBase64IfMissing(
                        context,
                        remoteFloatingIconB64
                    )
                }
                if (!remoteFloatingJson.isNullOrBlank()) {
                    var parsedFloating = com.example.system.SwiftFloatingPreferences.fromJsonString(remoteFloatingJson)
                    if (parsedFloating.iconMode == "CUSTOM_IMAGE") {
                        val iconFile = com.example.system.SwiftFloatingPreferences.getCustomIconFile(context)
                        if (iconFile.exists()) {
                            parsedFloating = parsedFloating.copy(customImageUri = iconFile.absolutePath)
                        }
                    }
                    com.example.system.SwiftFloatingPreferences.saveSettings(context, parsedFloating)
                }

                val theme = userSnap.getString("theme") ?: "dark"
                val reduced = userSnap.getBoolean("reducedMotion") ?: false
                val priv = SwiftPrivacySettings(
                    profileVisibility = userSnap.getString("privacyProfileVisibility") ?: "private",
                    showStats = userSnap.getBoolean("privacyShowStats") ?: true,
                    showBio = userSnap.getBoolean("privacyShowBio") ?: true,
                    chatHistoryCloudSync = userSnap.getBoolean("privacyChatHistoryCloudSync") ?: true,
                    saveLongTermMemory = userSnap.getBoolean("privacySaveMemory") ?: true,
                    allowDiagnostics = userSnap.getBoolean("privacyAllowDiagnostics") ?: false
                )
                val voice = SwiftVoicePreferences(
                    provider = userSnap.getString("voiceProvider") ?: "android_tts",
                    voiceId = userSnap.getString("voiceId") ?: "default_male",
                    voiceName = userSnap.getString("voiceName") ?: "Deep Masculine Default",
                    gender = userSnap.getString("voiceGender") ?: "male",
                    style = userSnap.getString("voiceStyle") ?: "Natural",
                    speed = (userSnap.getDouble("voiceSpeed") ?: 1.0).toFloat(),
                    pitch = (userSnap.getDouble("voicePitch") ?: 0.58).toFloat(),
                    volume = (userSnap.getDouble("voiceVolume") ?: 1.0).toFloat(),
                    languageCode = userSnap.getString("voiceLanguage") ?: "en-US",
                    accentLabel = userSnap.getString("voiceAccent") ?: "US English",
                    elevenLabsVoiceId = userSnap.getString("elevenLabsVoiceId") ?: "pNInz6obpgDQGcFmaJgB"
                )
                _themeMode.value = theme
                _privacy.value = priv
                _voicePrefs.value = voice
                com.example.util.SwiftVoicePrefsStore.save(context, voice)
                savePreferencesToRoom(userId, theme, reduced, priv, voice)

                val remoteStats = SwiftAccountStats(
                    commandsCount = userSnap.getLong("commandsCount") ?: 0L,
                    conversationCount = userSnap.getLong("conversationCount") ?: 0L,
                    messageCount = userSnap.getLong("messageCount") ?: 0L,
                    activityCount = userSnap.getLong("activityCount") ?: 0L,
                    daysActive = userSnap.getLong("daysActive") ?: 0L,
                    hoursSaved = userSnap.getDouble("hoursSaved") ?: 0.0,
                    dailyCommands = userSnap.getLong("dailyCommands") ?: 0L,
                    statsResetAt = (userSnap.get("statsResetAt") as? Timestamp)?.toDate()?.time
                )
                _stats.value = remoteStats
                roomDb.accountDao().upsertStats(toEntity(userId, remoteStats))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, userRef.path)
            refreshSyncSnapshot(userId, CloudSyncStatus.BACKUP_FAILED, e.message ?: "Firestore pull failed")
            return Result.failure(e)
        }

        // 3. Pull cloud chat threads & messages if cloud chat sync enabled
        if (_privacy.value.chatHistoryCloudSync) {
            pullAndMergeChats(userId)
        }

        // 4. Pull long-term memories if memory persistence is enabled
        if (_privacy.value.saveLongTermMemory) {
            pullAndMergeMemories(userId)
        }

        val pendingLeft = roomDb.syncQueueDao().getPendingCount(userId)
        setSyncState(
            SyncStateSnapshot(
                status = if (pendingLeft == 0) CloudSyncStatus.SYNCED else CloudSyncStatus.OFFLINE_CHANGES_PENDING,
                lastSyncedAt = System.currentTimeMillis(),
                pendingCount = pendingLeft,
                errorMessage = null,
                activeUserId = userId
            )
        )
        return Result.success(Unit)
    }

    private suspend fun flushPendingQueueLocked(userId: String): String? {
        val pending = roomDb.syncQueueDao().getPendingForUser(userId)
        val userRef = firestore.collection("users").document(userId)
        for (item in pending) {
            try {
                when (item.entityType) {
                    "profile" -> {
                        val prof = roomDb.accountDao().getProfile(userId)?.let { fromEntity(it) }
                        if (prof != null) {
                            val map = mutableMapOf<String, Any?>(
                                "userId" to userId,
                                "name" to prof.displayName.ifBlank { prof.username.ifBlank { "SWIFT User" } },
                                "displayName" to prof.displayName.ifBlank { prof.username.ifBlank { "SWIFT User" } },
                                "username" to prof.username,
                                "email" to prof.email,
                                "bio" to prof.bio,
                                "avatarType" to prof.avatarType,
                                "builtinAvatarId" to prof.builtinAvatarId,
                                "avatarBgHex" to prof.avatarBgHex,
                                "avatarAccentHex" to prof.avatarAccentHex,
                                "avatarColor" to prof.avatarAccentHex,
                                "avatarDecoration" to prof.avatarDecoration,
                                "profileTheme" to prof.profileTheme,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                            val obj = runCatching { JSONObject(item.payloadJson) }.getOrNull()
                            if (obj != null && obj.has("avatarDataBase64")) {
                                map["avatarDataBase64"] = obj.optString("avatarDataBase64")
                            }
                            userRef.set(map.filterValues { it != null }, SetOptions.merge()).await()
                        }
                    }
                    "preferences" -> {
                        val priv = _privacy.value
                        val voice = _voicePrefs.value
                        val map = mapOf(
                            "theme" to _themeMode.value,
                            "voiceProvider" to voice.provider,
                            "voiceId" to voice.voiceId,
                            "voiceName" to voice.voiceName,
                            "voiceGender" to voice.gender,
                            "voiceStyle" to voice.style,
                            "voiceSpeed" to voice.speed.toDouble(),
                            "voicePitch" to voice.pitch.toDouble(),
                            "voiceVolume" to voice.volume.toDouble(),
                            "voiceLanguage" to voice.languageCode,
                            "voiceAccent" to voice.accentLabel,
                            "elevenLabsVoiceId" to voice.elevenLabsVoiceId,
                            "privacyProfileVisibility" to priv.profileVisibility,
                            "privacyShowStats" to priv.showStats,
                            "privacyShowBio" to priv.showBio,
                            "privacyChatHistoryCloudSync" to priv.chatHistoryCloudSync,
                            "privacySaveMemory" to priv.saveLongTermMemory,
                            "privacyAllowDiagnostics" to priv.allowDiagnostics,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                        userRef.set(map, SetOptions.merge()).await()
                    }
                    "floating" -> {
                        val obj = runCatching { JSONObject(item.payloadJson) }.getOrNull()
                        if (obj != null) {
                            val map = mutableMapOf<String, Any?>(
                                "floatingConfigJson" to obj.optString("floatingConfigJson").takeIf { it.isNotBlank() },
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                            if (obj.has("floatingIconBase64")) {
                                map["floatingIconBase64"] = obj.optString("floatingIconBase64")
                            }
                            userRef.set(map.filterValues { it != null }, SetOptions.merge()).await()
                        }
                    }
                    "stats" -> {
                        val s = _stats.value
                        val map = mapOf(
                            "commandsCount" to s.commandsCount,
                            "conversationCount" to s.conversationCount,
                            "messageCount" to s.messageCount,
                            "activityCount" to s.activityCount,
                            "daysActive" to s.daysActive,
                            "hoursSaved" to s.hoursSaved,
                            "dailyCommands" to s.dailyCommands,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                        userRef.set(map, SetOptions.merge()).await()
                    }
                    "thread" -> {
                        val obj = JSONObject(item.payloadJson)
                        val docRef = userRef.collection("conversations").document(item.entityId)
                        val map = mutableMapOf<String, Any?>(
                            "userId" to userId,
                            "title" to obj.optString("title", "New Chat"),
                            "source" to obj.optString("source", "app"),
                            "isDeleted" to obj.optBoolean("isDeleted", false),
                            "archived" to obj.optBoolean("archived", false),
                            "pinned" to obj.optBoolean("pinned", false),
                            "createdAt" to safeBoundTimestamp(obj.optLong("createdAt", System.currentTimeMillis())),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                        obj.optString("parentThreadId").takeIf { it.isNotBlank() && !obj.isNull("parentThreadId") }
                            ?.let { map["parentThreadId"] = it }
                        obj.optString("branchAnchorMessageId").takeIf { it.isNotBlank() && !obj.isNull("branchAnchorMessageId") }
                            ?.let { map["branchAnchorMessageId"] = it }
                        docRef.set(map.filterValues { it != null }).await()
                    }
                    "message" -> {
                        val obj = JSONObject(item.payloadJson)
                        val docRef = userRef.collection("messages").document(item.entityId)
                        val map = mutableMapOf<String, Any?>(
                            "userId" to userId,
                            "threadId" to obj.optString("threadId"),
                            "sender" to obj.optString("sender", "swift"),
                            "text" to obj.optString("text", ""),
                            "sourceLabel" to obj.optString("sourceLabel").takeIf { it.isNotBlank() && !obj.isNull("sourceLabel") },
                            "isError" to obj.optBoolean("isError", false),
                            "isLocalFallback" to obj.optBoolean("isLocalFallback", false),
                            "attachedFileName" to obj.optString("attachedFileName").takeIf { it.isNotBlank() && !obj.isNull("attachedFileName") },
                            "feedback" to obj.optString("feedback").takeIf { it.isNotBlank() && !obj.isNull("feedback") },
                            "sourcesJson" to obj.optString("sourcesJson").takeIf { it.isNotBlank() && !obj.isNull("sourcesJson") },
                            "createdAt" to safeBoundTimestamp(obj.optLong("createdAt", System.currentTimeMillis()))
                        )
                        if (obj.has("editedAt") && !obj.isNull("editedAt")) {
                            map["editedAtMs"] = obj.optLong("editedAt")
                        }
                        docRef.set(map.filterValues { it != null }).await()
                    }
                    "memory" -> {
                        val docRef = userRef.collection("memories").document(item.entityId)
                        if (item.operation == "delete") {
                            docRef.delete().await()
                        } else {
                            val obj = JSONObject(item.payloadJson)
                            val map = mapOf(
                                "userId" to userId,
                                "memoryKey" to obj.optString("memoryKey", "General"),
                                "memoryValue" to obj.optString("memoryValue", ""),
                                "category" to obj.optString("category", "PREFERENCE"),
                                "createdAt" to safeBoundTimestamp(obj.optLong("createdAt", System.currentTimeMillis())),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                            docRef.set(map).await()
                        }
                    }
                }
                roomDb.syncQueueDao().deleteById(item.queueId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleFirestoreError(e, OperationType.WRITE, "users/$userId/${item.entityType}/${item.entityId}")
                roomDb.syncQueueDao().markRetryError(item.queueId, e.message)
                return e.message ?: "Firestore sync error"
            }
        }
        return null
    }

    private fun safeBoundTimestamp(epochMs: Long): Timestamp {
        val clamped = minOf(epochMs, System.currentTimeMillis() - 1000L)
        return Timestamp(Date(clamped))
    }

    private suspend fun pullAndMergeChats(userId: String) {
        val userRef = firestore.collection("users").document(userId)
        try {
            val convSnap = userRef.collection("conversations")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .get().await()
            val msgSnap = userRef.collection("messages")
                .orderBy("createdAt", Query.Direction.ASCENDING)
                .get().await()

            val messagesByConv = mutableMapOf<String, MutableList<CachedMessageEntity>>()
            for (doc in msgSnap.documents) {
                val cid = doc.getString("threadId").orEmpty().ifBlank { continue }
                val entity = CachedMessageEntity(
                    id = doc.id,
                    threadId = cid,
                    userId = userId,
                    sender = doc.getString("sender") ?: "swift",
                    text = doc.getString("text") ?: "",
                    timestamp = (doc.get("createdAt") as? Timestamp)?.toDate()?.time ?: System.currentTimeMillis(),
                    sourceLabel = doc.getString("sourceLabel"),
                    isError = doc.getBoolean("isError") ?: false,
                    isLocalFallback = doc.getBoolean("isLocalFallback") ?: false,
                    attachedFileName = doc.getString("attachedFileName"),
                    editedAt = doc.getLong("editedAtMs"),
                    feedback = doc.getString("feedback"),
                    sourcesJson = doc.getString("sourcesJson")
                )
                messagesByConv.getOrPut(cid) { mutableListOf() }.add(entity)
            }

            val threadsEntities = mutableListOf<CachedThreadEntity>()
            val msgEntities = mutableListOf<CachedMessageEntity>()
            for (doc in convSnap.documents) {
                val tid = doc.id
                threadsEntities.add(
                    CachedThreadEntity(
                        id = tid,
                        userId = userId,
                        title = doc.getString("title") ?: "New Chat",
                        source = doc.getString("source") ?: "app",
                        isDeleted = doc.getBoolean("isDeleted") ?: false,
                        createdAt = (doc.get("createdAt") as? Timestamp)?.toDate()?.time ?: System.currentTimeMillis(),
                        updatedAt = (doc.get("updatedAt") as? Timestamp)?.toDate()?.time ?: System.currentTimeMillis(),
                        parentThreadId = doc.getString("parentThreadId"),
                        branchAnchorMessageId = doc.getString("branchAnchorMessageId"),
                        archived = doc.getBoolean("archived") ?: false,
                        pinned = doc.getBoolean("pinned") ?: false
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
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, "users/$userId/conversations")
        }
    }

    private suspend fun pullAndMergeMemories(userId: String) {
        val colRef = firestore.collection("users").document(userId).collection("memories")
        try {
            val snap = colRef.orderBy("updatedAt", Query.Direction.DESCENDING).get().await()
            val entities = snap.documents.map { doc ->
                val createdMs = (doc.get("createdAt") as? Timestamp)?.toDate()?.time ?: System.currentTimeMillis()
                val updatedMs = (doc.get("updatedAt") as? Timestamp)?.toDate()?.time ?: createdMs
                CachedMemoryEntity(
                    id = doc.id,
                    userId = userId,
                    memoryKey = doc.getString("memoryKey") ?: "General",
                    memoryValue = doc.getString("memoryValue") ?: "",
                    category = doc.getString("category") ?: "PREFERENCE",
                    createdAt = createdMs,
                    updatedAt = updatedMs
                )
            }
            if (entities.isNotEmpty()) {
                roomDb.memoryDao().upsertMemories(entities)
            }
            val merged = roomDb.memoryDao().getMemoriesForUser(userId).map { fromMemoryEntity(it) }
            if (merged.isNotEmpty()) {
                memoryManager.replaceAll(merged)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, colRef.path)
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
        val uid = activeUidOrNull() ?: return Result.failure(IllegalStateException("Sign in with Google to change your username."))
        if (curr.userId != uid) return Result.failure(IllegalStateException("Profile ownership mismatch."))
        val clean = newUsername.trim()
        authManager.validateUsername(clean)?.let { return Result.failure(IllegalArgumentException(it)) }
        if (clean.equals(curr.username, ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("Enter a different username than your current one."))
        }
        val remainingDays = getUsernameChangeRemainingDays(curr)
        if (remainingDays > 0) {
            return Result.failure(IllegalStateException("You can change your username again in $remainingDays day(s)."))
        }
        if (!isOnlineProvider()) {
            return Result.failure(IllegalStateException("Changing your username requires an active internet connection."))
        }

        val oldLower = curr.username.trim().lowercase()
        val newLower = clean.lowercase()
        val newClaimRef = firestore.collection("usernames").document(newLower)
        val oldClaimRef = if (oldLower.isNotBlank()) firestore.collection("usernames").document(oldLower) else null
        val userDocRef = firestore.collection("users").document(uid)

        return try {
            firestore.runTransaction { tx ->
                val newClaimSnap = tx.get(newClaimRef)
                if (newClaimSnap.exists() && newClaimSnap.getString("userId") != uid) {
                    throw DuplicateUsernameException(clean)
                }
                if (oldClaimRef != null && oldLower != newLower) {
                    val oldSnap = tx.get(oldClaimRef)
                    if (oldSnap.exists() && oldSnap.getString("userId") == uid) {
                        tx.delete(oldClaimRef)
                    }
                }
                tx.set(
                    newClaimRef,
                    mapOf(
                        "userId" to uid,
                        "username" to clean,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                )
                tx.update(
                    userDocRef,
                    mapOf(
                        "username" to clean,
                        "lastUsernameChangeAt" to FieldValue.serverTimestamp(),
                        "statsResetAt" to FieldValue.serverTimestamp(),
                        "commandsCount" to 0L,
                        "conversationCount" to 0L,
                        "messageCount" to 0L,
                        "activityCount" to 0L,
                        "daysActive" to 0L,
                        "hoursSaved" to 0.0,
                        "dailyCommands" to 0L,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }.await()

            val now = System.currentTimeMillis()
            val updatedProfile = curr.copy(
                username = clean,
                lastUsernameChangeAt = now,
                updatedAt = now
            )
            val resetStats = SwiftAccountStats(statsResetAt = now)

            // Persist locally in Room immediately; chat history & memories remain untouched!
            roomDb.accountDao().upsertProfile(toEntity(updatedProfile))
            roomDb.accountDao().upsertStats(toEntity(uid, resetStats))
            _profile.value = updatedProfile
            _stats.value = resetStats
            authManager.cacheProfileIdentity(updatedProfile.username, updatedProfile.displayName)
            Result.success(Pair(updatedProfile, resetStats))
        } catch (e: CancellationException) {
            throw e
        } catch (e: DuplicateUsernameException) {
            Result.failure(e)
        } catch (e: FirebaseFirestoreException) {
            handleFirestoreError(e, OperationType.UPDATE, userDocRef.path)
            Result.failure(IllegalStateException("Could not update username: ${e.message ?: e.code.name}"))
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, userDocRef.path)
            Result.failure(e)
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
        authManager.cacheProfileIdentity(updated.username, updated.displayName)
        enqueueAndTrySync(curr.userId, "profile", curr.userId, "upsert", "{}")
        return Result.success(updated)
    }

    suspend fun uploadCustomAvatar(jpegBytes: ByteArray): Result<SwiftUserProfile> {
        val curr = _profile.value ?: return Result.failure(IllegalStateException("Profile not loaded."))
        SwiftAvatarManager.saveLocalAvatarBytes(context, curr.userId, jpegBytes)
        _localAvatarFileVersion.value = System.currentTimeMillis()

        val thumbB64 = SwiftAvatarManager.encodeThumbnailBase64(jpegBytes)
        val updated = curr.copy(
            avatarType = "custom",
            avatarUrl = "local_synced",
            updatedAt = System.currentTimeMillis()
        )
        roomDb.accountDao().upsertProfile(toEntity(updated))
        _profile.value = updated
        val payload = JSONObject().apply {
            if (thumbB64 != null) put("avatarDataBase64", thumbB64)
        }.toString()
        enqueueAndTrySync(curr.userId, "profile", curr.userId, "upsert", payload)
        return Result.success(updated)
    }

    suspend fun removeCustomAvatar(fallbackBuiltinId: String = "neural_core"): Result<SwiftUserProfile> {
        val curr = _profile.value ?: return Result.failure(IllegalStateException("Profile not loaded."))
        SwiftAvatarManager.deleteLocalAvatar(context, curr.userId)
        _localAvatarFileVersion.value = System.currentTimeMillis()
        val updated = curr.copy(
            avatarType = "builtin",
            builtinAvatarId = fallbackBuiltinId,
            avatarUrl = null,
            updatedAt = System.currentTimeMillis()
        )
        roomDb.accountDao().upsertProfile(toEntity(updated))
        _profile.value = updated
        val payload = JSONObject().apply { put("avatarDataBase64", "") }.toString()
        enqueueAndTrySync(curr.userId, "profile", curr.userId, "upsert", payload)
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
        val savedVoice = com.example.util.SwiftVoicePrefsStore.save(context, voice)
        val userId = activeUidOrNull() ?: return
        _privacy.value = privacy
        _voicePrefs.value = savedVoice
        _themeMode.value = themeMode
        savePreferencesToRoom(userId, themeMode, reducedMotion, privacy, savedVoice)
        enqueueAndTrySync(userId, "preferences", userId, "upsert", "{}")
    }

    suspend fun syncFloatingCustomization(
        settings: com.example.system.FloatingCustomizationSettings,
        iconBase64: String? = null
    ) {
        val userId = activeUidOrNull() ?: return
        val payload = JSONObject().apply {
            put("floatingConfigJson", com.example.system.SwiftFloatingPreferences.toJsonString(settings))
            if (iconBase64 != null) {
                put("floatingIconBase64", iconBase64)
            }
        }.toString()
        enqueueAndTrySync(userId, "floating", userId, "upsert", payload)
    }

    suspend fun recordCommandExecuted(commandsDelta: Long = 1L, messagesDelta: Long = 0L, newConversation: Boolean = false) {
        val userId = activeUidOrNull() ?: return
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
        val userId = activeUidOrNull() ?: return
        roomDb.chatDao().upsertThread(
            CachedThreadEntity(
                id = thread.id,
                userId = userId,
                title = thread.title,
                source = thread.source,
                isDeleted = isDeleted,
                createdAt = thread.createdAt,
                updatedAt = thread.updatedAt,
                parentThreadId = thread.parentThreadId,
                branchAnchorMessageId = thread.branchAnchorMessageId,
                archived = thread.archived,
                pinned = thread.pinned
            )
        )
        if (!_privacy.value.chatHistoryCloudSync) return
        val payload = JSONObject().apply {
            put("title", thread.title)
            put("source", thread.source)
            put("isDeleted", isDeleted)
            put("archived", thread.archived)
            put("pinned", thread.pinned)
            if (thread.parentThreadId != null) put("parentThreadId", thread.parentThreadId)
            if (thread.branchAnchorMessageId != null) put("branchAnchorMessageId", thread.branchAnchorMessageId)
            put("createdAt", thread.createdAt)
        }
        enqueueAndTrySync(userId, "thread", thread.id, "upsert", payload.toString())
    }

    suspend fun syncMessage(threadId: String, msg: ChatMessage) {
        val userId = activeUidOrNull() ?: return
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
                attachedFileName = msg.attachedFileName,
                editedAt = msg.editedAt,
                feedback = msg.feedback,
                sourcesJson = msg.sourcesJson,
                codeProjectId = msg.codeProjectId
            )
        )
        if (!_privacy.value.chatHistoryCloudSync) return
        val payload = JSONObject().apply {
            put("threadId", threadId)
            put("sender", if (msg.sender == "user") "user" else "swift")
            put("text", msg.text)
            if (msg.sourceLabel != null) put("sourceLabel", msg.sourceLabel) else put("sourceLabel", JSONObject.NULL)
            put("isError", msg.isError)
            put("isLocalFallback", msg.isLocalFallback)
            if (msg.attachedFileName != null) put("attachedFileName", msg.attachedFileName) else put("attachedFileName", JSONObject.NULL)
            if (msg.feedback != null) put("feedback", msg.feedback) else put("feedback", JSONObject.NULL)
            if (msg.sourcesJson != null) put("sourcesJson", msg.sourcesJson) else put("sourcesJson", JSONObject.NULL)
            if (msg.editedAt != null) put("editedAt", msg.editedAt)
            put("createdAt", msg.timestamp)
        }
        enqueueAndTrySync(userId, "message", msg.id, "upsert", payload.toString())
    }

    suspend fun syncMemory(record: MemoryRecord) {
        val userId = activeUidOrNull() ?: return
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
            put("memoryKey", record.key)
            put("memoryValue", record.value)
            put("category", record.category)
            put("createdAt", record.createdAt)
        }
        enqueueAndTrySync(userId, "memory", record.id, "upsert", payload.toString())
    }

    suspend fun deleteMemory(memoryId: String) {
        val userId = activeUidOrNull() ?: return
        roomDb.memoryDao().deleteMemoryById(userId, memoryId)
        enqueueAndTrySync(userId, "memory", memoryId, "delete", "{}")
    }

    suspend fun clearAllMemories() {
        val userId = activeUidOrNull() ?: return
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
            val err = flushPendingQueueLocked(userId)
            refreshSyncSnapshot(userId, if (err == null) CloudSyncStatus.SYNCED else CloudSyncStatus.OFFLINE_CHANGES_PENDING, err)
            return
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
            put("exportedAt", OkHttpSwiftTransport.formatIsoTimestamp(System.currentTimeMillis()))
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
        if (authManager.isBackendConfigured() && isOnlineProvider() && activeUidOrNull() == userId) {
            val err = flushPendingQueueLocked(userId)
            refreshSyncSnapshot(userId, if (err == null) CloudSyncStatus.SYNCED else CloudSyncStatus.OFFLINE_CHANGES_PENDING, err)
            if (err == null) {
                setSyncState(_syncState.value.copy(lastSyncedAt = System.currentTimeMillis()))
            }
            return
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
                    attachedFileName = m.attachedFileName,
                    editedAt = m.editedAt,
                    feedback = m.feedback,
                    sourcesJson = m.sourcesJson,
                    codeProjectId = m.codeProjectId
                )
            }
            ChatThread(
                id = t.id,
                title = t.title,
                messages = if (msgs.isEmpty()) listOf(SwiftChatHistoryStore.defaultWelcomeMessage()) else msgs,
                createdAt = t.createdAt,
                updatedAt = t.updatedAt,
                source = t.source,
                parentThreadId = t.parentThreadId,
                branchAnchorMessageId = t.branchAnchorMessageId,
                archived = t.archived,
                pinned = t.pinned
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

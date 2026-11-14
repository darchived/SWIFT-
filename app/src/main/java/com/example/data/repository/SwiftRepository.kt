package com.example.data.repository

import android.content.Context
import com.example.R
import com.example.data.model.ActivityLog
import com.example.data.model.QuickActionItem
import com.example.data.model.UserNote
import com.example.data.model.UserProfile
import com.example.util.OperationType
import com.example.util.handleFirestoreError
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class SwiftRepository(private val db: FirebaseFirestore, private val context: Context? = null) {

    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        ),
        context.applicationContext
    )

    private val auth = Firebase.auth
    private val authManager by lazy { context?.let { com.example.data.auth.SwiftAuthManager(it) } }

    fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: authManager?.getActiveSession()?.userId
            ?: "guest_user"
    }

    fun getCurrentUserId(): String? = auth.currentUser?.uid ?: authManager?.getActiveSession()?.userId ?: "guest_user"

    // --- USER PROFILE ---
    fun observeUserProfile(userId: String): Flow<UserProfile?> = flow {
        val path = "users/$userId"
        emitAll(
            db.collection("users").document(userId)
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) snapshot.toObject(UserProfile::class.java) else null
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun saveUserProfile(profile: UserProfile) {
        val uid = requireUserId()
        val docRef = db.collection("users").document(uid)
        try {
            val payload = mutableMapOf<String, Any?>(
                "userId" to uid,
                "name" to profile.name,
                "username" to profile.username,
                "email" to profile.email,
                "bio" to profile.bio,
                "avatarColor" to profile.avatarColor,
                "theme" to profile.theme,
                "aiModel" to profile.aiModel,
                "voiceSpeed" to profile.voiceSpeed,
                "voicePitch" to profile.voicePitch,
                "secretQuestion" to profile.secretQuestion,
                "secretAnswer" to profile.secretAnswer,
                "loginVerification" to profile.loginVerification,
                "backgroundSandbox" to profile.backgroundSandbox,
                "commandsCount" to profile.commandsCount,
                "daysActive" to profile.daysActive,
                "hoursSaved" to profile.hoursSaved,
                "dailyCommands" to profile.dailyCommands,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            // If it's a new profile or doesn't have createdAt, set it
            val snapshot = docRef.get().await()
            if (!snapshot.exists()) {
                payload["createdAt"] = FieldValue.serverTimestamp()
            }
            docRef.set(payload.filterValues { it != null }).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            throw e
        }
    }

    // --- NOTES ---
    fun observeNotes(userId: String): Flow<List<UserNote>> = flow {
        val path = "users/$userId/notes"
        emitAll(
            db.collection("users").document(userId).collection("notes")
                .snapshots()
                .map { snapshot -> snapshot.toObjects(UserNote::class.java) }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun addNote(title: String, content: String, category: String = "General"): String {
        val uid = requireUserId()
        val docRef = db.collection("users").document(uid).collection("notes").document()
        val payload = mapOf(
            "userId" to uid,
            "title" to title,
            "content" to content,
            "category" to category,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        try {
            docRef.set(payload).await()
            return docRef.id
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            throw e
        }
    }

    suspend fun updateNote(note: UserNote) {
        val uid = requireUserId()
        require(note.id.isNotBlank()) { "Note ID cannot be blank for update" }
        val docRef = db.collection("users").document(uid).collection("notes").document(note.id)
        try {
            val payload = mapOf(
                "userId" to uid,
                "title" to note.title,
                "content" to note.content,
                "category" to note.category,
                "createdAt" to (note.createdAt ?: FieldValue.serverTimestamp()),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            throw e
        }
    }

    suspend fun deleteNote(noteId: String) {
        val uid = requireUserId()
        val docRef = db.collection("users").document(uid).collection("notes").document(noteId)
        try {
            docRef.delete().await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            throw e
        }
    }

    // --- ACTIVITY LOGS ---
    fun observeLogs(userId: String): Flow<List<ActivityLog>> = flow {
        val path = "users/$userId/logs"
        emitAll(
            db.collection("users").document(userId).collection("logs")
                .snapshots()
                .map { snapshot -> snapshot.toObjects(ActivityLog::class.java) }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun addLog(title: String, description: String = "", category: String = "All", status: String = "Success") {
        val uid = requireUserId()
        val docRef = db.collection("users").document(uid).collection("logs").document()
        val payload = mapOf(
            "userId" to uid,
            "title" to title,
            "description" to description,
            "category" to category,
            "status" to status,
            "createdAt" to FieldValue.serverTimestamp()
        )
        try {
            docRef.set(payload).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            throw e
        }
    }

    suspend fun clearLogs() {
        val uid = requireUserId()
        val colRef = db.collection("users").document(uid).collection("logs")
        try {
            val snapshots = colRef.get().await()
            for (doc in snapshots.documents) {
                doc.reference.delete().await()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, colRef.path)
            throw e
        }
    }

    // --- REAL-TIME COMMAND STATS ---
    suspend fun incrementCommandCount() {
        val uid = getCurrentUserId() ?: return
        try {
            val docRef = db.collection("users").document(uid)
            db.runTransaction { transaction ->
                val snapshot = transaction.get(docRef)
                if (snapshot.exists()) {
                    val currentCommands = snapshot.getLong("commandsCount") ?: 0L
                    val currentDaily = snapshot.getLong("dailyCommands") ?: 0L
                    transaction.update(
                        docRef,
                        mapOf(
                            "commandsCount" to (currentCommands + 1),
                            "dailyCommands" to (currentDaily + 1),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
            }.await()
        } catch (_: Exception) {}
    }

    suspend fun resetStatsToZero() {
        val uid = getCurrentUserId() ?: return
        try {
            db.collection("users").document(uid).update(
                mapOf(
                    "commandsCount" to 0L,
                    "daysActive" to 0L,
                    "hoursSaved" to 0L,
                    "dailyCommands" to 0L,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
        } catch (_: Exception) {}
    }

    // --- SEED INITIAL DATA FOR NEW USERS ---
    suspend fun seedInitialDataIfEmpty(user: com.google.firebase.auth.FirebaseUser) {
        val uid = user.uid
        val docRef = db.collection("users").document(uid)
        val profileSnap = docRef.get().await()
        if (!profileSnap.exists()) {
            val defaultProfile = UserProfile(
                userId = uid,
                name = user.displayName ?: "Swift User",
                username = user.email?.substringBefore("@") ?: "user",
                email = user.email ?: "user@swift.ai",
                bio = "Using SWIFT AI on Android",
                avatarColor = "#3B82F6",
                theme = "dark",
                commandsCount = 0L,
                daysActive = 0L,
                hoursSaved = 0L,
                dailyCommands = 0L
            )
            saveUserProfile(defaultProfile)
        } else {
            // If existing profile was seeded with old 128 placeholder, reset to 0
            val cmds = profileSnap.getLong("commandsCount") ?: 0L
            if (cmds == 128L) {
                resetStatsToZero()
            }
        }
    }
}

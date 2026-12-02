package com.example.data.model

import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@IgnoreExtraProperties
data class UserProfile(
    val userId: String = "",
    val name: String = "",
    val username: String = "",
    val email: String = "",
    val bio: String = "",
    val avatarColor: String = "#3B82F6",
    val theme: String = "dark",
    val aiModel: String = "Swift Core",
    val voiceSpeed: Double = 1.0,
    val voicePitch: Double = 1.0,
    val secretQuestion: String = "What is your secret code?",
    val secretAnswer: String = "swift",
    val loginVerification: Boolean = false,
    val backgroundSandbox: Boolean = true,
    val commandsCount: Long = 0L,
    val daysActive: Long = 0L,
    val hoursSaved: Long = 0L,
    val dailyCommands: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@IgnoreExtraProperties
data class UserNote(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val content: String = "",
    val category: String = "General",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@IgnoreExtraProperties
data class ActivityLog(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val description: String = "",
    val category: String = "All",
    val status: String = "Success",
    @ServerTimestamp val createdAt: Timestamp? = null
)

@IgnoreExtraProperties
data class QuickActionItem(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val subtitle: String = "",
    val icon: String = "camera",
    val actionType: String = "camera",
    val command: String = "",
    val enabled: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null
)

@IgnoreExtraProperties
data class ChatImageItem(
    val id: String = java.util.UUID.randomUUID().toString(),
    val title: String = "",
    val remoteUrl: String? = null,
    val thumbnailUrl: String? = null,
    val localUri: String? = null,
    val localCachePath: String? = null,
    val sourceName: String = "",
    val isGenerated: Boolean = false,
    val pageUrl: String? = null,
    val author: String? = null,
    val license: String? = null,
    val origin: String = "",
    val editedFromId: String? = null
)

data class ChatMessage(
    val id: String = java.util.UUID.randomUUID().toString(),
    val sender: String = "user", // "user" or "swift"
    val text: String = "",
    val timestamp: Long = System.currentTimeMillis(),
    val isAction: Boolean = false,
    val attachedUri: String? = null,
    val attachedFileName: String? = null,
    val taskSteps: List<String> = emptyList(),
    val isTaskPlan: Boolean = false,
    val isError: Boolean = false,
    val isLocalFallback: Boolean = false,
    val sourceLabel: String? = null,
    val retryPrompt: String? = null,
    val images: List<ChatImageItem> = emptyList(),
    val editedAt: Long? = null,
    val feedback: String? = null, // "up" | "down" | null
    val sourcesJson: String? = null,
    val codeProjectId: String? = null
)

data class ChatThread(
    val id: String = java.util.UUID.randomUUID().toString(),
    val title: String = "New Chat",
    val messages: List<ChatMessage> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val source: String = "app",
    val parentThreadId: String? = null,
    val branchAnchorMessageId: String? = null,
    val archived: Boolean = false,
    val pinned: Boolean = false
)

@IgnoreExtraProperties
data class VoiceQueryItem(
    @DocumentId val id: String = "",
    val userId: String = "",
    val queryText: String = "",
    val source: String = "voice",
    val responsePreview: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
)


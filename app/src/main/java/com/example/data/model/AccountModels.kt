package com.example.data.model

import java.util.UUID

enum class CloudSyncStatus(val label: String) {
    SYNCED("Synced"),
    SYNCING("Syncing"),
    WAITING_FOR_CONNECTION("Waiting for connection"),
    BACKUP_FAILED("Backup failed"),
    OFFLINE_CHANGES_PENDING("Offline changes pending"),
    NOT_CONFIGURED("Not configured")
}

enum class ConnectionStatus(val label: String) {
    CONNECTED("Connected"),
    DISCONNECTED("Not connected"),
    REAUTH_REQUIRED("Re-authorization needed"),
    NOT_CONFIGURED("OAuth not configured")
}

data class SwiftUserProfile(
    val userId: String = "",
    val username: String = "",
    val displayName: String = "",
    val email: String = "",
    val emailVerified: Boolean = false,
    val bio: String = "Using SWIFT AI on Android",
    val avatarType: String = "builtin", // "builtin" or "custom"
    val builtinAvatarId: String = "neural_core",
    val avatarUrl: String? = null,
    val avatarBgHex: String = "#1E293B",
    val avatarAccentHex: String = "#38BDF8",
    val avatarDecoration: String = "Pulse Ring",
    val profileTheme: String = "Midnight Slate",
    val lastUsernameChangeAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

data class SwiftPrivacySettings(
    val profileVisibility: String = "private", // "private", "friends", "public"
    val showStats: Boolean = true,
    val showBio: Boolean = true,
    val chatHistoryCloudSync: Boolean = true,
    val saveLongTermMemory: Boolean = true,
    val allowDiagnostics: Boolean = false
)

data class SwiftVoicePreferences(
    val provider: String = "android_tts", // "android_tts" or "elevenlabs"
    val voiceId: String = "default_male",
    val voiceName: String = "Deep Masculine Default",
    val gender: String = "male", // "male", "female", "neutral"
    val style: String = "Natural",
    val speed: Float = 1.0f,
    val pitch: Float = 0.58f,
    val volume: Float = 1.0f,
    val languageCode: String = "en-US",
    val accentLabel: String = "US English",
    val elevenLabsVoiceId: String = "pNInz6obpgDQGcFmaJgB"
)

data class SwiftAccountStats(
    val commandsCount: Long = 0L,
    val conversationCount: Long = 0L,
    val messageCount: Long = 0L,
    val activityCount: Long = 0L,
    val daysActive: Long = 0L,
    val hoursSaved: Double = 0.0,
    val dailyCommands: Long = 0L,
    val statsResetAt: Long? = null
)

data class SwiftConnectedAccount(
    val id: String = UUID.randomUUID().toString(),
    val provider: String, // google, youtube, discord, twitch, spotify, github, elevenlabs
    val title: String,
    val description: String,
    val status: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val accountName: String? = null,
    val accountEmail: String? = null,
    val scopes: List<String> = emptyList(),
    val syncStatus: String = "Not synced",
    val lastSyncedAt: Long? = null,
    val supportsOAuthInSupabase: Boolean = false,
    val oauthProviderKey: String? = null
)

data class SyncStateSnapshot(
    val status: CloudSyncStatus = CloudSyncStatus.WAITING_FOR_CONNECTION,
    val lastSyncedAt: Long? = null,
    val pendingCount: Int = 0,
    val errorMessage: String? = null,
    val activeUserId: String? = null
)

data class BuiltinAvatarSpec(
    val id: String,
    val label: String,
    val symbol: String,
    val defaultBgHex: String,
    val defaultAccentHex: String
)

data class ProfileThemeSpec(
    val name: String,
    val cardBgHex: String,
    val accentHex: String
)

object SwiftProfileCatalog {
    val BUILTIN_AVATARS = listOf(
        BuiltinAvatarSpec("neural_core", "Neural Core", "⚡", "#0F172A", "#38BDF8"),
        BuiltinAvatarSpec("cyber_wolf", "Apex Wolf", "🐺", "#18181B", "#A855F7"),
        BuiltinAvatarSpec("nova_pulse", "Nova Pulse", "✦", "#042F2E", "#2DD4BF"),
        BuiltinAvatarSpec("quantum_orb", "Quantum Orb", "◈", "#1E1B4B", "#818CF8"),
        BuiltinAvatarSpec("solar_flare", "Solar Flare", "☀", "#271406", "#F59E0B"),
        BuiltinAvatarSpec("crimson_edge", "Crimson Edge", "◆", "#2A0A10", "#F43F5E"),
        BuiltinAvatarSpec("emerald_grid", "Emerald Grid", "⬢", "#052E16", "#22C55E"),
        BuiltinAvatarSpec("mono_slate", "Mono Slate", "S", "#111827", "#E2E8F0")
    )

    val PROFILE_THEMES = listOf(
        ProfileThemeSpec("Midnight Slate", "#16171B", "#38BDF8"),
        ProfileThemeSpec("Cyber Cyan", "#0B192C", "#06B6D4"),
        ProfileThemeSpec("Emerald Matrix", "#0A1F16", "#10B981"),
        ProfileThemeSpec("Solar Amber", "#1F160B", "#F59E0B"),
        ProfileThemeSpec("Crimson Pulse", "#200D14", "#F43F5E"),
        ProfileThemeSpec("Pure Monochrome", "#121212", "#FFFFFF")
    )

    val AVATAR_DECORATIONS = listOf(
        "None",
        "Pulse Ring",
        "Neon Halo",
        "Hex Shield",
        "Orbit Dots"
    )

    val AVATAR_BG_SWATCHES = listOf(
        "#0F172A", "#16171B", "#1E1B4B", "#042F2E",
        "#052E16", "#271406", "#2A0A10", "#111827"
    )

    val ACCENT_SWATCHES = listOf(
        "#38BDF8", "#22C55E", "#A855F7", "#F59E0B",
        "#F43F5E", "#2DD4BF", "#818CF8", "#FFFFFF"
    )
}

package com.example.data.modules

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ModuleCategory(val displayName: String, val iconEmoji: String) {
    AI_INTELLIGENCE("AI & Intelligence", "🧠"),
    VOICE_AUDIO("Voice & Audio", "🎙️"),
    PHONE_DEVICE("Phone & Device Control", "📱"),
    COMMUNICATION("Productivity", "⚡"),
    FILES_CREATIVE("Files & Creative", "📁"),
    SYSTEM_CONNECTIVITY("System & Core", "🛡️")
}

enum class ModuleSortOrder(val displayName: String) {
    REQUIRED_FIRST("Not Turn-Offable"),
    NEWEST("Newest First"),
    OLDEST("Oldest First"),
    NAME_ASC("A–Z"),
    NAME_DESC("Z–A")
}

data class SwiftModule(
    val id: String,
    val name: String,
    val description: String,
    val category: ModuleCategory,
    val isRequired: Boolean, // "Not Turn-Offable"
    val defaultEnabled: Boolean = true,
    val batteryImpact: String = "Low", // "Low", "Balanced", "Moderate"
    val releaseIndex: Int,
    val permissions: List<String> = emptyList(),
    val dependencies: String = "SWIFT Core Engine"
)

/**
 * Universal Manager for SWIFT's 40 Architecture Modules.
 * Persists enabled toggles and enforces protected/required modules.
 */
class SwiftModuleManager(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences("swift_modules_prefs", Context.MODE_PRIVATE)

    companion object {
        val ALL_MODULES = listOf(
            // 1. AI & Intelligence (8 Modules)
            SwiftModule(
                id = "core_ai",
                name = "Core AI Intelligence Engine",
                description = "Deep conversational reasoning, general knowledge, math, science, and coding.",
                category = ModuleCategory.AI_INTELLIGENCE,
                isRequired = true,
                batteryImpact = "Low",
                releaseIndex = 1,
                dependencies = "Gemini / AI Logic"
            ),
            SwiftModule(
                id = "core_conversation",
                name = "ChatGPT-Style Dialogue Engine",
                description = "Conversational intelligence that speaks naturally without robotic task confirmations.",
                category = ModuleCategory.AI_INTELLIGENCE,
                isRequired = true,
                batteryImpact = "Low",
                releaseIndex = 2
            ),
            SwiftModule(
                id = "context_tracker",
                name = "Multi-Turn Context Tracker",
                description = "Retains context across follow-up questions in natural conversation.",
                category = ModuleCategory.AI_INTELLIGENCE,
                isRequired = true,
                batteryImpact = "Low",
                releaseIndex = 3
            ),
            SwiftModule(
                id = "persistent_memory",
                name = "Long-Term Memory Engine",
                description = "Stores personal facts, preferences, and user instructions across reboots.",
                category = ModuleCategory.AI_INTELLIGENCE,
                isRequired = true,
                batteryImpact = "Low",
                releaseIndex = 4
            ),
            SwiftModule(
                id = "intent_router",
                name = "Dynamic Intent Router",
                description = "Intelligently routes requests between conversational responses and device actions.",
                category = ModuleCategory.AI_INTELLIGENCE,
                isRequired = true,
                batteryImpact = "Low",
                releaseIndex = 5
            ),
            SwiftModule(
                id = "code_assistant",
                name = "Coding & Syntax Copilot",
                description = "Analyzes, writes, and debugs Python, Kotlin, JavaScript, and HTML code.",
                category = ModuleCategory.AI_INTELLIGENCE,
                isRequired = false,
                batteryImpact = "Low",
                releaseIndex = 6
            ),
            SwiftModule(
                id = "creative_writer",
                name = "Creative Writing & Script Generator",
                description = "Generates video ideas, editing scripts, essays, and stories.",
                category = ModuleCategory.AI_INTELLIGENCE,
                isRequired = false,
                batteryImpact = "Low",
                releaseIndex = 7
            ),
            SwiftModule(
                id = "schoolwork_solver",
                name = "Schoolwork & Math Step Solver",
                description = "Provides step-by-step solutions for homework, algebra, and research questions.",
                category = ModuleCategory.AI_INTELLIGENCE,
                isRequired = false,
                batteryImpact = "Low",
                releaseIndex = 8
            ),

            // 2. Voice & Audio (7 Modules)
            SwiftModule(
                id = "continuous_wake_word",
                name = "Continuous Wake Word Spotter",
                description = "Low-power background keyword listener for 'Swift', 'Swifty', and 'Hey Swift'.",
                category = ModuleCategory.VOICE_AUDIO,
                isRequired = true,
                batteryImpact = "Balanced",
                releaseIndex = 9,
                permissions = listOf("RECORD_AUDIO", "WAKE_LOCK")
            ),
            SwiftModule(
                id = "mic_health_watchdog",
                name = "Zero-Dropout Mic Watchdog",
                description = "Prevents Android OS microphone disconnects with continuous heartbeat recycling.",
                category = ModuleCategory.VOICE_AUDIO,
                isRequired = true,
                batteryImpact = "Low",
                releaseIndex = 10,
                permissions = listOf("RECORD_AUDIO", "FOREGROUND_SERVICE_MICROPHONE")
            ),
            SwiftModule(
                id = "masculine_tts",
                name = "Deep Masculine Voice Synthesizer",
                description = "High-fidelity male baritone speech engine (0.58f formant pitch filter).",
                category = ModuleCategory.VOICE_AUDIO,
                isRequired = false,
                batteryImpact = "Low",
                releaseIndex = 11
            ),
            SwiftModule(
                id = "audio_focus_guard",
                name = "Audio Focus Arbiter",
                description = "Ducks background music or calls cleanly when user speaks to SWIFT.",
                category = ModuleCategory.VOICE_AUDIO,
                isRequired = false,
                batteryImpact = "Low",
                releaseIndex = 12
            ),
            SwiftModule(
                id = "voice_waveform",
                name = "Real-Time Voice Waveform",
                description = "Visualizes frequency spectrum telemetry during microphone capture.",
                category = ModuleCategory.VOICE_AUDIO,
                isRequired = false,
                batteryImpact = "Low",
                releaseIndex = 13
            ),
            SwiftModule(
                id = "noise_suppressor",
                name = "Ambient Noise & Echo Filter",
                description = "Filters room echo and background sounds during voice recognition.",
                category = ModuleCategory.VOICE_AUDIO,
                isRequired = false,
                batteryImpact = "Low",
                releaseIndex = 14
            ),
            SwiftModule(
                id = "voice_recorder",
                name = "Hands-Free Voice Memo Recorder",
                description = "Captures audio snippets on command ('SWIFT RECORD THIS').",
                category = ModuleCategory.VOICE_AUDIO,
                isRequired = false,
                batteryImpact = "Low",
                releaseIndex = 15,
                permissions = listOf("RECORD_AUDIO")
            ),

            // 3. Phone & Device Control (8 Modules)
            SwiftModule(
                id = "universal_app_launcher",
                name = "Universal App & Game Launcher",
                description = "Dynamically launches any installed application with speech typo correction.",
                category = ModuleCategory.PHONE_DEVICE,
                isRequired = true,
                batteryImpact = "Low",
                releaseIndex = 16
            ),
            SwiftModule(
                id = "torch_controller",
                name = "Flashlight & Torch Driver",
                description = "Instant hardware camera torch control on voice command.",
                category = ModuleCategory.PHONE_DEVICE,
                isRequired = false,
                batteryImpact = "Low",
                releaseIndex = 17,
                permissions = listOf("CAMERA", "FLASHLIGHT")
            ),
            SwiftModule(
                id = "screen_scanner",
                name = "Screen Scanner & Vision Assistant",
                description = "Captures screen state to answer questions about active content.",
                category = ModuleCategory.PHONE_DEVICE,
                isRequired = false,
                batteryImpact = "Balanced",
                releaseIndex = 18
            ),
            SwiftModule(
                id = "display_manager",
                name = "Display & Screen Timeout Governor",
                description = "Adjusts screen timeout and stays awake during active voice tasks.",
                category = ModuleCategory.PHONE_DEVICE,
                isRequired = false,
                batteryImpact = "Low",
                releaseIndex = 19
            ),
            SwiftModule(
                id = "volume_controller",
                name = "Media Volume Governor",
                description = "Regulates media and notification volume via voice commands.",
                category = ModuleCategory.PHONE_DEVICE,
                isRequired = false,
                batteryImpact = "Low",
                releaseIndex = 20
            ),
            SwiftModule(
                id = "wallpaper_bridge",
                name = "Wallpaper & Theme Manager",
                description = "Opens system wallpaper picker or applies custom backgrounds.",
                category = ModuleCategory.PHONE_DEVICE,
                isRequired = false,
                batteryImpact = "Low",
                releaseIndex = 21
            ),
            SwiftModule(
                id = "battery_optimizer",
                name = "Adaptive Battery Saver Mode",
                description = "Dynamically adjusts background wake cycles according to battery level.",
                category = ModuleCategory.PHONE_DEVICE,
                isRequired = false,
                batteryImpact = "Low",
                releaseIndex = 22
            ),
            SwiftModule(
                id = "quick_tile_service",
                name = "Quick Settings Notification Tile",
                description = "1-tap toggle from Android notification shade to trigger SWIFT voice.",
                category = ModuleCategory.PHONE_DEVICE,
                isRequired = false,
                batteryImpact = "Low",
                releaseIndex = 23
            ),

            // 4. Communication & Productivity (6 Modules)
            SwiftModule(
                id = "smart_notifications",
                name = "Smart Notification Dispatcher",
                description = "Provides clean foreground status banners and alerts.",
                category = ModuleCategory.COMMUNICATION,
                isRequired = false,
                batteryImpact = "Low",
                releaseIndex = 24,
                permissions = listOf("POST_NOTIFICATIONS")
            ),
            SwiftModule(
                id = "alarms_scheduler",
                name = "Alarms & Reminders Hub",
                description = "Sets system alarms and timed reminders hands-free.",
                category = ModuleCategory.COMMUNICATION,
                isRequired = false,
                batteryImpact = "Low",
                releaseIndex = 25
            ),
            SwiftModule(
                id = "scratchpad_notes",
                name = "Instant Notes & Scratchpad",
                description = "Quickly jots thoughts, to-do lists, and voice-transcribed notes.",
                category = ModuleCategory.COMMUNICATION,
                isRequired = false,
                batteryImpact = "Low",
                releaseIndex = 26
            ),
            SwiftModule(
                id = "clipboard_guard",
                name = "Protected Clipboard Synchronizer",
                description = "Copies verification codes and assistant outputs directly to clipboard.",
                category = ModuleCategory.COMMUNICATION,
                isRequired = false,
                batteryImpact = "Low",
                releaseIndex = 27
            ),
            SwiftModule(
                id = "speed_dial",
                name = "Emergency & Speed Dial Hub",
                description = "Quick actions for family contacts and emergency shortcuts.",
                category = ModuleCategory.COMMUNICATION,
                isRequired = false,
                batteryImpact = "Low",
                releaseIndex = 28
            ),
            SwiftModule(
                id = "task_planner",
                name = "Daily Schedule & Habit Tracker",
                description = "Plans tasks and structures daily routine checklists.",
                category = ModuleCategory.COMMUNICATION,
                isRequired = false,
                batteryImpact = "Low",
                releaseIndex = 29
            ),

            // 5. Files & Creative (6 Modules)
            SwiftModule(
                id = "file_explorer",
                name = "Universal File Explorer",
                description = "Scans, opens, and organizes downloads, documents, and videos.",
                category = ModuleCategory.FILES_CREATIVE,
                isRequired = false,
                batteryImpact = "Low",
                releaseIndex = 30,
                permissions = listOf("MANAGE_EXTERNAL_STORAGE")
            ),
            SwiftModule(
                id = "storage_2tb_bridge",
                name = "2TB High-Capacity Cloud Tier",
                description = "Scalable high-speed 2TB cloud storage slot for media backups and files.",
                category = ModuleCategory.FILES_CREATIVE,
                isRequired = false,
                batteryImpact = "Low",
                releaseIndex = 31
            ),
            SwiftModule(
                id = "media_indexer",
                name = "Media & Gallery Indexer",
                description = "Locates recent screenshots and camera videos for external editing.",
                category = ModuleCategory.FILES_CREATIVE,
                isRequired = false,
                batteryImpact = "Low",
                releaseIndex = 32
            ),
            SwiftModule(
                id = "screenshot_ocr",
                name = "Screenshot Text Extractor",
                description = "Extracts copyable text from saved screenshots.",
                category = ModuleCategory.FILES_CREATIVE,
                isRequired = false,
                batteryImpact = "Balanced",
                releaseIndex = 33
            ),
            SwiftModule(
                id = "cache_cleaner",
                name = "Temp & Cache Purger",
                description = "Clears stale cache and temporary audio buffers to save memory.",
                category = ModuleCategory.FILES_CREATIVE,
                isRequired = false,
                batteryImpact = "Low",
                releaseIndex = 34
            ),
            SwiftModule(
                id = "document_reader",
                name = "Document & PDF Inspector",
                description = "Inspects and summarizes text from saved documents.",
                category = ModuleCategory.FILES_CREATIVE,
                isRequired = false,
                batteryImpact = "Low",
                releaseIndex = 35
            ),

            // 6. System & Connectivity (5 Modules)
            SwiftModule(
                id = "module_manager",
                name = "System Module Architecture",
                description = "Controls 40 sub-modules, sorts priorities, and manages system health.",
                category = ModuleCategory.SYSTEM_CONNECTIVITY,
                isRequired = true,
                batteryImpact = "Low",
                releaseIndex = 36
            ),
            SwiftModule(
                id = "security_prompt",
                name = "Security & PIN Guard",
                description = "Protects sensitive actions and verifies identity before privileged operations.",
                category = ModuleCategory.SYSTEM_CONNECTIVITY,
                isRequired = true,
                batteryImpact = "Low",
                releaseIndex = 37
            ),
            SwiftModule(
                id = "sandbox_runner",
                name = "Sandboxed Action Runner",
                description = "Executes automation routines in an isolated, secure environment.",
                category = ModuleCategory.SYSTEM_CONNECTIVITY,
                isRequired = true,
                batteryImpact = "Low",
                releaseIndex = 38
            ),
            SwiftModule(
                id = "floating_hud",
                name = "Interaction Console HUD",
                description = "System-wide overlay command bar opened exclusively via 'SWIFT OPEN BAR'.",
                category = ModuleCategory.SYSTEM_CONNECTIVITY,
                isRequired = false,
                batteryImpact = "Balanced",
                releaseIndex = 39,
                permissions = listOf("SYSTEM_ALERT_WINDOW")
            ),
            SwiftModule(
                id = "floating_bubble",
                name = "Floating Assistant Bubble",
                description = "Draggable quick-access bubble overlay for 1-tap assistant interaction.",
                category = ModuleCategory.SYSTEM_CONNECTIVITY,
                isRequired = false,
                batteryImpact = "Balanced",
                releaseIndex = 40,
                permissions = listOf("SYSTEM_ALERT_WINDOW")
            )
        )
    }

    private val _enabledMap = MutableStateFlow<Map<String, Boolean>>(loadAllStates())
    val enabledMap: StateFlow<Map<String, Boolean>> = _enabledMap.asStateFlow()

    private fun loadAllStates(): Map<String, Boolean> {
        val map = mutableMapOf<String, Boolean>()
        for (module in ALL_MODULES) {
            if (module.isRequired) {
                map[module.id] = true
            } else {
                map[module.id] = prefs.getBoolean("mod_${module.id}", module.defaultEnabled)
            }
        }
        return map
    }

    fun isModuleEnabled(id: String): Boolean {
        val module = ALL_MODULES.firstOrNull { it.id == id }
        if (module?.isRequired == true) return true
        return _enabledMap.value[id] ?: true
    }

    fun setModuleEnabled(id: String, enabled: Boolean) {
        val module = ALL_MODULES.firstOrNull { it.id == id }
        if (module?.isRequired == true) {
            // Cannot disable required modules
            return
        }
        prefs.edit().putBoolean("mod_$id", enabled).apply()
        val updated = _enabledMap.value.toMutableMap()
        updated[id] = enabled
        _enabledMap.value = updated
    }

    fun getFilteredAndSorted(
        categoryFilter: ModuleCategory?,
        searchQuery: String,
        sortOrder: ModuleSortOrder
    ): List<SwiftModule> {
        var list = ALL_MODULES

        if (categoryFilter != null) {
            list = list.filter { it.category == categoryFilter }
        }

        if (searchQuery.isNotBlank()) {
            val q = searchQuery.trim().lowercase()
            list = list.filter {
                it.name.lowercase().contains(q) ||
                it.description.lowercase().contains(q) ||
                it.category.displayName.lowercase().contains(q)
            }
        }

        return when (sortOrder) {
            ModuleSortOrder.REQUIRED_FIRST -> list.sortedWith(
                compareByDescending<SwiftModule> { it.isRequired }.thenBy { it.name }
            )
            ModuleSortOrder.NEWEST -> list.sortedByDescending { it.releaseIndex }
            ModuleSortOrder.OLDEST -> list.sortedBy { it.releaseIndex }
            ModuleSortOrder.NAME_ASC -> list.sortedBy { it.name.lowercase() }
            ModuleSortOrder.NAME_DESC -> list.sortedByDescending { it.name.lowercase() }
        }
    }
}

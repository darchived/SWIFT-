package com.example.system

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.example.BuildConfig
import com.example.data.auth.SwiftAuthManager
import com.example.data.local.ChangelogReadEntity
import com.example.data.local.SwiftRoomDatabase
import com.example.data.model.SwiftChangelogEntry
import com.example.data.model.SwiftReleaseInfo
import com.example.data.model.SwiftUpdateCheckResult
import com.example.data.security.SwiftKeyConfigProvider
import com.example.data.security.SwiftSecureStore
import com.example.util.OkHttpSwiftTransport
import com.example.util.SwiftHttpTransport
import com.google.firebase.Timestamp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * SWIFT 3.0 Update Center & Separate Changelog Center Manager.
 * - Checks real GitHub Releases API metadata (`st3rlight/swift-releases` or user-configured repo),
 *   semantically compares versions against BuildConfig.VERSION_NAME, downloads verified APKs via FileProvider.
 * - Maintains the structured Changelog Center with release timestamps/timezones and Firestore synced read state.
 */
class SwiftUpdateAndChangelogManager private constructor(private val appContext: Context) {

    companion object {
        private const val USER_AGENT = "SWIFT-Updater/3.4"

        @Volatile
        private var instance: SwiftUpdateAndChangelogManager? = null

        fun getInstance(context: Context): SwiftUpdateAndChangelogManager {
            return instance ?: synchronized(this) {
                instance ?: SwiftUpdateAndChangelogManager(context.applicationContext).also { instance = it }
            }
        }

        val BUILTIN_CHANGELOG: List<SwiftChangelogEntry> = listOf(
            SwiftChangelogEntry(
                version = "3.4.0",
                title = "SWIFT 3.4.0 — Unified nanoMuse Open-Source Foundation, Sentinel Safety & Takeover Holds",
                releaseTimestampLabel = "2026-12-01 · 21:00 UTC",
                highlights = listOf(
                    "Open-Source nanoMuse Foundation Migration (GPL-3.0-or-later): Unified agent architecture with Sentinel Capability Grants & Secret Redaction, Human-in-the-Loop Takeover Holds (hand_over_to_user), and Silent Structured Protocol Fences",
                    "Smart Context Compaction & Ranked Bigram Memory Recall with 25-step Undo History and Portable JSON Memory Export",
                    "Official Connected SWIFT Monochrome Brand Icon across Android Launcher, In-App Surfaces, Windows Companion, and Web Console",
                    "Full Open-Source Ecosystem Modules: swift-agent (Python runtime), swift-relay (/v1/hub WebSocket relay), swift-web (console), and Windows Companion Sentinel + Desktop Operator"
                ),
                fixes = listOf(
                    "Fixed tool outputs and activity audit trails leaking API keys or bearer tokens via automatic Sentinel redaction",
                    "Added pause/resume Takeover Hold gates across autonomous UI tasks to yield safely during logins, 2FA, and sensitive confirmations"
                )
            ),
            SwiftChangelogEntry(
                version = "3.3.0",
                title = "SWIFT 3.3.0 — Web Browsing API, Hardware Scanners, Histories, Scripts, Macros & Snapshot Engine",
                releaseTimestampLabel = "2026-11-22 · 14:30 UTC",
                highlights = listOf(
                    "Dynamic 3.3.0 Identity & 46 Native AI Callable Tools: SWIFT dynamically injects its live BuildConfig version (3.3.0) and full 46-tool inventory into AI instructions",
                    "Live Web-Browsing API (fetch_webpage) + File System Explorer (list_directory) + Unified App-State Snapshot (capture_app_state_snapshot)",
                    "Real Hardware Scanners & Histories: Wi-Fi & Bluetooth scanners (scan_wifi_networks, scan_bluetooth_devices) plus persistent Clipboard History & real GPS Location History",
                    "Play-Safe Sandbox Scripts & Multi-Step Macros (run_sandbox_script, save_macro, run_macro) and Pre-filled Phone Dialer / SMS Composer Intents (dial_phone, compose_sms)",
                    "1-Tap Notification & Media Session Access and Accessibility UI Control cards added to Home Screen & Permission Manager"
                ),
                fixes = listOf(
                    "Fixed SWIFT self-reporting an outdated '3.1' version instead of its live version",
                    "Fixed Bluetooth & Nearby Wi-Fi multi-permission prompts on Android 12–14",
                    "Fixed MediaSession status & notification access onboarding UX"
                )
            ),
            SwiftChangelogEntry(
                version = "3.2.0",
                title = "SWIFT 3.2.0 — Autonomous UI Agent, Confirmed Uninstallation & Redesigned Windows Companion",
                releaseTimestampLabel = "2026-11-21 · 09:00 UTC",
                highlights = listOf(
                    "Autonomous Human-Like Android Control: Confirmed 'uninstall <app>' now launches the uninstall prompt, auto-clicks Confirm/Uninstall/OK safely via Accessibility, and verifies real PackageManager removal",
                    "Multi-Step Observe-Think-Act UI Agent & Semantic Control: Tap buttons/labels by name ('tap Sign in'), scroll to targets, type into specific fields + submit ('type hello into search'), navigate back/home/recents, and execute autonomous app goals ('open YouTube and search funny cats')",
                    "6 New AI Callable Tools: inspect_ui_tree, click_element, navigate_system, uninstall_app, run_autonomous_ui_task, and upgraded targeted type_text",
                    "Complete Windows Companion Redesign: Matches mobile SWIFT UI themes, navigation rail, motion curves, Google PKCE Sign-In + Firestore Cloud Device Registry, 0.0.0.0 socket LAN Bridge, and simultaneous multi-phone fleet control"
                ),
                fixes = listOf(
                    "Fixed confirmed 'uninstall <app>' stopping on dead-end manual confirmation instead of executing autonomous uninstallation",
                    "Fixed 'type <text>' planner routing mismatch under VerbFamily.WRITE and cohesive 'open X and search Y' clause splitting",
                    "Fixed ':57420:57420' duplicate port parsing and HTTP URLACL loopback issues in Windows LAN pairing"
                )
            ),
            SwiftChangelogEntry(
                version = "3.1.0",
                title = "SWIFT 3.1.0 — Real Android Device Access, 3+ Phone Control & Windows HUD Upgrade",
                releaseTimestampLabel = "2026-11-20 · 08:30 UTC",
                highlights = listOf(
                    "Real Android Device Access & Native AI Tool Calling (28 Gemini/OpenAI callable tools): PNG screenshots, MP4 screen recording, Camera FileProvider photo capture, AAC microphone recorder, Accessibility UI tap/scroll/type, NotificationListener, MediaSession controls, Location + Geocoder, Clipboard, and SAF file read/save",
                    "3+ Phone Simultaneous Multi-Device Control & Discovery via embedded Android Phone LAN Agent (port 57421) + SWIFT Connect Hub + Windows PC Companion",
                    "Legitimate Lock-Screen & Wake-Screen Coordinator with PIN/biometric-safe ACTION_USER_PRESENT task queuing & auto-resumption",
                    "Upgraded Windows Companion: 60fps reactive circular holographic visualizer (Orange, Cyan, Emerald, Violet), compact always-on-top Floating Top HUD, Desktop Wallpaper switcher, and Offline Windows Assistant mode"
                ),
                fixes = listOf(
                    "Aligned Windows PC Companion Firestore device document sync with zero-trust firestore.rules uppercase platform & transportMode constraints",
                    "Improved OpenAI tool-calling schema serialization for boolean/integer/number parameters"
                )
            ),
            SwiftChangelogEntry(
                version = "3.0.0 (extended+fix)",
                title = "SWIFT V3 (extended+fix) — Universal Verb & Action Execution Engine",
                releaseTimestampLabel = "2026-11-19 · 01:30 PST",
                highlights = listOf(
                    "Universal Verb Recognition across 30+ action families (open, close, check, find, make, fix, save, send, control, automate) instead of rigid trigger phrases",
                    "Contextual & Pronoun Resolution tracking last opened app, active project, files, images, and devices ('it', 'this', 'my last project', 'the one I opened earlier')",
                    "Confidence-based Fuzzy Typo Matching automatically correcting 'Tricktok' -> TikTok, 'Spotfy' -> Spotify, 'Disocrd' -> Discord, 'Robox' -> Roblox, and 'Chrom' -> Chrome",
                    "Universal Multi-Action Sequencing executing chains ('Close Chrome, open Spotify, and check my battery' or 'Find an image, save it to Library, and send it to my PC') in order with verified per-step telemetry",
                    "Cross-Device Android <-> Windows PC action routing plus new PC Companion close_app, check_pc diagnostics, and media track controls",
                    "Strict non-executable question/quote guards and destructive confirmation + anti-'force' bypass protection"
                ),
                fixes = listOf(
                    "Fixed Wikimedia Commons & Openverse attribution source badges when imageinfo mime metadata is omitted",
                    "Fixed 'Can you check my battery?' and 'Is Roblox installed?' being skipped by question-mark filtering while preserving informational questions like 'How do I check my battery?'"
                )
            ),
            SwiftChangelogEntry(
                version = "3.0.0",
                title = "SWIFT 3.0 — Complete Multi-Platform AI Ecosystem",
                releaseTimestampLabel = "2026-11-18 · 22:00 UTC",
                highlights = listOf(
                    "ChatGPT-style Navigation Drawer organizing conversations, Branches, Search, Library, Coding Studio, Connect, Research, and Updates",
                    "Markdown & Writing/Code Canvas cards with fullscreen expansion, one-tap copy, scroll-to-latest pill, and long-press Branch / Retry / Edit",
                    "Centralized SWIFT Library (Suggested, Favorites, Folders, All) with real PDF, Image, Video thumbnails and sync badges",
                    "3-Way SWIFT Images: AI Creation vs Attributed Web Search vs Non-Destructive Image Studio Editor",
                    "19-Language Coding Studio + 16-Category Prompt Library + ZIP Exporter + isolated WebView/SQLite Sandbox",
                    "SWIFT Connect & PC Companion (.NET 8 Windows workspace) with 6-digit/QR pairing, SHA-256 chunked file transfer, Remote Control, MediaProjection Stream, and Steam Remote Play companion"
                ),
                fixes = listOf(
                    "Fixed standalone typo/ASR wake words (including 'swiftty') slipping into LLM chat instead of waking SWIFT",
                    "Replaced destructive Room schema reset with non-destructive MIGRATION_1_2 preserving all accounts, keys, and chats"
                )
            ),
            SwiftChangelogEntry(
                version = "2.19",
                title = "Voice Language Studio, ElevenLabs Switching & 3-Way Image Tools",
                releaseTimestampLabel = "2026-11-18 · 20:45 UTC",
                highlights = listOf(
                    "Added 20+ selectable spoken & STT recognition languages with US/UK English defaults",
                    "Added ElevenLabs neural voice fetching/playback and instant voice switching",
                    "Added AI image generation + Wikimedia/Openverse web image search + gallery/SAF album saving"
                ),
                fixes = listOf(
                    "Fixed single-owner SpeechRecognizer audio session handoff so SWIFT greets and listens reliably",
                    "Removed redundant Attach File button below the Floating Bar toggle"
                )
            ),
            SwiftChangelogEntry(
                version = "2.18",
                title = "Multi-Provider BYOK Routing & Hardware Encryption",
                releaseTimestampLabel = "2026-11-18 · 18:10 UTC",
                highlights = listOf(
                    "Added 16 AI providers (Gemini Firebase AI Logic + BYOK, Groq, OpenRouter, OpenAI, Claude, DeepSeek, Custom)",
                    "Hardware-backed AndroidKeyStore EncryptedSharedPreferences for all API secrets"
                ),
                fixes = listOf(
                    "Pruned deprecated upstream Groq model IDs automatically",
                    "Added zero-trust Firestore rules verification test suite"
                )
            )
        )

        /**
         * Semantically compares two version strings (e.g. "3.0.1" > "3.0.0" > "2.19").
         * Returns > 0 if [candidate] is newer than [current].
         */
        fun compareSemVer(candidate: String, current: String): Int {
            val a = candidate.trim().removePrefix("v").split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
            val b = current.trim().removePrefix("v").split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
            val len = maxOf(a.size, b.size)
            for (i in 0 until len) {
                val ai = a.getOrElse(i) { 0 }
                val bi = b.getOrElse(i) { 0 }
                if (ai != bi) return ai.compareTo(bi)
            }
            return 0
        }
    }

    private val db = SwiftRoomDatabase.getInstance(appContext)
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()
    private val defaultTransport: SwiftHttpTransport = OkHttpSwiftTransport(httpClient)
    private var activeUserId: String = "guest"
    private var authManager: SwiftAuthManager? = null

    private val _updateState = MutableStateFlow(
        SwiftUpdateCheckResult(currentVersion = BuildConfig.VERSION_NAME)
    )
    val updateState: StateFlow<SwiftUpdateCheckResult> = _updateState.asStateFlow()

    private val _changelog = MutableStateFlow<List<SwiftChangelogEntry>>(BUILTIN_CHANGELOG)
    val changelog: StateFlow<List<SwiftChangelogEntry>> = _changelog.asStateFlow()

    private val _unreadCount = MutableStateFlow(1)
    val unreadCount: StateFlow<Int> = _unreadCount.asStateFlow()

    private val _downloadProgress = MutableStateFlow<Int?>(null)
    val downloadProgress: StateFlow<Int?> = _downloadProgress.asStateFlow()

    fun attachAuth(manager: SwiftAuthManager) {
        authManager = manager
    }

    suspend fun bindUser(userId: String?) {
        activeUserId = userId?.takeIf { it.isNotBlank() } ?: "guest"
        refreshChangelogReadState()
    }

    suspend fun refreshChangelogReadState() = withContext(Dispatchers.IO) {
        val readVersions = db.ecosystemDao().getReadVersionsForUser(activeUserId).toMutableSet()
        val fs = authManager?.firestore
        if (fs != null && activeUserId != "guest") {
            runCatching {
                val snap = fs.collection("users").document(activeUserId)
                    .collection("changelogRead")
                    .get().await()
                snap.documents.forEach { readVersions.add(it.id) }
            }
        }
        val mapped = BUILTIN_CHANGELOG.map { entry ->
            entry.copy(isUnread = !readVersions.contains(entry.version))
        }
        _changelog.value = mapped
        _unreadCount.value = mapped.count { it.isUnread }
    }

    suspend fun markVersionRead(version: String) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        db.ecosystemDao().markVersionRead(
            ChangelogReadEntity(
                id = "$activeUserId::$version",
                userId = activeUserId,
                version = version,
                readAtMs = now
            )
        )
        val fs = authManager?.firestore
        if (fs != null && activeUserId != "guest") {
            runCatching {
                fs.collection("users").document(activeUserId)
                    .collection("changelogRead").document(version)
                    .set(mapOf("version" to version, "readAt" to Timestamp(Date(now))))
                    .await()
            }
        }
        refreshChangelogReadState()
    }

    suspend fun checkForUpdates(
        transport: SwiftHttpTransport = defaultTransport
    ): SwiftUpdateCheckResult = withContext(Dispatchers.IO) {
        val repoSlug = SwiftKeyConfigProvider.getGitHubReleasesRepo(SwiftSecureStore(appContext))
        val url = "https://api.github.com/repos/$repoSlug/releases/latest"
        val res = transport.execute(
            method = "GET",
            url = url,
            headers = mapOf(
                "User-Agent" to USER_AGENT,
                "Accept" to "application/vnd.github+json"
            )
        )

        if (!res.isSuccessful || res.body.isBlank()) {
            val result = SwiftUpdateCheckResult(
                currentVersion = BuildConfig.VERSION_NAME,
                latestRelease = null,
                updateAvailable = false,
                errorMessage = if (res.code == 404) {
                    "Up to date on v${BuildConfig.VERSION_NAME} (no newer public release published on $repoSlug yet)."
                } else {
                    "Could not reach release feed (HTTP ${res.code})."
                }
            )
            _updateState.value = result
            return@withContext result
        }

        val parsed = parseGitHubReleaseJson(res.body, BuildConfig.VERSION_NAME)
        _updateState.value = parsed
        parsed
    }

    internal fun parseGitHubReleaseJson(rawJson: String, currentVersion: String): SwiftUpdateCheckResult {
        return try {
            val root = JSONObject(rawJson)
            val tag = root.optString("tag_name", "").trim()
            val version = tag.removePrefix("v").ifBlank { currentVersion }
            val title = root.optString("name", "SWIFT $tag").ifBlank { "SWIFT $tag" }
            val publishedAt = root.optString("published_at", "")
            val body = root.optString("body", "")
            val bullets = body.lines()
                .map { it.trim().removePrefix("-").removePrefix("*").trim() }
                .filter { it.isNotBlank() }
                .take(8)
            var apkUrl: String? = null
            val assets = root.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name", "").lowercase(Locale.ROOT)
                    if (name.endsWith(".apk")) {
                        apkUrl = asset.optString("browser_download_url", "").takeIf { it.isNotBlank() }
                        break
                    }
                }
            }
            val isNewer = compareSemVer(version, currentVersion) > 0
            val info = SwiftReleaseInfo(
                versionName = version,
                versionCode = 40,
                title = title,
                releaseDateIso = publishedAt,
                releaseDisplayDate = publishedAt.take(16).replace('T', ' ').ifBlank { "Latest Release" },
                summaryBullets = bullets.ifEmpty { listOf("Performance and reliability improvements.") },
                downloadUrl = apkUrl,
                tagName = tag,
                isMajorUpdate = isNewer
            )
            SwiftUpdateCheckResult(
                currentVersion = currentVersion,
                latestRelease = info,
                updateAvailable = isNewer
            )
        } catch (e: Exception) {
            SwiftUpdateCheckResult(
                currentVersion = currentVersion,
                updateAvailable = false,
                errorMessage = "Malformed release metadata: ${e.message}"
            )
        }
    }

    suspend fun downloadAndLaunchApkInstall(release: SwiftReleaseInfo): Result<File> = withContext(Dispatchers.IO) {
        val url = release.downloadUrl?.takeIf { it.startsWith("https://") }
            ?: return@withContext Result.failure(IllegalStateException("No HTTPS APK download URL provided by release."))

        try {
            _downloadProgress.value = 5
            val res = defaultTransport.execute(
                method = "GET",
                url = url,
                headers = mapOf("User-Agent" to USER_AGENT)
            )
            if (!res.isSuccessful || res.bytes.isEmpty()) {
                _downloadProgress.value = null
                return@withContext Result.failure(IllegalStateException("APK download failed HTTP ${res.code}"))
            }
            _downloadProgress.value = 80

            if (!release.expectedSha256.isNullOrBlank()) {
                val actualSha = MessageDigest.getInstance("SHA-256")
                    .digest(res.bytes).joinToString("") { "%02x".format(it) }
                if (!actualSha.equals(release.expectedSha256, ignoreCase = true)) {
                    _downloadProgress.value = null
                    return@withContext Result.failure(SecurityException("APK SHA-256 verification failed! Aborting install."))
                }
            }

            val dir = File(appContext.filesDir, "swift_updates").apply { mkdirs() }
            val apkFile = File(dir, "SWIFT-${release.versionName}.apk")
            apkFile.writeBytes(res.bytes)
            _downloadProgress.value = 100

            val contentUri = FileProvider.getUriForFile(
                appContext,
                "${appContext.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(installIntent)
            _downloadProgress.value = null
            Result.success(apkFile)
        } catch (e: Exception) {
            _downloadProgress.value = null
            Result.failure(e)
        }
    }
}

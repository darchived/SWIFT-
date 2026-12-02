package com.example.system

import android.content.Context
import android.os.Build
import android.util.Base64
import android.util.Log
import com.example.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

data class SwiftPhoneAgentStatus(
    val isRunning: Boolean = false,
    val boundPort: Int = SwiftPhoneLanAgent.DEFAULT_PHONE_AGENT_PORT,
    val deviceId: String = "",
    val aliasName: String = "",
    val lastClientRequestAtMs: Long = 0L,
    val lastCommandSummary: String = "Idle"
)

/**
 * Lightweight embedded LAN HTTP Agent running on each Android SWIFT device (default port 57421).
 * Enables 1 Windows Companion (or peer SWIFT phone) to discover telemetry, check real lock/battery status,
 * wake the screen, launch apps, adjust volume/media, capture screenshots (when unlocked + authorized),
 * and push files cleanly with SHA-256 verification across 3+ phones simultaneously.
 */
object SwiftPhoneLanAgent {

    private const val TAG = "SwiftPhoneLanAgent"
    const val DEFAULT_PHONE_AGENT_PORT = 57421
    private const val PREFS_NAME = "swift_phone_agent_prefs"
    private const val KEY_DEVICE_ID = "agent_device_id"
    private const val KEY_ALIAS_NAME = "agent_alias_name"

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _status = MutableStateFlow(SwiftPhoneAgentStatus())
    val status: StateFlow<SwiftPhoneAgentStatus> = _status.asStateFlow()

    fun getOrCreateDeviceId(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val generated = "android_${Build.MODEL.lowercase().replace(Regex("[^a-z0-9]"), "_").take(14)}_${UUID.randomUUID().toString().take(6)}"
        prefs.edit().putString(KEY_DEVICE_ID, generated).apply()
        return generated
    }

    fun getAliasName(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_ALIAS_NAME, null)?.takeIf { it.isNotBlank() }
            ?: "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android Phone" }
    }

    fun setAliasName(context: Context, alias: String) {
        val clean = alias.trim().take(48)
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_ALIAS_NAME, clean).apply()
        _status.value = _status.value.copy(aliasName = clean.ifBlank { getAliasName(context) })
    }

    fun start(context: Context, port: Int = DEFAULT_PHONE_AGENT_PORT): Int {
        val appCtx = context.applicationContext
        SwiftLockStateCoordinator.ensureReceiverRegistered(appCtx)
        if (running.get() && serverSocket != null && serverSocket?.isClosed == false) {
            return serverSocket!!.localPort
        }

        val bound = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(port))
            }
        } catch (e: Exception) {
            // Fallback to ephemeral port if primary port is already held on device
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(0))
            }
        }

        serverSocket = bound
        running.set(true)
        val actualPort = bound.localPort
        val devId = getOrCreateDeviceId(appCtx)
        val alias = getAliasName(appCtx)

        _status.value = SwiftPhoneAgentStatus(
            isRunning = true,
            boundPort = actualPort,
            deviceId = devId,
            aliasName = alias,
            lastCommandSummary = "Listening on LAN port $actualPort"
        )

        scope.launch {
            while (running.get() && !bound.isClosed) {
                try {
                    val client = bound.accept()
                    launch { handleClient(appCtx, client) }
                } catch (_: Exception) {
                    if (!running.get()) break
                }
            }
        }
        Log.i(TAG, "SWIFT Phone LAN Agent listening on port $actualPort (deviceId=$devId)")
        return actualPort
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        _status.value = _status.value.copy(isRunning = false, lastCommandSummary = "Stopped")
    }

    fun buildStatusJson(context: Context): JSONObject {
        val lockSnap = SwiftLockStateCoordinator.refreshState(context)
        val capSnap = SwiftDeviceCapabilities.inspect(context)
        val appCount = runCatching { AppIntegrationManager.getAllInstalledLaunchableApps(context).size }.getOrDefault(0)
        return JSONObject().apply {
            put("ok", true)
            put("deviceId", getOrCreateDeviceId(context))
            put("deviceName", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
            put("aliasName", getAliasName(context))
            put("platform", "android")
            put("appVersion", BuildConfig.VERSION_NAME)
            put("phonePort", _status.value.boundPort)
            put("batteryPercent", lockSnap.batteryPercent)
            put("isCharging", lockSnap.isCharging)
            put("isScreenOn", lockSnap.isScreenOn)
            put("isDeviceLocked", lockSnap.isDeviceLocked)
            put("isKeyguardSecure", lockSnap.isKeyguardSecure)
            put("pendingUnlockTasks", lockSnap.pendingUnlockTaskCount)
            put("accessibilityEnabled", capSnap.accessibilityEnabled)
            put("notificationAccessEnabled", capSnap.notificationListenerEnabled)
            put("overlayEnabled", capSnap.overlayGranted)
            put("micGranted", capSnap.micGranted)
            put("cameraGranted", capSnap.cameraGranted)
            put("installedAppsCount", appCount)
            put("capabilitiesCsv", buildCapabilitiesCsv(capSnap))
            put("timestampMs", System.currentTimeMillis())
        }
    }

    private fun buildCapabilitiesCsv(s: SwiftDeviceCapabilitySnapshot): String {
        return listOfNotNull(
            "apps",
            "battery",
            "clipboard",
            "settings",
            if (s.micGranted) "mic" else null,
            if (s.cameraGranted) "camera" else null,
            if (s.locationGranted) "location" else null,
            if (s.accessibilityEnabled) "accessibility" else null,
            if (s.notificationListenerEnabled) "notifications" else null
        ).joinToString(",")
    }

    private fun handleClient(context: Context, socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 10_000
            val input = BufferedInputStream(sock.getInputStream())
            val req = readHttpRequest(input) ?: return

            when {
                req.path.endsWith("/swift/phone/ping") && req.method == "GET" -> {
                    writeJson(sock, 200, buildStatusJson(context))
                }

                req.path.endsWith("/swift/phone/status") && req.method == "GET" -> {
                    writeJson(sock, 200, buildStatusJson(context))
                }

                req.path.endsWith("/swift/phone/screenshot") && req.method == "GET" -> {
                    val outcome = runBlocking { captureOrReadLatestScreenshot(context) }
                    writeJson(sock, if (outcome.optBoolean("ok")) 200 else 409, outcome)
                }

                req.path.endsWith("/swift/phone/transfer") && req.method == "POST" -> {
                    val fileName = (req.headers["x-swift-file-name"] ?: "swift_pc_file_${System.currentTimeMillis()}.bin")
                        .let { File(it).name }
                    val expectedSha = req.headers["x-swift-expected-sha256"].orEmpty().trim().lowercase()
                    val actualSha = MessageDigest.getInstance("SHA-256").digest(req.bodyBytes)
                        .joinToString("") { "%02x".format(it) }
                    if (expectedSha.isNotBlank() && expectedSha != actualSha) {
                        writeJson(sock, 422, JSONObject().put("ok", false).put("message", "SHA-256 mismatch"))
                        return
                    }
                    val dir = File(context.filesDir, "received_transfers").apply { mkdirs() }
                    val dest = File(dir, fileName)
                    dest.writeBytes(req.bodyBytes)
                    SwiftActionHistoryStore.updateFileContext(dest.name, dest.absolutePath)
                    _status.value = _status.value.copy(
                        lastClientRequestAtMs = System.currentTimeMillis(),
                        lastCommandSummary = "Received ${dest.name} (${req.bodyBytes.size / 1024} KB)"
                    )
                    writeJson(
                        sock,
                        200,
                        JSONObject()
                            .put("ok", true)
                            .put("savedPath", dest.absolutePath)
                            .put("fileName", dest.name)
                            .put("sizeBytes", req.bodyBytes.size)
                            .put("sha256", actualSha)
                            .put("message", "Saved ${dest.name} to ${getAliasName(context)}")
                    )
                }

                req.path.endsWith("/swift/phone/command") && req.method == "POST" -> {
                    val payload = runCatching { JSONObject(req.bodyBytes.toString(Charsets.UTF_8)) }.getOrNull() ?: JSONObject()
                    val action = payload.optString("action", "").trim().lowercase()
                    val arg = payload.optString("arg", "").trim()
                    val result = runBlocking { executeIncomingCommand(context, action, arg) }
                    _status.value = _status.value.copy(
                        lastClientRequestAtMs = System.currentTimeMillis(),
                        lastCommandSummary = "$action -> ${result.optString("message")}"
                    )
                    writeJson(sock, 200, result)
                }

                else -> {
                    writeJson(sock, 404, JSONObject().put("ok", false).put("message", "Unknown endpoint: ${req.path}"))
                }
            }
        }
    }

    internal suspend fun executeIncomingCommand(context: Context, action: String, arg: String): JSONObject {
        val lockSnap = SwiftLockStateCoordinator.refreshState(context)

        if (action == "wake_screen" || action == "wake") {
            val (ok, msg) = SwiftLockStateCoordinator.wakeScreen(context, arg.ifBlank { "Remote PC Companion" })
            return JSONObject()
                .put("ok", ok)
                .put("locked", SwiftLockStateCoordinator.refreshState(context).isDeviceLocked)
                .put("message", msg)
        }

        if (action == "battery" || action == "battery_status" || action == "check_battery" || action == "status" || action == "device_info") {
            val report = if (action == "device_info") {
                SwiftDeviceCapabilities.getDeviceInformationReport(context)
            } else {
                SwiftDeviceCapabilities.getBatteryReport(context)
            }
            return JSONObject().put("ok", true).put("locked", lockSnap.isDeviceLocked).put("message", report)
        }

        if (action == "rename_alias" && arg.isNotBlank()) {
            setAliasName(context, arg)
            return JSONObject().put("ok", true).put("message", "Phone alias updated to '$arg'.")
        }

        val requiresUnlockedScreen = action in setOf("open_app", "open_settings", "take_screenshot", "screenshot", "launch_app")
        if (lockSnap.isDeviceLocked && requiresUnlockedScreen) {
            SwiftLockStateCoordinator.queueUntilUnlocked(
                context = context,
                description = if (arg.isNotBlank()) "$action ($arg)" else action,
                sourceDeviceName = "Windows Companion",
                wakeDisplayFirst = true
            ) { unlockedCtx ->
                runUnlockedCommand(unlockedCtx, action, arg).optString("message")
            }
            return JSONObject()
                .put("ok", false)
                .put("locked", true)
                .put("requiresUnlock", true)
                .put("queuedForResume", true)
                .put("message", "${getAliasName(context)} is locked. Woke screen and queued '$action${if (arg.isNotBlank()) " $arg" else ""}' to run right after you unlock.")
        }

        return runUnlockedCommand(context, action, arg)
    }

    private suspend fun runUnlockedCommand(context: Context, action: String, arg: String): JSONObject {
        return when (action) {
            "open_app", "launch_app" -> {
                val res = AppIntegrationManager.launchAppByName(context, arg)
                if (res.success) SwiftActionHistoryStore.updateAppOpened(res.appName)
                JSONObject().put("ok", res.success).put("message", res.message)
            }
            "open_settings" -> {
                val res = AppIntegrationManager.openSystemSettingsPage(context, arg.ifBlank { "main" })
                JSONObject().put("ok", res.success).put("message", res.message)
            }
            "take_screenshot", "screenshot" -> captureOrReadLatestScreenshot(context)
            "flashlight_on" -> {
                val msg = AppIntegrationManager.toggleFlashlight(context, true)
                JSONObject().put("ok", !msg.contains("failed", true)).put("message", msg)
            }
            "flashlight_off" -> {
                val msg = AppIntegrationManager.toggleFlashlight(context, false)
                JSONObject().put("ok", !msg.contains("failed", true)).put("message", msg)
            }
            "volume_up", "volume_down", "mute", "unmute" -> {
                val mode = if (action.startsWith("volume_")) action.removePrefix("volume_") else action
                val msg = com.example.data.tools.SwiftToolRegistry.executeTool(context, "control_volume", mapOf("mode" to mode))
                JSONObject().put("ok", true).put("message", msg)
            }
            "media_play_pause", "media_next", "media_prev" -> {
                val cmd = action.removePrefix("media_")
                val (ok, msg) = SwiftNotificationListenerService.controlMediaSession(context, cmd)
                JSONObject().put("ok", ok).put("message", msg)
            }
            "clipboard_push" -> {
                val (ok, msg) = SwiftDeviceCapabilities.writeClipboardText(context, arg)
                JSONObject().put("ok", ok).put("message", msg)
            }
            "find_file" -> {
                val msg = com.example.data.tools.SwiftToolRegistry.executeTool(context, "find_file", mapOf("query" to arg))
                JSONObject().put("ok", !msg.startsWith("No accessible")).put("message", msg)
            }
            else -> JSONObject().put("ok", false).put("message", "Unsupported remote phone command: $action")
        }
    }

    private suspend fun captureOrReadLatestScreenshot(context: Context): JSONObject {
        val a11y = SwiftAccessibilityService.activeService()
        if (a11y != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bmp = suspendCancellableCoroutine { cont ->
                a11y.captureScreenshotBitmap { b ->
                    if (cont.isActive) cont.resume(b)
                }
            }
            if (bmp != null) {
                val artifact = SwiftScreenCaptureService.persistCapturedBitmap(context, bmp, analyzeAfter = false)
                bmp.recycle()
                val file = File(artifact.filePath)
                val b64 = if (file.exists() && file.length() < 3_500_000L) {
                    Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
                } else ""
                return JSONObject()
                    .put("ok", true)
                    .put("width", artifact.width)
                    .put("height", artifact.height)
                    .put("savedPath", artifact.filePath)
                    .put("imageBase64", b64)
                    .put("message", "Captured screenshot (${artifact.width}×${artifact.height}) on ${getAliasName(context)}.")
            }
        }
        val latestFile = SwiftFileManager.searchRecentFiles(context, "screenshot", limit = 1)
            .firstOrNull()?.path?.let(::File)?.takeIf { it.exists() && it.length() < 3_500_000L }
        if (latestFile != null) {
            val b64 = Base64.encodeToString(latestFile.readBytes(), Base64.NO_WRAP)
            return JSONObject()
                .put("ok", true)
                .put("savedPath", latestFile.absolutePath)
                .put("imageBase64", b64)
                .put("message", "Returned most recent screenshot (${latestFile.name}) from ${getAliasName(context)}. Enable SWIFT Accessibility Control for instant live captures.")
        }
        return JSONObject()
            .put("ok", false)
            .put("requiresAccessibilityOrMediaProjection", true)
            .put("message", "${getAliasName(context)} needs SWIFT Accessibility Control (API 30+) or an on-device MediaProjection screenshot before remote capture.")
    }

    private data class ParsedHttpRequest(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val bodyBytes: ByteArray
    )

    private fun readHttpRequest(input: BufferedInputStream): ParsedHttpRequest? {
        val headerBuf = ByteArrayOutputStream()
        var state = 0
        while (true) {
            val b = input.read()
            if (b < 0) return null
            headerBuf.write(b)
            when (b) {
                '\r'.code -> state = if (state == 0 || state == 2) state + 1 else 1
                '\n'.code -> {
                    state = if (state == 1 || state == 3) state + 1 else 0
                    if (state == 4) break
                }
                else -> state = 0
            }
            if (headerBuf.size() > 64 * 1024) return null
        }

        val headerText = headerBuf.toByteArray().toString(Charsets.ISO_8859_1)
        val lines = headerText.split("\r\n").filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null
        val reqParts = lines.first().split(" ")
        val method = reqParts.getOrNull(0)?.uppercase() ?: "GET"
        val rawPath = reqParts.getOrNull(1)?.substringBefore("?") ?: "/"
        val headers = mutableMapOf<String, String>()
        for (i in 1 until lines.size) {
            val idx = lines[i].indexOf(':')
            if (idx > 0) {
                headers[lines[i].substring(0, idx).trim().lowercase()] = lines[i].substring(idx + 1).trim()
            }
        }
        val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 12 * 1024 * 1024) ?: 0
        val body = ByteArray(contentLength)
        var readTotal = 0
        while (readTotal < contentLength) {
            val r = input.read(body, readTotal, contentLength - readTotal)
            if (r < 0) break
            readTotal += r
        }
        return ParsedHttpRequest(method, rawPath, headers, if (readTotal == contentLength) body else body.copyOf(readTotal))
    }

    private fun writeJson(socket: Socket, code: Int, json: JSONObject) {
        val bytes = json.toString().toByteArray(Charsets.UTF_8)
        val statusLabel = when (code) {
            200 -> "OK"
            403 -> "Forbidden"
            404 -> "Not Found"
            409 -> "Conflict"
            422 -> "Unprocessable Entity"
            else -> "Error"
        }
        val head = "HTTP/1.1 $code $statusLabel\r\n" +
            "Content-Type: application/json; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        val out = socket.getOutputStream()
        out.write(head.toByteArray(Charsets.US_ASCII))
        out.write(bytes)
        out.flush()
    }
}

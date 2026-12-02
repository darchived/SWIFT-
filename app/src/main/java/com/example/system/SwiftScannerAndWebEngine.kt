package com.example.system

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import com.example.BuildConfig
import com.example.util.SwiftNetworkMonitor
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.pow

data class HardwareScanResult(
    val ok: Boolean,
    val missingPermission: String? = null,
    val message: String
)

/**
 * Real Android Web-Browsing API, File System Explorer, Wi-Fi & Bluetooth Scanner,
 * App-State Snapshot, Play-Policy-Safe Sandbox Script Evaluator, and Call/SMS Draft Intents.
 */
object SwiftScannerAndWebEngine {

    private val webClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    // =========================================================================
    // 1. Live Web-Browsing API (HTTPS page fetch, heading/text/link extractor)
    // =========================================================================

    fun fetchWebpage(
        rawUrl: String,
        maxChars: Int = 5500,
        customFetcher: ((String) -> Pair<Int, String>)? = null
    ): Pair<Boolean, String> {
        val candidate = rawUrl.trim()
        if (candidate.isBlank()) return false to "Provide a URL to fetch (e.g., https://en.wikipedia.org/wiki/Android)."

        val normalizedUrl = if (!candidate.startsWith("http://", true) && !candidate.startsWith("https://", true)) {
            "https://$candidate"
        } else {
            candidate
        }

        val parsed = runCatching { URL(normalizedUrl) }.getOrNull()
            ?: return false to "Invalid URL: \"$candidate\"."
        val host = parsed.host.lowercase(Locale.ROOT)
        if (host.isBlank() || host == "localhost" || host == "127.0.0.1" || host == "169.254.169.254" || host.startsWith("169.254.")) {
            return false to "Refused non-public metadata or loopback host ($host) for web browsing."
        }
        if (parsed.protocol != "https" && parsed.protocol != "http") {
            return false to "Unsupported URL protocol '${parsed.protocol}'. Use https://."
        }

        return try {
            val (statusCode, bodyText, finalUrl) = if (customFetcher != null) {
                val (code, body) = customFetcher(normalizedUrl)
                Triple(code, body, normalizedUrl)
            } else {
                val req = Request.Builder()
                    .url(normalizedUrl)
                    .header("User-Agent", "SWIFT-Browser/${BuildConfig.VERSION_NAME} (Android)")
                    .header("Accept", "text/html,application/xhtml+xml,application/json,text/plain;q=0.9,*/*;q=0.8")
                    .get()
                    .build()
                webClient.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    Triple(resp.code, raw, resp.request.url.toString())
                }
            }

            if (statusCode !in 200..299) {
                return false to "Web fetch returned HTTP $statusCode for $finalUrl."
            }
            if (bodyText.isBlank()) {
                return true to "Fetched $finalUrl (HTTP $statusCode) — response body was empty."
            }

            val looksHtml = bodyText.contains("<html", true) || bodyText.contains("<body", true) || bodyText.contains("<title", true)
            if (!looksHtml) {
                val cleanRaw = bodyText.trim().take(maxChars)
                return true to "URL: $finalUrl (HTTP $statusCode)\n\n$cleanRaw"
            }

            true to formatExtractedHtmlPage(finalUrl, statusCode, bodyText, maxChars)
        } catch (e: Exception) {
            false to "Could not fetch \"$normalizedUrl\": ${e.message ?: "Network error"}"
        }
    }

    internal fun formatExtractedHtmlPage(
        finalUrl: String,
        statusCode: Int,
        html: String,
        maxChars: Int = 5500
    ): String {
        val title = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.get(1)?.let(::decodeHtmlEntities)?.trim().orEmpty()

        val metaDesc = Regex(
            "<meta[^>]+(?:name|property)=[\"'](?:description|og:description)[\"'][^>]+content=[\"'](.*?)[\"']",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).find(html)?.groupValues?.get(1)?.let(::decodeHtmlEntities)?.trim().orEmpty()

        val headings = Regex("<h[1-3][^>]*>(.*?)</h[1-3]>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .findAll(html)
            .map { stripTags(it.groupValues[1]).trim() }
            .filter { it.length in 2..140 }
            .distinct()
            .take(8)
            .toList()

        val links = Regex("<a[^>]+href=[\"'](https?://[^\"'#\\s]+)[\"'][^>]*>(.*?)</a>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .findAll(html)
            .mapNotNull { m ->
                val href = m.groupValues[1].trim()
                val label = stripTags(m.groupValues[2]).trim()
                if (label.length >= 2) "${label.take(60)} -> $href" else null
            }
            .distinct()
            .take(8)
            .toList()

        val stripped = html
            .replace(Regex("<script[^>]*>.*?</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<style[^>]*>.*?</style>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<noscript[^>]*>.*?</noscript>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), " ")
            .replace(Regex("</?(?:p|div|li|br|h[1-6]|tr|section|article)[^>]*>", RegexOption.IGNORE_CASE), "\n")
            .let(::stripTags)
            .lines()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .joinToString("\n")
            .take(maxChars)

        return buildString {
            appendLine("Web Page Fetched: $finalUrl (HTTP $statusCode)")
            if (title.isNotBlank()) appendLine("Title: $title")
            if (metaDesc.isNotBlank()) appendLine("Description: $metaDesc")
            if (headings.isNotEmpty()) {
                appendLine("Headings:")
                headings.forEach { appendLine("• $it") }
            }
            appendLine()
            appendLine("Content:")
            appendLine(stripped.ifBlank { "(No readable text extracted)" })
            if (links.isNotEmpty()) {
                appendLine()
                appendLine("Key Links:")
                links.forEach { appendLine("• $it") }
            }
        }.trim()
    }

    private fun stripTags(input: String): String =
        decodeHtmlEntities(input.replace(Regex("<[^>]+>"), " "))
            .replace(Regex("[ \\t\\x0B\\f\\r]+"), " ")

    private fun decodeHtmlEntities(input: String): String = input
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&nbsp;", " ")

    // =========================================================================
    // 2. Real File System Explorer (Downloads, Documents, Pictures, Storage)
    // =========================================================================

    fun listDirectory(context: Context, pathOrAlias: String = "downloads", limit: Int = 40): Pair<Boolean, String> {
        val raw = pathOrAlias.trim().ifBlank { "downloads" }
        val lower = raw.lowercase(Locale.ROOT)
        val resolvedDir: File = when {
            lower == "downloads" || lower == "download" ->
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            lower == "documents" || lower == "docs" ->
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
            lower == "pictures" || lower == "photos" || lower == "images" ->
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
            lower == "screenshots" ->
                File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "SWIFT Screenshots")
            lower == "movies" || lower == "videos" ->
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
            lower == "recordings" ->
                File(context.filesDir, "recordings")
            lower == "music" || lower == "audio" ->
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
            lower == "swift" || lower == "workspace" || lower == "app" ->
                File(context.filesDir, "swift_files").apply { mkdirs() }
            lower == "root" || lower == "storage" || lower == "internal" ->
                Environment.getExternalStorageDirectory()
            else -> File(raw)
        }

        if (!resolvedDir.exists()) {
            return false to "Directory does not exist: ${resolvedDir.absolutePath}"
        }
        if (!resolvedDir.isDirectory) {
            return false to "Path is a file, not a directory: ${resolvedDir.absolutePath} (${formatSize(resolvedDir.length())})"
        }

        val children = runCatching { resolvedDir.listFiles()?.toList().orEmpty() }.getOrElse {
            return false to "Access denied for ${resolvedDir.absolutePath}: ${it.message}"
        }
        val sorted = children.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) })
        val fmt = SimpleDateFormat("MMM d HH:mm", Locale.US)

        if (sorted.isEmpty()) {
            val allFilesGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
            } else true
            val hint = if (!allFilesGranted && !resolvedDir.absolutePath.startsWith(context.filesDir.absolutePath)) {
                " Note: Enable 'All Files & Documents Access' in Permissions if Android Scoped Storage hides other apps' files here."
            } else ""
            return true to "Directory ${resolvedDir.absolutePath} is empty (0 entries).$hint"
        }

        val lines = sorted.take(limit).map { f ->
            val ts = fmt.format(Date(f.lastModified()))
            if (f.isDirectory) {
                val count = runCatching { f.list()?.size ?: 0 }.getOrDefault(0)
                "[DIR]  ${f.name}/ ($count item(s)) · $ts"
            } else {
                "[FILE] ${f.name} (${formatSize(f.length())}) · $ts"
            }
        }
        val more = if (sorted.size > limit) "\n…and ${sorted.size - limit} more item(s)." else ""
        return true to "Directory: ${resolvedDir.absolutePath} (${sorted.size} item(s)):\n${lines.joinToString("\n")}$more"
    }

    private fun formatSize(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
        else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    // =========================================================================
    // 3. Real Android Wi-Fi Scanner
    // =========================================================================

    @SuppressLint("MissingPermission")
    fun scanWifiNetworks(context: Context): HardwareScanResult {
        val hasFineLoc = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFineLoc) {
            return HardwareScanResult(
                ok = false,
                missingPermission = Manifest.permission.ACCESS_FINE_LOCATION,
                message = "Location permission (ACCESS_FINE_LOCATION) is required by Android to read nearby Wi-Fi SSIDs and scan results."
            )
        }
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return HardwareScanResult(ok = false, message = "Wi-Fi service is unavailable on this device.")

        if (!wm.isWifiEnabled) {
            return HardwareScanResult(
                ok = false,
                message = "Wi-Fi radio is currently turned OFF. Open Wi-Fi Settings and turn Wi-Fi on before scanning."
            )
        }

        @Suppress("DEPRECATION")
        val scanStarted = runCatching { wm.startScan() }.getOrDefault(false)

        @Suppress("DEPRECATION")
        val currentInfo = runCatching { wm.connectionInfo }.getOrNull()
        val netSnap = SwiftNetworkMonitor.getInstance(context).refresh()
        val scanResults = runCatching { wm.scanResults.orEmpty() }.getOrDefault(emptyList())
            .filter { !it.SSID.isNullOrBlank() || !it.BSSID.isNullOrBlank() }
            .distinctBy { "${it.SSID}|${it.BSSID}" }
            .sortedByDescending { it.level }
            .take(15)

        val report = buildString {
            appendLine("Wi-Fi Radio: ON · Active Transport: ${netSnap.networkType}")
            if (currentInfo != null && currentInfo.networkId != -1) {
                val ssidClean = currentInfo.ssid?.trim('"')?.takeIf { it.isNotBlank() && it != "<unknown ssid>" } ?: "Connected Wi-Fi"
                appendLine("Connected AP: $ssidClean · RSSI ${currentInfo.rssi} dBm · Link ${currentInfo.linkSpeed} Mbps · Freq ${currentInfo.frequency} MHz")
            }
            if (scanResults.isEmpty()) {
                appendLine("Nearby Wi-Fi networks: 0 visible right now${if (!scanStarted) " (OS scan throttle active or Location toggle off)" else ""}.")
            } else {
                appendLine("Visible Wi-Fi Networks (${scanResults.size}):")
                scanResults.forEachIndexed { idx, sr ->
                    val ssid = sr.SSID.orEmpty().ifBlank { "<Hidden SSID>" }
                    val band = when {
                        sr.frequency >= 5925 -> "6 GHz"
                        sr.frequency >= 4900 -> "5 GHz"
                        else -> "2.4 GHz"
                    }
                    val sec = when {
                        sr.capabilities.contains("SAE", true) || sr.capabilities.contains("WPA3", true) -> "WPA3"
                        sr.capabilities.contains("WPA2", true) -> "WPA2"
                        sr.capabilities.contains("WPA", true) -> "WPA"
                        sr.capabilities.contains("WEP", true) -> "WEP"
                        else -> "Open"
                    }
                    appendLine("${idx + 1}. $ssid · ${sr.level} dBm ($band, $sec)")
                }
            }
        }.trim()

        return HardwareScanResult(ok = true, message = report)
    }

    // =========================================================================
    // 4. Real Android Bluetooth Scanner
    // =========================================================================

    @SuppressLint("MissingPermission")
    fun scanBluetoothDevices(context: Context): HardwareScanResult {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val hasConnect = ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            if (!hasConnect) {
                return HardwareScanResult(
                    ok = false,
                    missingPermission = Manifest.permission.BLUETOOTH_CONNECT,
                    message = "Nearby Devices permission (BLUETOOTH_CONNECT) is required on Android 12+ to inspect paired & active Bluetooth devices."
                )
            }
            val hasScan = ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
            if (!hasScan) {
                return HardwareScanResult(
                    ok = false,
                    missingPermission = Manifest.permission.BLUETOOTH_SCAN,
                    message = "Nearby Devices scan permission (BLUETOOTH_SCAN) is required on Android 12+ to scan for nearby Bluetooth devices."
                )
            }
        } else {
            val hasLoc = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (!hasLoc) {
                return HardwareScanResult(
                    ok = false,
                    missingPermission = Manifest.permission.ACCESS_FINE_LOCATION,
                    message = "Location permission is required on this Android version for Bluetooth discovery."
                )
            }
        }

        val bm = context.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = bm?.adapter ?: @Suppress("DEPRECATION") BluetoothAdapter.getDefaultAdapter()
            ?: return HardwareScanResult(ok = false, message = "Bluetooth hardware adapter is unavailable on this device.")

        if (!adapter.isEnabled) {
            return HardwareScanResult(
                ok = false,
                message = "Bluetooth is currently turned OFF. Open Bluetooth Settings to turn it on before scanning."
            )
        }

        val bonded = runCatching { adapter.bondedDevices.orEmpty().toList() }.getOrDefault(emptyList())
        val discovering = runCatching {
            if (!adapter.isDiscovering) adapter.startDiscovery() else true
        }.getOrDefault(false)

        val report = buildString {
            appendLine("Bluetooth Adapter: ON (${adapter.name ?: "Android"}) · Nearby Discovery: ${if (discovering) "Active" else "Idle"}")
            if (bonded.isEmpty()) {
                appendLine("Paired Bluetooth Devices: None paired yet.")
            } else {
                appendLine("Paired Bluetooth Devices (${bonded.size}):")
                bonded.take(20).forEachIndexed { idx, dev ->
                    val kind = when (dev.type) {
                        BluetoothDevice.DEVICE_TYPE_LE -> "BLE"
                        BluetoothDevice.DEVICE_TYPE_DUAL -> "Dual"
                        BluetoothDevice.DEVICE_TYPE_CLASSIC -> "Classic"
                        else -> "BT"
                    }
                    val bondLabel = if (dev.bondState == BluetoothDevice.BOND_BONDED) "Paired" else "Pairing"
                    appendLine("${idx + 1}. ${dev.name ?: "Unnamed Device"} [$kind · $bondLabel · ${dev.address}]")
                }
            }
        }.trim()

        return HardwareScanResult(ok = true, message = report)
    }

    // =========================================================================
    // 5. Play-Policy-Compliant Safe Sandbox Script Runner (SQLite + Expr/Math)
    // =========================================================================

    fun runSandboxScript(language: String, script: String): Pair<Boolean, String> {
        val lang = language.trim().lowercase(Locale.ROOT)
        val cleanScript = script.trim()
        if (cleanScript.isBlank()) return false to "Provide script code to execute."

        return when (lang) {
            "sql", "sqlite" -> {
                val out = SwiftCodingStudioEngine.runSqlInMemorySandbox(cleanScript)
                (!out.startsWith("SQLite Sandbox Error")) to out
            }
            "expr", "math", "calc", "swift", "swift_script", "script", "" -> {
                runSafeExpressionScript(cleanScript)
            }
            else -> {
                false to "For Google Play system integrity, sandbox execution supports 'sql' (in-memory SQLite) and 'expr'/'swift_script' (safe variables & math). Received: '$language'."
            }
        }
    }

    internal fun runSafeExpressionScript(script: String): Pair<Boolean, String> {
        val vars = mutableMapOf<String, Double>(
            "pi" to Math.PI,
            "e" to Math.E
        )
        val logs = mutableListOf<String>()
        var lastValue: Double? = null

        val lines = script.split(';', '\n')
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("//") }

        if (lines.isEmpty()) return false to "No executable expressions found in script."

        return try {
            for (line in lines) {
                val printMatch = Regex("^(?:print|println|echo)\\s*\\((.*)\\)$", RegexOption.IGNORE_CASE).find(line)
                if (printMatch != null) {
                    val v = evalMathExpression(printMatch.groupValues[1], vars)
                    lastValue = v
                    logs.add(formatDoubleClean(v))
                    continue
                }
                val assignMatch = Regex("^(?:let|var|val)?\\s*([a-zA-Z_][a-zA-Z0-9_]*)\\s*=\\s*(.+)$").find(line)
                if (assignMatch != null) {
                    val varName = assignMatch.groupValues[1]
                    val v = evalMathExpression(assignMatch.groupValues[2], vars)
                    vars[varName] = v
                    lastValue = v
                    continue
                }
                val v = evalMathExpression(line, vars)
                lastValue = v
            }
            val resultSummary = if (logs.isNotEmpty()) {
                logs.joinToString("\n")
            } else {
                "Result: ${formatDoubleClean(lastValue ?: 0.0)}"
            }
            true to resultSummary
        } catch (e: Exception) {
            false to "Script evaluation error: ${e.message ?: "Invalid expression"}"
        }
    }

    private fun formatDoubleClean(value: Double): String {
        val rounded = value.toLong()
        return if (value == rounded.toDouble()) rounded.toString() else String.format(Locale.US, "%.6f", value).trimEnd('0').trimEnd('.')
    }

    private fun evalMathExpression(expr: String, vars: Map<String, Double>): Double {
        return object {
            private var pos = -1
            private var ch = 0

            private fun nextChar() {
                ch = if (++pos < expr.length) expr[pos].code else -1
            }

            private fun eat(charToEat: Int): Boolean {
                while (ch == ' '.code || ch == '\t'.code) nextChar()
                if (ch == charToEat) {
                    nextChar()
                    return true
                }
                return false
            }

            fun parse(): Double {
                nextChar()
                val x = parseExpression()
                while (ch == ' '.code || ch == '\t'.code) nextChar()
                if (pos < expr.length) throw IllegalArgumentException("Unexpected character '${ch.toChar()}' in '$expr'")
                return x
            }

            private fun parseExpression(): Double {
                var x = parseTerm()
                while (true) {
                    x = when {
                        eat('+'.code) -> x + parseTerm()
                        eat('-'.code) -> x - parseTerm()
                        else -> return x
                    }
                }
            }

            private fun parseTerm(): Double {
                var x = parseFactor()
                while (true) {
                    x = when {
                        eat('*'.code) -> x * parseFactor()
                        eat('/'.code) -> {
                            val d = parseFactor()
                            if (d == 0.0) throw ArithmeticException("Division by zero")
                            x / d
                        }
                        eat('%'.code) -> x % parseFactor()
                        else -> return x
                    }
                }
            }

            private fun parseFactor(): Double {
                if (eat('+'.code)) return parseFactor()
                if (eat('-'.code)) return -parseFactor()
                var x: Double
                val startPos = pos
                if (eat('('.code)) {
                    x = parseExpression()
                    if (!eat(')'.code)) throw IllegalArgumentException("Missing closing ')'")
                } else if (ch in '0'.code..'9'.code || ch == '.'.code) {
                    while (ch in '0'.code..'9'.code || ch == '.'.code) nextChar()
                    x = expr.substring(startPos, pos).toDouble()
                } else if (ch in 'a'.code..'z'.code || ch in 'A'.code..'Z'.code || ch == '_'.code) {
                    while (ch in 'a'.code..'z'.code || ch in 'A'.code..'Z'.code || ch in '0'.code..'9'.code || ch == '_'.code) nextChar()
                    val ident = expr.substring(startPos, pos)
                    if (eat('('.code)) {
                        val arg = parseExpression()
                        if (!eat(')'.code)) throw IllegalArgumentException("Missing ')' after $ident(")
                        x = when (ident.lowercase(Locale.ROOT)) {
                            "sqrt" -> kotlin.math.sqrt(arg)
                            "abs" -> kotlin.math.abs(arg)
                            "sin" -> kotlin.math.sin(Math.toRadians(arg))
                            "cos" -> kotlin.math.cos(Math.toRadians(arg))
                            "tan" -> kotlin.math.tan(Math.toRadians(arg))
                            "round" -> kotlin.math.round(arg)
                            "floor" -> kotlin.math.floor(arg)
                            "ceil" -> kotlin.math.ceil(arg)
                            else -> throw IllegalArgumentException("Unknown function '$ident'")
                        }
                    } else {
                        x = vars[ident] ?: throw IllegalArgumentException("Undefined variable '$ident'")
                    }
                } else {
                    throw IllegalArgumentException("Unexpected token near index $pos")
                }
                if (eat('^'.code)) x = x.pow(parseFactor())
                return x
            }
        }.parse()
    }

    // =========================================================================
    // 6. App-State Snapshot (Unified Live Telemetry + UI Tree + Notifs + Media)
    // =========================================================================

    fun captureAppStateSnapshot(context: Context): String {
        val cap = SwiftDeviceCapabilities.inspect(context)
        val deviceInfo = SwiftDeviceCapabilities.getDeviceInformationReport(context)
        val net = SwiftNetworkMonitor.getInstance(context).refresh()
        val mediaStatus = SwiftNotificationListenerService.controlMediaSession(context, "status").second
        val a11ySvc = SwiftAccessibilityService.activeService()
        val uiSummary = if (a11ySvc != null) {
            a11ySvc.readVisibleScreenSummary(10)
        } else {
            "Accessibility UI Control is OFF (enable in Settings -> Accessibility -> SWIFT to inspect visible UI elements)."
        }
        val notifSummary = if (cap.notificationListenerEnabled) {
            val active = SwiftNotificationListenerService.getActiveSummaries(context, 4)
            if (active.isEmpty()) "0 active notifications"
            else "${active.size} active: " + active.joinToString("; ") { "[${it.appLabel}] ${it.title}" }
        } else {
            "Notification Access is OFF (enable in Settings -> Notification Access)"
        }
        val clipCount = SwiftClipboardLocationAndMacroStore.getClipboardHistory(context, 50).size
        val locLatest = SwiftClipboardLocationAndMacroStore.getLocationHistory(context, 1).firstOrNull()
        val locLine = if (locLatest != null) {
            val coords = String.format(Locale.US, "%.5f, %.5f", locLatest.latitude, locLatest.longitude)
            "${locLatest.label.ifBlank { "Last GPS fix" }} ($coords)"
        } else "No GPS history fix recorded yet"
        val macrosCount = SwiftClipboardLocationAndMacroStore.listMacros(context).size
        val pairedDevices = runCatching { SwiftConnectManager.getInstance(context).devices.value }.getOrDefault(emptyList())
        val onlinePaired = pairedDevices.count { it.isOnline }

        return buildString {
            appendLine("=== SWIFT ${BuildConfig.VERSION_NAME} App-State Snapshot ===")
            appendLine("Device: $deviceInfo")
            appendLine("Network: ${if (net.isOnline) "Online (${net.networkType})" else "Offline"}")
            appendLine("Foreground UI / Screen: $uiSummary")
            appendLine("Notifications: $notifSummary")
            appendLine("Media Session: $mediaStatus")
            appendLine("Clipboard History: $clipCount item(s) · Latest Location: $locLine · Saved Macros: $macrosCount")
            appendLine("Connected Devices: $onlinePaired/${pairedDevices.size} online")
        }.trim()
    }

    // =========================================================================
    // 7. Play-Safe Communication Intents (Pre-filled Dialer & SMS Composer)
    // =========================================================================

    fun dialPhone(context: Context, phoneNumber: String): Pair<Boolean, String> {
        val clean = phoneNumber.trim()
        if (clean.isBlank()) return false to "Provide a phone number to dial."
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(clean)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true to "Opened Phone Dialer with $clean ready to call."
        }.getOrElse {
            false to "Unable to open Phone Dialer: ${it.message}"
        }
    }

    fun composeSms(context: Context, phoneNumber: String, messageBody: String): Pair<Boolean, String> {
        val cleanNumber = phoneNumber.trim()
        if (cleanNumber.isBlank() && messageBody.isBlank()) {
            return false to "Provide a phone number or message text to draft an SMS."
        }
        val uri = Uri.parse("smsto:${Uri.encode(cleanNumber)}")
        val intent = Intent(Intent.ACTION_SENDTO, uri).apply {
            if (messageBody.isNotBlank()) putExtra("sms_body", messageBody)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            val targetLabel = if (cleanNumber.isNotBlank()) "to $cleanNumber" else ""
            true to "Opened Messages composer $targetLabel with your drafted text ready to send.".replace("  ", " ")
        }.getOrElse {
            false to "Unable to open Messages composer: ${it.message}"
        }
    }
}

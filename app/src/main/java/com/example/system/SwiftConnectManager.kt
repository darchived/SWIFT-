package com.example.system

import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import com.example.BuildConfig
import com.example.data.auth.SwiftAuthManager
import com.example.data.local.FileTransferEntity
import com.example.data.local.PairedDeviceEntity
import com.example.data.local.SwiftRoomDatabase
import com.example.data.model.SwiftConnectionTransportMode
import com.example.data.model.SwiftFileTransferRecord
import com.example.data.model.SwiftPairedDevice
import com.example.data.model.SwiftPairingSession
import com.example.data.model.SwiftTransferStatus
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

data class SteamCompanionStatus(
    val steamMobileInstalled: Boolean = false,
    val steamLinkInstalled: Boolean = false,
    val pairedPcSteamDetected: Boolean = false
)

data class DeviceDispatchResult(
    val deviceId: String,
    val deviceLabel: String,
    val ok: Boolean,
    val isLocked: Boolean = false,
    val queuedForUnlock: Boolean = false,
    val isOffline: Boolean = false,
    val message: String
)

data class MultiDeviceDispatchSummary(
    val action: String,
    val totalTargeted: Int,
    val succeededCount: Int,
    val lockedCount: Int,
    val failedCount: Int,
    val outcomes: List<DeviceDispatchResult>
) {
    fun toReadableReport(): String {
        if (outcomes.isEmpty()) return "No target devices matched."
        val header = "Multi-device '$action': $succeededCount/$totalTargeted succeeded" +
            (if (lockedCount > 0) ", $lockedCount locked (queued until unlock)" else "") +
            (if (failedCount > 0) ", $failedCount unreachable/failed" else "") + "."
        val lines = outcomes.mapIndexed { idx, o ->
            val badge = when {
                o.ok -> "✓"
                o.isLocked -> "🔒"
                o.isOffline -> "✕"
                else -> "!"
            }
            "${idx + 1}. [$badge ${o.deviceLabel}] ${o.message}"
        }
        return "$header\n${lines.joinToString("\n")}"
    }
}

/**
 * SWIFT 3.2 Cross-Device Multi-Phone & Windows Companion Connect Manager.
 * - Supports 3+ independent Android phones + Windows PCs simultaneously.
 * - Tracks live battery, lock/screen state, capabilities, latency, and custom aliases.
 * - Executes single or broadcast commands with honest per-device verification.
 * - Syncs strictly within zero-trust Firestore rules schema.
 */
class SwiftConnectManager private constructor(private val appContext: Context) {

    companion object {
        private const val TAG = "SwiftConnectManager"
        const val DEFAULT_LAN_PORT = 57420
        const val DEFAULT_PHONE_AGENT_PORT = 57421
        const val CHUNK_SIZE_BYTES = 256 * 1024 // 256 KB
        const val PAIRING_TTL_MS = 5 * 60 * 1000L

        @Volatile
        private var instance: SwiftConnectManager? = null

        fun getInstance(context: Context): SwiftConnectManager {
            return instance ?: synchronized(this) {
                instance ?: SwiftConnectManager(context.applicationContext).also { instance = it }
            }
        }

        /**
         * Safely extracts clean host and port even when user pastes "10.220.3.73:57420",
         * "http://10.220.3.73:57420/swift", or malformed "10.220.3.73:57420:57420".
         */
        fun parseHostAndPort(rawInput: String, fallbackPort: Int = DEFAULT_LAN_PORT): Pair<String, Int> {
            var cleaned = rawInput.trim()
                .removePrefix("http://")
                .removePrefix("https://")
                .substringBefore("/")
                .substringBefore("?")
                .trim()
            if (cleaned.isBlank()) return "" to fallbackPort.coerceIn(1, 65535)

            if (cleaned.startsWith("[")) {
                val closeBracket = cleaned.indexOf(']')
                if (closeBracket > 1) {
                    val host = cleaned.substring(1, closeBracket).trim()
                    val tail = cleaned.substring(closeBracket + 1).removePrefix(":")
                    val parsedPort = tail.substringBefore(':').toIntOrNull()?.takeIf { it in 1..65535 } ?: fallbackPort
                    return host to parsedPort
                }
            }

            val parts = cleaned.split(':').filter { it.isNotBlank() }
            return when {
                parts.size == 1 -> parts[0].trim() to fallbackPort.coerceIn(1, 65535)
                parts.size >= 2 -> {
                    val host = parts[0].trim()
                    val parsedPort = parts.drop(1).firstNotNullOfOrNull { seg ->
                        seg.trim().toIntOrNull()?.takeIf { it in 1..65535 }
                    } ?: fallbackPort.coerceIn(1, 65535)
                    host to parsedPort
                }
                else -> cleaned to fallbackPort.coerceIn(1, 65535)
            }
        }

        fun isPrivateOrLoopbackHost(host: String): Boolean {
            val h = host.trim().lowercase(Locale.ROOT)
            if (h.isBlank()) return false
            if (h == "localhost" || h == "127.0.0.1" || h == "::1" || h.endsWith(".local")) return true
            if (h.startsWith("10.") || h.startsWith("192.168.")) return true
            if (h.startsWith("172.")) {
                val second = h.removePrefix("172.").substringBefore('.').toIntOrNull()
                if (second != null && second in 16..31) return true
            }
            return runCatching {
                val addr = InetAddress.getByName(h)
                addr.isSiteLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress
            }.getOrDefault(false)
        }
    }

    private data class LanHttpResponse(val code: Int, val body: String)

    private val db = SwiftRoomDatabase.getInstance(appContext)
    private val rng = SecureRandom()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lanClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private var activeUserId: String = "guest"
    private var firestore: FirebaseFirestore? = null
    private var devicesListener: ListenerRegistration? = null
    private var commandsListener: ListenerRegistration? = null
    private val processedCommandIds = Collections.synchronizedSet(mutableSetOf<String>())
    private val revokedDeviceIds = Collections.synchronizedSet(mutableSetOf<String>())
    private val disconnectedDeviceIds = Collections.synchronizedSet(mutableSetOf<String>())
    private val runtimeMetaByDeviceId = java.util.concurrent.ConcurrentHashMap<String, Triple<String, String, String>>() // osVersion, permissionsSummary, statusLabel

    private val _devices = MutableStateFlow<List<SwiftPairedDevice>>(emptyList())
    val devices: StateFlow<List<SwiftPairedDevice>> = _devices.asStateFlow()

    private val _thisDevice = MutableStateFlow<SwiftPairedDevice?>(null)
    val thisDevice: StateFlow<SwiftPairedDevice?> = _thisDevice.asStateFlow()

    private val _isCurrentDeviceRevoked = MutableStateFlow(false)
    val isCurrentDeviceRevoked: StateFlow<Boolean> = _isCurrentDeviceRevoked.asStateFlow()

    private val _cloudSyncStatus = MutableStateFlow("Sign in with Google to discover your devices")
    val cloudSyncStatus: StateFlow<String> = _cloudSyncStatus.asStateFlow()

    private val _transfers = MutableStateFlow<List<SwiftFileTransferRecord>>(emptyList())
    val transfers: StateFlow<List<SwiftFileTransferRecord>> = _transfers.asStateFlow()

    private val _activePairing = MutableStateFlow<SwiftPairingSession?>(null)
    val activePairing: StateFlow<SwiftPairingSession?> = _activePairing.asStateFlow()

    private val _steamStatus = MutableStateFlow(SteamCompanionStatus())
    val steamStatus: StateFlow<SteamCompanionStatus> = _steamStatus.asStateFlow()

    private val _lastMultiDeviceReport = MutableStateFlow<MultiDeviceDispatchSummary?>(null)
    val lastMultiDeviceReport: StateFlow<MultiDeviceDispatchSummary?> = _lastMultiDeviceReport.asStateFlow()

    fun attachAuth(authManager: SwiftAuthManager) {
        firestore = authManager.firestore
    }

    suspend fun bindUser(userId: String?) {
        val nextUid = userId?.takeIf { it.isNotBlank() } ?: "guest"
        if (nextUid != activeUserId) {
            stopCloudListeners()
            processedCommandIds.clear()
            revokedDeviceIds.clear()
            disconnectedDeviceIds.clear()
            _isCurrentDeviceRevoked.value = false
        }
        activeUserId = nextUid
        reloadLocal()
        refreshSteamStatus()
    }

    suspend fun reloadLocal() = withContext(Dispatchers.IO) {
        val myId = SwiftPhoneLanAgent.getOrCreateDeviceId(appContext)
        _devices.value = db.ecosystemDao().getDevicesForUser(activeUserId)
            .filter { it.deviceId != myId }
            .map { entity ->
                val meta = runtimeMetaByDeviceId[entity.deviceId]
                val revoked = entity.deviceId in revokedDeviceIds
                val disconnected = entity.deviceId in disconnectedDeviceIds
                entity.toModel().copy(
                    osVersion = meta?.first.orEmpty(),
                    permissionsSummary = meta?.second.orEmpty(),
                    isRevoked = revoked,
                    isOnline = if (revoked || disconnected) false else entity.isOnline,
                    connectionStatusLabel = when {
                        revoked -> "Revoked"
                        disconnected -> "Disconnected"
                        !meta?.third.isNullOrBlank() -> meta!!.third
                        entity.isOnline -> "Connected · ${entity.transportMode}"
                        else -> "Offline"
                    }
                )
            }
    }

    fun refreshSteamStatus() {
        val pm = appContext.packageManager
        val steamLinkInstalled = isPackageInstalled(pm, "com.valvesoftware.steamlink")
        val steamMobileInstalled = isPackageInstalled(pm, "com.valvesoftware.android.steam.community")
        val pcSteam = _devices.value.any { it.steamDetected && it.isOnline }
        _steamStatus.value = SteamCompanionStatus(
            steamMobileInstalled = steamMobileInstalled,
            steamLinkInstalled = steamLinkInstalled,
            pairedPcSteamDetected = pcSteam
        )
    }

    fun launchSteamLinkOrPlayStore(): Result<String> {
        val pm = appContext.packageManager
        val targetPkg = listOf("com.valvesoftware.steamlink", "com.valvesoftware.android.steam.community")
            .firstOrNull { isPackageInstalled(pm, it) }
        return if (targetPkg != null) {
            val intent = pm.getLaunchIntentForPackage(targetPkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent != null) {
                appContext.startActivity(intent)
                Result.success("Opened $targetPkg")
            } else {
                Result.failure(IllegalStateException("Steam app installed but has no launcher entry."))
            }
        } else {
            Result.failure(IllegalStateException("Steam Link is not installed on this Android device."))
        }
    }

    suspend fun createPairingCode(): Result<SwiftPairingSession> = withContext(Dispatchers.IO) {
        val uid = activeUserId
        val digits = (100_000 + rng.nextInt(900_000)).toString()
        val now = System.currentTimeMillis()
        val exp = now + PAIRING_TTL_MS
        val localIp = resolveLocalIpv4().ifBlank { "127.0.0.1" }
        val codeId = UUID.randomUUID().toString()
        val phonePort = SwiftPhoneLanAgent.status.value.boundPort.takeIf { it > 0 } ?: DEFAULT_PHONE_AGENT_PORT
        val qrPayload = "swift://pair?code=$digits&id=$codeId&uid=$uid&host=$localIp&port=$phonePort&exp=$exp"

        val session = SwiftPairingSession(
            codeId = codeId,
            sixDigitCode = digits,
            qrPayload = qrPayload,
            localEndpointHint = "$localIp:$phonePort",
            expiresAtMs = exp,
            used = false
        )
        _activePairing.value = session

        val fs = firestore
        if (fs != null && uid != "guest") {
            try {
                val payload = mapOf(
                    "userId" to uid,
                    "code" to digits,
                    "initiatorDeviceId" to SwiftPhoneLanAgent.getOrCreateDeviceId(appContext),
                    "initiatorName" to SwiftPhoneLanAgent.getAliasName(appContext),
                    "lanHint" to "$localIp:$phonePort",
                    "consumed" to false,
                    "expiresAtMs" to exp,
                    "createdAt" to Timestamp(Date(now))
                )
                fs.collection("users").document(uid)
                    .collection("pairingCodes").document(codeId)
                    .set(payload)
                    .await()
            } catch (e: Exception) {
                Log.w(TAG, "Pairing code cloud write deferred: ${e.message}")
            }
        }
        Result.success(session)
    }

    /**
     * Pairs either with a Windows PC Companion (`57420`, POST `/swift/pair`) OR with a peer
     * Android SWIFT Phone (`57421`, GET `/swift/phone/status`).
     * Automatically sanitizes pasted `ip:port` strings so `57420:57420` never occurs.
     */
    suspend fun pairByLanEndpoint(
        hostIp: String,
        port: Int = DEFAULT_LAN_PORT,
        sixDigitCode: String = "",
        aliasName: String = ""
    ): Result<SwiftPairedDevice> = withContext(Dispatchers.IO) {
        val (cleanIp, effectivePort) = parseHostAndPort(hostIp, port)
        val cleanCode = sixDigitCode.trim()
        if (cleanIp.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Enter the target LAN IP address."))
        }

        // Peer Android phone detection when targeting port 57421 or empty code
        if (effectivePort == DEFAULT_PHONE_AGENT_PORT || cleanCode.isBlank()) {
            val phoneProbe = probePeerPhoneEndpoint(cleanIp, effectivePort, aliasName)
            if (phoneProbe.isSuccess) {
                return@withContext phoneProbe
            }
            if (cleanCode.length != 6) {
                return@withContext Result.failure(
                    IllegalStateException("Enter the 6-digit pairing code for Windows PC ($DEFAULT_LAN_PORT), or ensure target Android phone agent is active on $cleanIp:$effectivePort.")
                )
            }
        }

        if (cleanCode.length != 6) {
            return@withContext Result.failure(IllegalArgumentException("Enter the 6-digit pairing code displayed by the companion."))
        }

        try {
            val lockSnap = SwiftLockStateCoordinator.refreshState(appContext)
            val agentStatus = SwiftPhoneLanAgent.status.value
            val phoneLocalIp = resolveLocalIpv4().ifBlank { "127.0.0.1" }
            val reqJson = JSONObject().apply {
                put("code", cleanCode)
                put("userId", activeUserId)
                put("deviceId", SwiftPhoneLanAgent.getOrCreateDeviceId(appContext))
                put("deviceName", "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".trim())
                put("aliasName", SwiftPhoneLanAgent.getAliasName(appContext))
                put("localIp", phoneLocalIp)
                put("phonePort", agentStatus.boundPort)
                put("batteryPercent", lockSnap.batteryPercent)
                put("isScreenOn", lockSnap.isScreenOn)
                put("isDeviceLocked", lockSnap.isDeviceLocked)
                put("platform", "android")
                put("appVersion", BuildConfig.VERSION_NAME)
            }.toString()

            val t0 = System.currentTimeMillis()
            val resp = executeLanHttp(
                method = "POST",
                host = cleanIp,
                port = effectivePort,
                path = "/swift/pair",
                bodyBytes = reqJson.toByteArray(Charsets.UTF_8),
                headers = mapOf("Content-Type" to "application/json; charset=utf-8")
            )
            if (resp.code !in 200..299) {
                return@withContext Result.failure(IllegalStateException("Companion rejected pairing HTTP ${resp.code}"))
            }
            val rtt = (System.currentTimeMillis() - t0).toInt().coerceAtLeast(1)
            val json = JSONObject(resp.body.ifBlank { "{}" })
            val devName = json.optString("deviceName", "Windows PC")
            val device = SwiftPairedDevice(
                deviceId = json.optString("deviceId", "pc_${cleanIp.replace('.', '_')}"),
                deviceName = devName,
                aliasName = aliasName.ifBlank { devName },
                platform = json.optString("platform", "windows").lowercase(Locale.ROOT),
                osVersion = json.optString("osVersion", "Windows"),
                appVersion = json.optString("appVersion", BuildConfig.VERSION_NAME),
                localIp = cleanIp,
                lanPort = effectivePort,
                transportMode = SwiftConnectionTransportMode.LAN_DIRECT,
                isOnline = true,
                steamDetected = json.optBoolean("steamDetected", false),
                connectionLatencyMs = rtt,
                connectionStatusLabel = "Connected · LAN",
                lastSeenAt = System.currentTimeMillis()
            )
            disconnectedDeviceIds.remove(device.deviceId)
            revokedDeviceIds.remove(device.deviceId)
            saveDevice(device)
            Result.success(device)
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Could not reach SWIFT Companion at $cleanIp:$effectivePort (${e.message})"))
        }
    }

    private suspend fun probePeerPhoneEndpoint(
        ip: String,
        port: Int,
        aliasName: String
    ): Result<SwiftPairedDevice> = withContext(Dispatchers.IO) {
        try {
            val (cleanIp, effectivePort) = parseHostAndPort(ip, port)
            val t0 = System.currentTimeMillis()
            val resp = executeLanHttp("GET", cleanIp, effectivePort, "/swift/phone/status")
            if (resp.code !in 200..299) {
                return@withContext Result.failure(IllegalStateException("Peer phone returned HTTP ${resp.code}"))
            }
            val rtt = (System.currentTimeMillis() - t0).toInt().coerceAtLeast(1)
            val json = JSONObject(resp.body.ifBlank { "{}" })
            val rawName = json.optString("deviceName", "Android Phone")
            val remoteAlias = json.optString("aliasName", rawName)
            val device = SwiftPairedDevice(
                deviceId = json.optString("deviceId", "android_${cleanIp.replace('.', '_')}"),
                deviceName = rawName,
                aliasName = aliasName.ifBlank { remoteAlias },
                platform = "android",
                osVersion = "Android",
                appVersion = json.optString("appVersion", BuildConfig.VERSION_NAME),
                localIp = cleanIp,
                lanPort = json.optInt("phonePort", effectivePort),
                transportMode = SwiftConnectionTransportMode.LAN_DIRECT,
                isOnline = true,
                batteryPercent = json.optInt("batteryPercent", -1),
                isScreenOn = json.optBoolean("isScreenOn", true),
                isDeviceLocked = json.optBoolean("isDeviceLocked", false),
                capabilitiesCsv = json.optString("capabilitiesCsv", ""),
                connectionLatencyMs = rtt,
                connectionStatusLabel = "Connected · LAN",
                lastSeenAt = System.currentTimeMillis()
            )
            disconnectedDeviceIds.remove(device.deviceId)
            revokedDeviceIds.remove(device.deviceId)
            saveDevice(device)
            Result.success(device)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun renameDeviceAlias(deviceId: String, newAlias: String): Boolean = withContext(Dispatchers.IO) {
        val clean = newAlias.trim().take(48)
        if (clean.isBlank()) return@withContext false
        val myId = SwiftPhoneLanAgent.getOrCreateDeviceId(appContext)
        if (deviceId == myId) {
            SwiftPhoneLanAgent.setAliasName(appContext, clean)
            registerCurrentAndroidDevice("rename")
            return@withContext true
        }
        val existing = _devices.value.firstOrNull { it.deviceId == deviceId } ?: return@withContext false
        val updated = existing.copy(aliasName = clean)
        saveDevice(updated)
        if (updated.platform.equals("android", true) && updated.isOnline && !updated.isRevoked) {
            runCatching { sendRemoteCommand(updated, "rename_alias", updated.aliasName) }
        }
        true
    }

    suspend fun connectDevice(deviceId: String): Result<SwiftPairedDevice> = withContext(Dispatchers.IO) {
        val target = _devices.value.firstOrNull { it.deviceId == deviceId }
            ?: return@withContext Result.failure(IllegalArgumentException("Device not found."))
        if (target.isRevoked) {
            return@withContext Result.failure(IllegalStateException("${target.displayLabel()} access is revoked. Restore access first."))
        }
        disconnectedDeviceIds.remove(deviceId)
        val pingRes = pingSingleDevice(target)
        val connected = if (pingRes.isOnline) {
            pingRes.copy(connectionStatusLabel = "Connected · ${pingRes.transportMode.label}")
        } else {
            val fs = firestore
            if (fs != null && activeUserId != "guest") {
                target.copy(
                    isOnline = true,
                    transportMode = SwiftConnectionTransportMode.CLOUD_RELAYED,
                    connectionStatusLabel = "Cloud Relay Ready"
                )
            } else {
                target.copy(isOnline = false, connectionStatusLabel = "Offline")
            }
        }
        runtimeMetaByDeviceId[deviceId] = Triple(connected.osVersion, connected.permissionsSummary, connected.connectionStatusLabel)
        db.ecosystemDao().upsertDevice(connected.toEntity(activeUserId))
        reloadLocal()
        Result.success(connected)
    }

    suspend fun disconnectDevice(deviceId: String) = withContext(Dispatchers.IO) {
        disconnectedDeviceIds.add(deviceId)
        val current = _devices.value.firstOrNull { it.deviceId == deviceId } ?: return@withContext
        val updated = current.copy(
            isOnline = false,
            transportMode = SwiftConnectionTransportMode.OFFLINE,
            connectionStatusLabel = "Disconnected"
        )
        runtimeMetaByDeviceId[deviceId] = Triple(updated.osVersion, updated.permissionsSummary, "Disconnected")
        db.ecosystemDao().upsertDevice(updated.toEntity(activeUserId))
        reloadLocal()
    }

    suspend fun revokeDevice(deviceId: String) = withContext(Dispatchers.IO) {
        revokedDeviceIds.add(deviceId)
        val fs = firestore
        if (fs != null && activeUserId != "guest") {
            runCatching {
                fs.collection("users").document(activeUserId)
                    .collection("devices").document(deviceId)
                    .set(
                        mapOf(
                            "isRevoked" to true,
                            "isOnline" to false,
                            "transportMode" to "OFFLINE",
                            "updatedAt" to Timestamp(Date())
                        ),
                        SetOptions.merge()
                    ).await()
            }
        }
        reloadLocal()
    }

    suspend fun restoreDeviceAccess(deviceId: String) = withContext(Dispatchers.IO) {
        revokedDeviceIds.remove(deviceId)
        disconnectedDeviceIds.remove(deviceId)
        val myId = SwiftPhoneLanAgent.getOrCreateDeviceId(appContext)
        if (deviceId == myId) _isCurrentDeviceRevoked.value = false
        val fs = firestore
        if (fs != null && activeUserId != "guest") {
            runCatching {
                fs.collection("users").document(activeUserId)
                    .collection("devices").document(deviceId)
                    .set(
                        mapOf(
                            "isRevoked" to false,
                            "updatedAt" to Timestamp(Date())
                        ),
                        SetOptions.merge()
                    ).await()
            }
        }
        reloadLocal()
    }

    /**
     * Automatically registers THIS Android device into /users/{uid}/devices/{deviceId}
     * upon Google Sign-In or session restore so Windows PC & sibling phones discover it
     * without manual IP/port/code setup.
     */
    suspend fun registerCurrentAndroidDevice(reason: String = "heartbeat") = withContext(Dispatchers.IO) {
        val fs = firestore ?: return@withContext
        if (activeUserId == "guest") return@withContext
        val myId = SwiftPhoneLanAgent.getOrCreateDeviceId(appContext)
        val lockSnap = SwiftLockStateCoordinator.refreshState(appContext)
        val capSnap = SwiftDeviceCapabilities.inspect(appContext)
        val agentStatus = SwiftPhoneLanAgent.status.value
        val localIp = resolveLocalIpv4().ifBlank { "" }
        val alias = SwiftPhoneLanAgent.getAliasName(appContext)
        val hwModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android Phone" }
        val port = agentStatus.boundPort.takeIf { it > 0 } ?: DEFAULT_PHONE_AGENT_PORT
        val perms = buildPermissionsSummary(capSnap)
        val caps = buildCapabilitiesCsv(capSnap)

        val currentRevoked = runCatching {
            val snap = fs.collection("users").document(activeUserId).collection("devices").document(myId).get().await()
            snap.getBoolean("isRevoked") == true
        }.getOrDefault(_isCurrentDeviceRevoked.value)
        _isCurrentDeviceRevoked.value = currentRevoked

        val nowTs = Timestamp(Date())
        val sigPayload = JSONObject().apply {
            put("aliasName", alias)
            put("deviceModel", hwModel)
            put("isScreenOn", lockSnap.isScreenOn)
            put("isDeviceLocked", lockSnap.isDeviceLocked)
            put("batteryPercent", lockSnap.batteryPercent)
            put("reason", reason)
        }.toString()

        val payload = hashMapOf<String, Any>(
            "userId" to activeUserId,
            "deviceName" to hwModel.take(100),
            "aliasName" to alias.take(100),
            "platform" to "ANDROID",
            "osVersion" to "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "transportMode" to if (currentRevoked) "OFFLINE" else if (localIp.isNotBlank()) "LAN_DIRECT" else "FIRESTORE_RELAYED",
            "lanEndpoint" to if (localIp.isNotBlank()) "$localIp:$port" else "",
            "appVersion" to BuildConfig.VERSION_NAME,
            "batteryPercent" to lockSnap.batteryPercent.coerceIn(-1, 100),
            "capabilitiesCsv" to caps.take(500),
            "permissionsSummary" to perms.take(500),
            "isOnline" to !currentRevoked,
            "isRevoked" to currentRevoked,
            "lastSignalPayload" to sigPayload,
            "lastSeenAt" to nowTs,
            "updatedAt" to nowTs
        )
        runCatching {
            fs.collection("users").document(activeUserId)
                .collection("devices").document(myId)
                .set(payload, SetOptions.merge())
                .await()
            _thisDevice.value = SwiftPairedDevice(
                deviceId = myId,
                deviceName = hwModel,
                aliasName = alias,
                platform = "android",
                osVersion = "Android ${Build.VERSION.RELEASE}",
                appVersion = BuildConfig.VERSION_NAME,
                localIp = localIp,
                lanPort = port,
                transportMode = if (localIp.isNotBlank()) SwiftConnectionTransportMode.LAN_DIRECT else SwiftConnectionTransportMode.CLOUD_RELAYED,
                isOnline = !currentRevoked,
                isRevoked = currentRevoked,
                batteryPercent = lockSnap.batteryPercent,
                isScreenOn = lockSnap.isScreenOn,
                isDeviceLocked = lockSnap.isDeviceLocked,
                capabilitiesCsv = caps,
                permissionsSummary = perms,
                connectionStatusLabel = if (currentRevoked) "Revoked" else "Connected to Account",
                isCurrentDevice = true
            )
            _cloudSyncStatus.value = if (currentRevoked) "This phone access revoked" else "Cloud Account Sync Active"
        }.onFailure {
            Log.w(TAG, "Auto-register Android device deferred: ${it.message}")
        }
    }

    suspend fun markCurrentDeviceOffline() = withContext(Dispatchers.IO) {
        val fs = firestore ?: return@withContext
        if (activeUserId == "guest") return@withContext
        val myId = SwiftPhoneLanAgent.getOrCreateDeviceId(appContext)
        runCatching {
            fs.collection("users").document(activeUserId)
                .collection("devices").document(myId)
                .set(
                    mapOf(
                        "isOnline" to false,
                        "transportMode" to "OFFLINE",
                        "updatedAt" to Timestamp(Date())
                    ),
                    SetOptions.merge()
                ).await()
        }
        stopCloudListeners()
    }

    fun startCloudListeners(userId: String) {
        val fs = firestore ?: return
        if (userId.isBlank() || userId == "guest") return
        stopCloudListeners()
        val myId = SwiftPhoneLanAgent.getOrCreateDeviceId(appContext)

        devicesListener = fs.collection("users").document(userId)
            .collection("devices")
            .addSnapshotListener { snap, err ->
                if (err != null || snap == null) {
                    if (err != null) _cloudSyncStatus.value = "Sync reconnect (${err.code.name})"
                    return@addSnapshotListener
                }
                ioScope.launch {
                    val myDoc = snap.documents.firstOrNull { it.id == myId }
                    if (myDoc != null) {
                        val revoked = myDoc.getBoolean("isRevoked") == true
                        _isCurrentDeviceRevoked.value = revoked
                        val cloudAlias = myDoc.getString("aliasName").orEmpty()
                        if (cloudAlias.isNotBlank() && cloudAlias != SwiftPhoneLanAgent.getAliasName(appContext)) {
                            SwiftPhoneLanAgent.setAliasName(appContext, cloudAlias)
                        }
                    }
                    ingestCloudDeviceDocuments(snap.documents, myId)
                }
            }

        commandsListener = fs.collection("users").document(userId)
            .collection("deviceCommands")
            .whereEqualTo("targetDeviceId", myId)
            .addSnapshotListener { snap, err ->
                if (err != null || snap == null) return@addSnapshotListener
                for (doc in snap.documents) {
                    val status = doc.getString("status").orEmpty()
                    if (status != "PENDING") continue
                    val expiresAt = doc.getLong("expiresAtMs") ?: Long.MAX_VALUE
                    if (System.currentTimeMillis() > expiresAt) continue
                    if (!processedCommandIds.add(doc.id)) continue

                    val action = doc.getString("action").orEmpty()
                    val arg = doc.getString("arg").orEmpty()
                    ioScope.launch {
                        handleIncomingCloudCommand(fs, userId, doc.id, action, arg)
                    }
                }
            }
    }

    fun stopCloudListeners() {
        devicesListener?.remove()
        devicesListener = null
        commandsListener?.remove()
        commandsListener = null
    }

    private suspend fun handleIncomingCloudCommand(
        fs: FirebaseFirestore,
        userId: String,
        commandId: String,
        action: String,
        arg: String
    ) {
        val cmdRef = fs.collection("users").document(userId)
            .collection("deviceCommands").document(commandId)
        if (_isCurrentDeviceRevoked.value) {
            runCatching {
                cmdRef.set(
                    mapOf(
                        "status" to "REVOKED",
                        "resultMessage" to "Remote access was revoked for this phone.",
                        "updatedAt" to Timestamp(Date())
                    ),
                    SetOptions.merge()
                ).await()
            }
            return
        }

        runCatching {
            cmdRef.set(mapOf("status" to "RUNNING", "updatedAt" to Timestamp(Date())), SetOptions.merge()).await()
        }

        val execJson = SwiftPhoneLanAgent.executeIncomingCommand(appContext, action, arg)
        val ok = execJson.optBoolean("ok", false)
        val locked = execJson.optBoolean("locked", false) || execJson.optBoolean("requiresUnlock", false)
        val msg = execJson.optString("message", if (ok) "Executed $action" else "Failed")
        val finalStatus = when {
            ok -> "SUCCEEDED"
            locked -> "LOCKED_QUEUED"
            else -> "FAILED"
        }

        // Keep resultPayloadJson cleanly under 240 KB so Firestore rules <= 250000 never reject
        val safePayload = JSONObject().apply {
            put("ok", ok)
            put("locked", locked)
            put("queuedForResume", execJson.optBoolean("queuedForResume", false))
            val b64 = execJson.optString("imageBase64", "")
            if (b64.isNotBlank() && b64.length <= 220_000) {
                put("imageBase64", b64)
            } else if (b64.isNotBlank()) {
                put("imageTruncated", true)
            }
        }.toString()

        runCatching {
            cmdRef.set(
                mapOf(
                    "status" to finalStatus,
                    "resultMessage" to msg.take(1900),
                    "resultPayloadJson" to safePayload,
                    "updatedAt" to Timestamp(Date())
                ),
                SetOptions.merge()
            ).await()
        }
    }

    private suspend fun ingestCloudDeviceDocuments(docs: List<com.google.firebase.firestore.DocumentSnapshot>, myId: String) {
        for (doc in docs) {
            if (doc.id == myId) continue
            val endpoint = doc.getString("lanEndpoint").orEmpty()
            val (ip, defaultPortFallback) = parseHostAndPort(
                endpoint,
                if (doc.getString("platform").equals("ANDROID", true)) DEFAULT_PHONE_AGENT_PORT else DEFAULT_LAN_PORT
            )
            val platform = doc.getString("platform")?.lowercase(Locale.ROOT).orEmpty().ifBlank { "windows" }
            val sigJson = runCatching { JSONObject(doc.getString("lastSignalPayload").orEmpty()) }.getOrNull()
            val revoked = doc.getBoolean("isRevoked") == true
            if (revoked) revokedDeviceIds.add(doc.id) else revokedDeviceIds.remove(doc.id)

            val lastSeenMs = doc.getTimestamp("lastSeenAt")?.toDate()?.time
                ?: doc.getTimestamp("updatedAt")?.toDate()?.time
                ?: 0L
            val freshInCloud = doc.getBoolean("isOnline") == true && (System.currentTimeMillis() - lastSeenMs) < 120_000L
            val lanAlive = if (!revoked && ip.isNotBlank() && doc.id !in disconnectedDeviceIds) {
                if (platform == "android") pingAndroidPeer(ip, defaultPortFallback) else pingLanDevice(ip, defaultPortFallback)
            } else false

            val osVer = doc.getString("osVersion").orEmpty()
            val permSum = doc.getString("permissionsSummary").orEmpty()
            val statusLabel = when {
                revoked -> "Revoked"
                doc.id in disconnectedDeviceIds -> "Disconnected"
                lanAlive -> "Connected · LAN"
                freshInCloud -> "Connected · Cloud Relay"
                else -> "Offline"
            }
            runtimeMetaByDeviceId[doc.id] = Triple(osVer, permSum, statusLabel)

            val device = SwiftPairedDevice(
                deviceId = doc.id,
                deviceName = doc.getString("deviceName").orEmpty().ifBlank { if (platform == "android") "Android Phone" else "Windows PC" },
                aliasName = doc.getString("aliasName").orEmpty().ifBlank { sigJson?.optString("aliasName").orEmpty() },
                platform = platform,
                osVersion = osVer,
                appVersion = doc.getString("appVersion").orEmpty().ifBlank { BuildConfig.VERSION_NAME },
                localIp = ip,
                lanPort = defaultPortFallback,
                transportMode = when {
                    revoked || doc.id in disconnectedDeviceIds -> SwiftConnectionTransportMode.OFFLINE
                    lanAlive -> SwiftConnectionTransportMode.LAN_DIRECT
                    freshInCloud -> SwiftConnectionTransportMode.CLOUD_RELAYED
                    else -> SwiftConnectionTransportMode.OFFLINE
                },
                isOnline = !revoked && doc.id !in disconnectedDeviceIds && (lanAlive || freshInCloud),
                isRevoked = revoked,
                batteryPercent = (doc.getLong("batteryPercent") ?: -1L).toInt(),
                isScreenOn = sigJson?.optBoolean("isScreenOn", true) ?: true,
                isDeviceLocked = sigJson?.optBoolean("isDeviceLocked", false) ?: false,
                capabilitiesCsv = doc.getString("capabilitiesCsv").orEmpty(),
                permissionsSummary = permSum,
                steamDetected = sigJson?.optBoolean("steamDetected", false) ?: false,
                connectionStatusLabel = statusLabel,
                lastSeenAt = lastSeenMs.takeIf { it > 0 } ?: System.currentTimeMillis()
            )
            db.ecosystemDao().upsertDevice(device.toEntity(activeUserId))
        }
        reloadLocal()
        refreshSteamStatus()
        _cloudSyncStatus.value = "Account Synced (${_devices.value.size} remote device(s))"
    }

    suspend fun pingAndRefreshAllDevices(): List<SwiftPairedDevice> = withContext(Dispatchers.IO) {
        val current = _devices.value
        val refreshed = current.map { dev -> async { pingSingleDevice(dev) } }.awaitAll()
        refreshed.forEach { db.ecosystemDao().upsertDevice(it.toEntity(activeUserId)) }
        reloadLocal()
        refreshSteamStatus()
        refreshed
    }

    private fun pingSingleDevice(dev: SwiftPairedDevice): SwiftPairedDevice {
        if (dev.isRevoked || dev.deviceId in revokedDeviceIds) {
            return dev.copy(isOnline = false, isRevoked = true, transportMode = SwiftConnectionTransportMode.OFFLINE, connectionStatusLabel = "Revoked")
        }
        if (dev.deviceId in disconnectedDeviceIds) {
            return dev.copy(isOnline = false, transportMode = SwiftConnectionTransportMode.OFFLINE, connectionStatusLabel = "Disconnected")
        }
        if (dev.localIp.isBlank()) {
            return dev.copy(
                isOnline = dev.transportMode == SwiftConnectionTransportMode.CLOUD_RELAYED,
                connectionStatusLabel = if (dev.transportMode == SwiftConnectionTransportMode.CLOUD_RELAYED) "Connected · Cloud Relay" else "Offline"
            )
        }
        return if (dev.platform.equals("android", true)) {
            refreshAndroidPeer(dev)
        } else {
            val t0 = System.currentTimeMillis()
            val alive = pingLanDevice(dev.localIp, dev.lanPort)
            val rtt = (System.currentTimeMillis() - t0).toInt().coerceAtLeast(1)
            val mode = when {
                alive -> SwiftConnectionTransportMode.LAN_DIRECT
                dev.transportMode == SwiftConnectionTransportMode.CLOUD_RELAYED -> SwiftConnectionTransportMode.CLOUD_RELAYED
                else -> SwiftConnectionTransportMode.OFFLINE
            }
            val label = when (mode) {
                SwiftConnectionTransportMode.LAN_DIRECT -> "Connected · LAN (${rtt}ms)"
                SwiftConnectionTransportMode.CLOUD_RELAYED -> "Connected · Cloud Relay"
                else -> "Offline"
            }
            runtimeMetaByDeviceId[dev.deviceId] = Triple(dev.osVersion, dev.permissionsSummary, label)
            dev.copy(
                isOnline = alive || mode == SwiftConnectionTransportMode.CLOUD_RELAYED,
                transportMode = mode,
                connectionLatencyMs = if (alive) rtt else dev.connectionLatencyMs,
                connectionStatusLabel = label,
                lastSeenAt = if (alive) System.currentTimeMillis() else dev.lastSeenAt
            )
        }
    }

    private fun refreshAndroidPeer(dev: SwiftPairedDevice): SwiftPairedDevice {
        return try {
            val (ip, port) = parseHostAndPort(dev.localIp, dev.lanPort)
            val t0 = System.currentTimeMillis()
            val resp = executeLanHttp("GET", ip, port, "/swift/phone/status")
            if (resp.code !in 200..299) {
                return dev.copy(isOnline = false, transportMode = SwiftConnectionTransportMode.OFFLINE, connectionStatusLabel = "Offline")
            }
            val rtt = (System.currentTimeMillis() - t0).toInt().coerceAtLeast(1)
            val json = JSONObject(resp.body.ifBlank { "{}" })
            val label = "Connected · LAN (${rtt}ms)"
            runtimeMetaByDeviceId[dev.deviceId] = Triple(dev.osVersion, dev.permissionsSummary, label)
            dev.copy(
                isOnline = true,
                transportMode = SwiftConnectionTransportMode.LAN_DIRECT,
                batteryPercent = json.optInt("batteryPercent", dev.batteryPercent),
                isScreenOn = json.optBoolean("isScreenOn", dev.isScreenOn),
                isDeviceLocked = json.optBoolean("isDeviceLocked", dev.isDeviceLocked),
                capabilitiesCsv = json.optString("capabilitiesCsv", dev.capabilitiesCsv),
                connectionLatencyMs = rtt,
                connectionStatusLabel = label,
                lastSeenAt = System.currentTimeMillis()
            )
        } catch (_: Exception) {
            val isCloud = dev.transportMode == SwiftConnectionTransportMode.CLOUD_RELAYED
            dev.copy(
                isOnline = isCloud,
                transportMode = if (isCloud) SwiftConnectionTransportMode.CLOUD_RELAYED else SwiftConnectionTransportMode.OFFLINE,
                connectionStatusLabel = if (isCloud) "Connected · Cloud Relay" else "Offline"
            )
        }
    }

    suspend fun saveDevice(device: SwiftPairedDevice) = withContext(Dispatchers.IO) {
        val (cleanIp, cleanPort) = parseHostAndPort(device.localIp, device.lanPort)
        val sanitized = device.copy(localIp = cleanIp, lanPort = cleanPort)
        if (sanitized.osVersion.isNotBlank() || sanitized.permissionsSummary.isNotBlank() || sanitized.connectionStatusLabel.isNotBlank()) {
            runtimeMetaByDeviceId[sanitized.deviceId] = Triple(
                sanitized.osVersion,
                sanitized.permissionsSummary,
                sanitized.connectionStatusLabel
            )
        }
        db.ecosystemDao().upsertDevice(sanitized.toEntity(activeUserId))
        val fs = firestore
        if (fs != null && activeUserId != "guest") {
            runCatching {
                val fsPlatform = when (sanitized.platform.lowercase(Locale.ROOT)) {
                    "android" -> "ANDROID"
                    "macos" -> "MACOS"
                    "linux" -> "LINUX"
                    else -> "WINDOWS"
                }
                val fsTransport = when (sanitized.transportMode) {
                    SwiftConnectionTransportMode.LAN_DIRECT -> "LAN_DIRECT"
                    SwiftConnectionTransportMode.WEBRTC_P2P -> "WEBRTC_P2P"
                    SwiftConnectionTransportMode.CLOUD_RELAYED -> "FIRESTORE_RELAYED"
                    SwiftConnectionTransportMode.OFFLINE -> "OFFLINE"
                }
                val now = Timestamp(Date())
                val endpoint = if (sanitized.localIp.isNotBlank()) "${sanitized.localIp}:${sanitized.lanPort}" else ""
                val signalJson = JSONObject().apply {
                    put("aliasName", sanitized.aliasName)
                    put("isScreenOn", sanitized.isScreenOn)
                    put("isDeviceLocked", sanitized.isDeviceLocked)
                    put("steamDetected", sanitized.steamDetected)
                }.toString()

                fs.collection("users").document(activeUserId)
                    .collection("devices").document(sanitized.deviceId)
                    .set(
                        mapOf(
                            "userId" to activeUserId,
                            "deviceName" to sanitized.displayLabel().take(100),
                            "aliasName" to sanitized.aliasName.ifBlank { sanitized.deviceName }.take(100),
                            "platform" to fsPlatform,
                            "transportMode" to fsTransport,
                            "lanEndpoint" to endpoint,
                            "appVersion" to sanitized.appVersion.take(40),
                            "batteryPercent" to sanitized.batteryPercent.coerceIn(-1, 100),
                            "capabilitiesCsv" to sanitized.capabilitiesCsv.take(500),
                            "isOnline" to sanitized.isOnline,
                            "isRevoked" to sanitized.isRevoked,
                            "lastSignalPayload" to signalJson,
                            "lastSeenAt" to Timestamp(Date(sanitized.lastSeenAt.coerceAtMost(System.currentTimeMillis()))),
                            "updatedAt" to now
                        ),
                        SetOptions.merge()
                    )
                    .await()
            }.onFailure {
                Log.w(TAG, "Cloud device save skipped: ${it.message}")
            }
        }
        reloadLocal()
        refreshSteamStatus()
    }

    suspend fun syncDevicesFromCloud() = withContext(Dispatchers.IO) {
        val fs = firestore ?: return@withContext
        if (activeUserId == "guest") return@withContext
        try {
            val myId = SwiftPhoneLanAgent.getOrCreateDeviceId(appContext)
            val snap = fs.collection("users").document(activeUserId)
                .collection("devices")
                .orderBy("lastSeenAt", Query.Direction.DESCENDING)
                .get()
                .await()
            ingestCloudDeviceDocuments(snap.documents, myId)
        } catch (e: Exception) {
            Log.w(TAG, "syncDevicesFromCloud failed: ${e.message}")
        }
    }

    suspend fun unpairDevice(deviceId: String) = withContext(Dispatchers.IO) {
        revokedDeviceIds.remove(deviceId)
        disconnectedDeviceIds.remove(deviceId)
        db.ecosystemDao().deleteDevice(activeUserId, deviceId)
        val fs = firestore
        if (fs != null && activeUserId != "guest") {
            runCatching {
                fs.collection("users").document(activeUserId)
                    .collection("devices").document(deviceId)
                    .delete().await()
            }
        }
        reloadLocal()
        refreshSteamStatus()
    }

    fun pingLanDevice(ip: String, port: Int): Boolean {
        val (cleanIp, cleanPort) = parseHostAndPort(ip, port)
        if (cleanIp.isBlank()) return false
        return try {
            executeLanHttp("GET", cleanIp, cleanPort, "/swift/ping").code in 200..299
        } catch (_: Exception) {
            false
        }
    }

    fun pingAndroidPeer(ip: String, port: Int = DEFAULT_PHONE_AGENT_PORT): Boolean {
        val (cleanIp, cleanPort) = parseHostAndPort(ip, port)
        if (cleanIp.isBlank()) return false
        return try {
            executeLanHttp("GET", cleanIp, cleanPort, "/swift/phone/ping").code in 200..299
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Resolves 1 or more devices from natural phrases such as:
     * - "all phones", "all three phones", "all devices", "every phone"
     * - "first phone", "phone 1", "second phone", "phone 2", "third phone", "phone 3"
     * - "gaming phone", "backup phone", or exact/partial custom alias & device name
     */
    fun resolveTargetDevices(
        query: String,
        platformFilter: String? = null,
        candidatePool: List<SwiftPairedDevice> = _devices.value
    ): List<SwiftPairedDevice> {
        val pool = if (platformFilter != null) {
            candidatePool.filter { it.platform.equals(platformFilter, ignoreCase = true) }
        } else {
            candidatePool
        }
        if (pool.isEmpty()) return emptyList()

        val lower = query.lowercase(Locale.ROOT)
        if (lower.contains("all phones") || lower.contains("all three") || lower.contains("all 3") ||
            lower.contains("all my phones") || lower.contains("every phone") || lower.contains("all devices") ||
            lower.contains("both phones")
        ) {
            return pool
        }

        // Ordinal resolution ("phone 1", "second phone", "3rd phone")
        val ordinalIdx = when {
            lower.contains("phone 1") || lower.contains("phone one") || lower.contains("first phone") || lower.contains("1st phone") -> 0
            lower.contains("phone 2") || lower.contains("phone two") || lower.contains("second phone") || lower.contains("2nd phone") -> 1
            lower.contains("phone 3") || lower.contains("phone three") || lower.contains("third phone") || lower.contains("3rd phone") -> 2
            lower.contains("phone 4") || lower.contains("phone four") || lower.contains("fourth phone") -> 3
            else -> -1
        }
        val byAliasOrName = pool.filter { d ->
            val a = d.aliasName.lowercase(Locale.ROOT)
            val n = d.deviceName.lowercase(Locale.ROOT)
            (a.isNotBlank() && lower.contains(a)) || (n.isNotBlank() && lower.contains(n))
        }
        if (byAliasOrName.isNotEmpty()) return byAliasOrName

        if (ordinalIdx >= 0 && ordinalIdx < pool.size) {
            return listOf(pool[ordinalIdx])
        }

        return emptyList()
    }

    /**
     * Dispatches an action across 1 or multiple target devices in parallel and returns
     * an honest per-device verification report (explicitly distinguishing succeeded vs locked vs offline).
     */
    suspend fun executeMultiDeviceCommand(
        targets: List<SwiftPairedDevice>,
        action: String,
        arg: String = ""
    ): MultiDeviceDispatchSummary = withContext(Dispatchers.IO) {
        val outcomes = targets.map { dev ->
            async {
                dispatchSingleDetailed(dev, action, arg)
            }
        }.awaitAll()

        val summary = MultiDeviceDispatchSummary(
            action = action,
            totalTargeted = targets.size,
            succeededCount = outcomes.count { it.ok },
            lockedCount = outcomes.count { it.isLocked },
            failedCount = outcomes.count { !it.ok && !it.isLocked },
            outcomes = outcomes
        )
        _lastMultiDeviceReport.value = summary
        summary
    }

    private suspend fun dispatchSingleDetailed(
        device: SwiftPairedDevice,
        action: String,
        arg: String
    ): DeviceDispatchResult {
        if (device.isRevoked || device.deviceId in revokedDeviceIds) {
            return DeviceDispatchResult(
                deviceId = device.deviceId,
                deviceLabel = device.displayLabel(),
                ok = false,
                message = "Access revoked for ${device.displayLabel()}. Restore access in My SWIFT Devices."
            )
        }
        if (device.deviceId in disconnectedDeviceIds) {
            return DeviceDispatchResult(
                deviceId = device.deviceId,
                deviceLabel = device.displayLabel(),
                ok = false,
                isOffline = true,
                message = "${device.displayLabel()} is disconnected. Tap Connect first."
            )
        }
        if (!device.allowRemoteControl) {
            return DeviceDispatchResult(
                deviceId = device.deviceId,
                deviceLabel = device.displayLabel(),
                ok = false,
                message = "Remote control permission disabled for ${device.displayLabel()}."
            )
        }

        val isAndroid = device.platform.equals("android", true)
        val endpoint = if (isAndroid) "/swift/phone/command" else "/swift/command"
        val (cleanIp, cleanPort) = parseHostAndPort(device.localIp, device.lanPort)

        if (cleanIp.isNotBlank()) {
            try {
                val payload = JSONObject().apply {
                    put("action", action)
                    put("arg", arg)
                    put("timestamp", System.currentTimeMillis())
                }.toString()
                val resp = executeLanHttp(
                    method = "POST",
                    host = cleanIp,
                    port = cleanPort,
                    path = endpoint,
                    bodyBytes = payload.toByteArray(Charsets.UTF_8),
                    headers = mapOf("Content-Type" to "application/json; charset=utf-8")
                )
                val raw = resp.body.ifBlank { "{}" }
                val json = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
                val ok = (resp.code in 200..299) && json.optBoolean("ok", resp.code in 200..299)
                val locked = json.optBoolean("locked", false)
                val queued = json.optBoolean("queuedForResume", false)
                val msg = json.optString("message", if (ok) "Executed $action on ${device.displayLabel()}" else "HTTP ${resp.code}")
                if (locked) {
                    db.ecosystemDao().upsertDevice(device.copy(isDeviceLocked = true, isOnline = true).toEntity(activeUserId))
                }
                return DeviceDispatchResult(
                    deviceId = device.deviceId,
                    deviceLabel = device.displayLabel(),
                    ok = ok,
                    isLocked = locked,
                    queuedForUnlock = queued,
                    message = msg
                )
            } catch (e: Exception) {
                Log.w(TAG, "LAN dispatch failed for ${device.displayLabel()}: ${e.message}")
            }
        }

        val fs = firestore
        if (fs != null && activeUserId != "guest") {
            return dispatchViaFirestoreRelay(fs, device, action, arg)
        }

        return DeviceDispatchResult(
            deviceId = device.deviceId,
            deviceLabel = device.displayLabel(),
            ok = false,
            isOffline = true,
            message = "${device.displayLabel()} is offline or unreachable on LAN."
        )
    }

    private suspend fun dispatchViaFirestoreRelay(
        fs: FirebaseFirestore,
        device: SwiftPairedDevice,
        action: String,
        arg: String
    ): DeviceDispatchResult {
        val cmdId = "cmd_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val myId = SwiftPhoneLanAgent.getOrCreateDeviceId(appContext)
        val myAlias = SwiftPhoneLanAgent.getAliasName(appContext)
        val nowTs = Timestamp(Date())
        val cmdRef = fs.collection("users").document(activeUserId)
            .collection("deviceCommands").document(cmdId)

        return try {
            cmdRef.set(
                mapOf(
                    "userId" to activeUserId,
                    "targetDeviceId" to device.deviceId,
                    "targetDeviceName" to device.displayLabel().take(100),
                    "sourceDeviceId" to myId,
                    "sourceDeviceName" to myAlias.take(100),
                    "action" to action.take(80),
                    "arg" to arg.take(2000),
                    "status" to "PENDING",
                    "expiresAtMs" to (System.currentTimeMillis() + 60_000L),
                    "createdAt" to nowTs,
                    "updatedAt" to nowTs
                )
            ).await()

            val relayResult = withTimeoutOrNull(9_000L) {
                suspendCancellableCoroutine<DeviceDispatchResult> { cont ->
                    var reg: ListenerRegistration? = null
                    reg = cmdRef.addSnapshotListener { snap, err ->
                        if (err != null) {
                            reg?.remove()
                            if (cont.isActive) {
                                cont.resume(
                                    DeviceDispatchResult(
                                        deviceId = device.deviceId,
                                        deviceLabel = device.displayLabel(),
                                        ok = false,
                                        isOffline = true,
                                        message = "Cloud Relay error: ${err.message}"
                                    )
                                )
                            }
                            return@addSnapshotListener
                        }
                        if (snap == null || !snap.exists()) return@addSnapshotListener
                        val status = snap.getString("status").orEmpty()
                        if (status in setOf("SUCCEEDED", "LOCKED_QUEUED", "FAILED", "REJECTED", "REVOKED")) {
                            reg?.remove()
                            val msg = snap.getString("resultMessage").orEmpty().ifBlank { "Status: $status" }
                            if (cont.isActive) {
                                cont.resume(
                                    DeviceDispatchResult(
                                        deviceId = device.deviceId,
                                        deviceLabel = device.displayLabel(),
                                        ok = status == "SUCCEEDED",
                                        isLocked = status == "LOCKED_QUEUED",
                                        queuedForUnlock = status == "LOCKED_QUEUED",
                                        isOffline = false,
                                        message = msg
                                    )
                                )
                            }
                        }
                    }
                    cont.invokeOnCancellation { reg?.remove() }
                }
            }

            relayResult ?: DeviceDispatchResult(
                deviceId = device.deviceId,
                deviceLabel = device.displayLabel(),
                ok = false,
                isOffline = true,
                message = "Queued in Cloud Relay — ${device.displayLabel()} is offline or did not respond within 9s."
            )
        } catch (e: Exception) {
            DeviceDispatchResult(
                deviceId = device.deviceId,
                deviceLabel = device.displayLabel(),
                ok = false,
                isOffline = true,
                message = "Offline / unreachable: ${e.message}"
            )
        }
    }

    suspend fun sendRemoteCommand(
        device: SwiftPairedDevice,
        action: String,
        arg: String = ""
    ): Result<String> {
        val res = dispatchSingleDetailed(device, action, arg)
        return if (res.ok) Result.success(res.message) else Result.failure(IllegalStateException(res.message))
    }

    suspend fun sendFileToMultipleDevices(
        targets: List<SwiftPairedDevice>,
        file: File
    ): MultiDeviceDispatchSummary = withContext(Dispatchers.IO) {
        val outcomes = targets.map { dev ->
            async {
                sendFileToDevice(dev, file).fold(
                    onSuccess = { rec ->
                        DeviceDispatchResult(
                            deviceId = dev.deviceId,
                            deviceLabel = dev.displayLabel(),
                            ok = true,
                            message = "Sent ${rec.fileName} (${rec.totalBytes / 1024} KB, SHA-256 verified)"
                        )
                    },
                    onFailure = { err ->
                        DeviceDispatchResult(
                            deviceId = dev.deviceId,
                            deviceLabel = dev.displayLabel(),
                            ok = false,
                            isOffline = true,
                            message = err.message ?: "Transfer failed"
                        )
                    }
                )
            }
        }.awaitAll()

        MultiDeviceDispatchSummary(
            action = "file_transfer:${file.name}",
            totalTargeted = targets.size,
            succeededCount = outcomes.count { it.ok },
            lockedCount = outcomes.count { it.isLocked },
            failedCount = outcomes.count { !it.ok },
            outcomes = outcomes
        )
    }

    /**
     * Streams a local file with SHA-256 checksum to either a Windows PC (chunked)
     * or peer Android phone (`/swift/phone/transfer`).
     */
    suspend fun sendFileToDevice(
        device: SwiftPairedDevice,
        file: File
    ): Result<SwiftFileTransferRecord> = withContext(Dispatchers.IO) {
        if (!device.allowFileTransfer) {
            return@withContext Result.failure(IllegalStateException("File transfer permission is disabled for ${device.displayLabel()}."))
        }
        if (!file.exists() || !file.isFile) {
            return@withContext Result.failure(IllegalArgumentException("Source file does not exist."))
        }
        val fileDigest = computeFileSha256(file)
        val totalSize = file.length().coerceAtLeast(1L)
        val transferId = UUID.randomUUID().toString()
        var record = SwiftFileTransferRecord(
            id = transferId,
            targetDeviceId = device.deviceId,
            targetDeviceName = device.displayLabel(),
            direction = "outgoing",
            fileName = file.name,
            totalBytes = totalSize,
            transferredBytes = 0L,
            sha256 = fileDigest,
            status = SwiftTransferStatus.IN_PROGRESS,
            localPath = file.absolutePath
        )
        recordTransferState(record)

        if (device.localIp.isBlank()) {
            record = record.copy(
                status = SwiftTransferStatus.FAILED,
                errorMessage = "Device LAN IP unknown. Pair on Wi-Fi first.",
                updatedAt = System.currentTimeMillis()
            )
            recordTransferState(record)
            return@withContext Result.failure(IllegalStateException(record.errorMessage))
        }

        try {
            val startedMs = System.currentTimeMillis()
            val (cleanIp, cleanPort) = parseHostAndPort(device.localIp, device.lanPort)
            if (device.platform.equals("android", true)) {
                val allBytes = file.readBytes()
                val resp = executeLanHttp(
                    method = "POST",
                    host = cleanIp,
                    port = cleanPort,
                    path = "/swift/phone/transfer",
                    bodyBytes = allBytes,
                    headers = mapOf(
                        "X-Swift-File-Name" to file.name,
                        "X-Swift-Expected-Sha256" to fileDigest,
                        "Content-Type" to "application/octet-stream"
                    )
                )
                if (resp.code !in 200..299) {
                    throw IllegalStateException("${device.displayLabel()} rejected transfer (HTTP ${resp.code})")
                }
            } else {
                val totalChunks = ((file.length() + CHUNK_SIZE_BYTES - 1) / CHUNK_SIZE_BYTES).toInt().coerceAtLeast(1)
                RandomAccessFile(file, "r").use { raf ->
                    val buffer = ByteArray(CHUNK_SIZE_BYTES)
                    var sent = 0L
                    for (chunkIdx in 0 until totalChunks) {
                        val read = raf.read(buffer)
                        if (read <= 0) break
                        val chunkSlice = if (read == buffer.size) buffer else buffer.copyOf(read)
                        val resp = executeLanHttp(
                            method = "POST",
                            host = cleanIp,
                            port = cleanPort,
                            path = "/swift/transfer/chunk",
                            bodyBytes = chunkSlice,
                            headers = mapOf(
                                "X-Swift-Transfer-Id" to transferId,
                                "X-Swift-File-Name" to file.name,
                                "X-Swift-Chunk-Index" to chunkIdx.toString(),
                                "X-Swift-Total-Chunks" to totalChunks.toString(),
                                "X-Swift-Expected-Sha256" to fileDigest,
                                "Content-Type" to "application/octet-stream"
                            )
                        )
                        if (resp.code !in 200..299) {
                            throw IllegalStateException("PC rejected chunk #$chunkIdx (HTTP ${resp.code})")
                        }
                        sent += read
                        val elapsedSec = ((System.currentTimeMillis() - startedMs) / 1000.0).coerceAtLeast(0.1)
                        val speed = (sent / elapsedSec).toLong()
                        record = record.copy(
                            transferredBytes = sent,
                            speedBytesPerSec = speed,
                            status = if (sent >= file.length()) SwiftTransferStatus.VERIFYING else SwiftTransferStatus.IN_PROGRESS,
                            updatedAt = System.currentTimeMillis()
                        )
                        recordTransferState(record)
                    }
                }
            }

            record = record.copy(
                transferredBytes = file.length(),
                sha256Verified = true,
                status = SwiftTransferStatus.COMPLETED,
                updatedAt = System.currentTimeMillis()
            )
            recordTransferState(record)
            Result.success(record)
        } catch (e: Exception) {
            record = record.copy(
                status = SwiftTransferStatus.FAILED,
                errorMessage = e.message ?: "Transfer interrupted",
                updatedAt = System.currentTimeMillis()
            )
            recordTransferState(record)
            Result.failure(e)
        }
    }

    private suspend fun recordTransferState(record: SwiftFileTransferRecord) {
        val current = _transfers.value.toMutableList()
        val idx = current.indexOfFirst { it.id == record.id }
        if (idx >= 0) current[idx] = record else current.add(0, record)
        _transfers.value = current
        db.ecosystemDao().upsertTransfer(
            FileTransferEntity(
                id = record.id,
                userId = activeUserId,
                targetDeviceId = record.targetDeviceId,
                targetDeviceName = record.targetDeviceName,
                direction = record.direction,
                fileName = record.fileName,
                totalBytes = record.totalBytes,
                transferredBytes = record.transferredBytes,
                speedBytesPerSec = record.speedBytesPerSec,
                sha256 = record.sha256,
                sha256Verified = record.sha256Verified,
                status = record.status.code,
                localPath = record.localPath,
                errorMessage = record.errorMessage,
                createdAt = record.createdAt,
                updatedAt = record.updatedAt
            )
        )
    }

    internal fun computeFileSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val r = input.read(buf)
                if (r <= 0) break
                md.update(buf, 0, r)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun resolveLocalIpv4(): String {
        return try {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces != null && ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val host = addr.hostAddress.orEmpty()
                        if (host.startsWith("192.168.") || host.startsWith("10.") || host.startsWith("172.")) {
                            return host
                        }
                    }
                }
            }
            @Suppress("DEPRECATION")
            val wm = appContext.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val ipInt = wm?.connectionInfo?.ipAddress ?: 0
            if (ipInt != 0) {
                "${ipInt and 0xff}.${ipInt shr 8 and 0xff}.${ipInt shr 16 and 0xff}.${ipInt shr 24 and 0xff}"
            } else ""
        } catch (_: Exception) {
            ""
        }
    }

    /**
     * Private-LAN HTTP/1.1 transport:
     * - Allows local RFC1918 Wi-Fi / loopback communication to Windows PC (:57420) or peer Android (:57421)
     *   without disabling global TLS/HTTPS enforcement in network_security_config.xml.
     * - Rejects any non-private host from using cleartext HTTP.
     */
    private fun executeLanHttp(
        method: String,
        host: String,
        port: Int,
        path: String,
        bodyBytes: ByteArray = ByteArray(0),
        headers: Map<String, String> = emptyMap()
    ): LanHttpResponse {
        val (cleanHost, cleanPort) = parseHostAndPort(host, port)
        if (!isPrivateOrLoopbackHost(cleanHost)) {
            throw SecurityException("Cleartext HTTP blocked for non-LAN host: $cleanHost")
        }
        val sock = Socket()
        sock.connect(InetSocketAddress(cleanHost, cleanPort), 2_800)
        sock.soTimeout = 10_000
        return sock.use { s ->
            val headerSb = StringBuilder()
            headerSb.append("$method $path HTTP/1.1\r\n")
            headerSb.append("Host: $cleanHost:$cleanPort\r\n")
            headerSb.append("Connection: close\r\n")
            headers.forEach { (k, v) -> headerSb.append("$k: $v\r\n") }
            if (method == "POST" || bodyBytes.isNotEmpty()) {
                headerSb.append("Content-Length: ${bodyBytes.size}\r\n")
            }
            headerSb.append("\r\n")

            val out = s.getOutputStream()
            out.write(headerSb.toString().toByteArray(Charsets.US_ASCII))
            if (bodyBytes.isNotEmpty()) out.write(bodyBytes)
            out.flush()

            val input = BufferedInputStream(s.getInputStream())
            val headBuf = ByteArrayOutputStream()
            var state = 0
            while (true) {
                val b = input.read()
                if (b < 0) break
                headBuf.write(b)
                when (b) {
                    '\r'.code -> state = if (state == 0 || state == 2) state + 1 else 1
                    '\n'.code -> {
                        state = if (state == 1 || state == 3) state + 1 else 0
                        if (state == 4) break
                    }
                    else -> state = 0
                }
                if (headBuf.size() > 64 * 1024) break
            }
            val headText = headBuf.toByteArray().toString(Charsets.ISO_8859_1)
            val lines = headText.split("\r\n").filter { it.isNotEmpty() }
            val statusLine = lines.firstOrNull().orEmpty()
            val code = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: 500
            val respHeaders = mutableMapOf<String, String>()
            for (i in 1 until lines.size) {
                val colon = lines[i].indexOf(':')
                if (colon > 0) {
                    respHeaders[lines[i].substring(0, colon).trim().lowercase(Locale.ROOT)] =
                        lines[i].substring(colon + 1).trim()
                }
            }
            val contentLength = respHeaders["content-length"]?.toIntOrNull()?.coerceIn(0, 12 * 1024 * 1024)
            val bodyOut = ByteArrayOutputStream()
            if (contentLength != null) {
                val buf = ByteArray(8192)
                var remaining = contentLength
                while (remaining > 0) {
                    val r = input.read(buf, 0, minOf(buf.size, remaining))
                    if (r < 0) break
                    bodyOut.write(buf, 0, r)
                    remaining -= r
                }
            } else {
                val buf = ByteArray(8192)
                while (true) {
                    val r = input.read(buf)
                    if (r < 0) break
                    bodyOut.write(buf, 0, r)
                }
            }
            LanHttpResponse(code, bodyOut.toByteArray().toString(Charsets.UTF_8))
        }
    }

    private fun buildPermissionsSummary(s: SwiftDeviceCapabilitySnapshot): String {
        return listOf(
            if (s.accessibilityEnabled) "Accessibility ✓" else "Accessibility Off",
            if (s.notificationListenerEnabled) "Media/Notifs ✓" else "Media Off",
            if (s.micGranted) "Mic ✓" else "Mic Off",
            if (s.cameraGranted) "Camera ✓" else "Camera Off"
        ).joinToString(" · ")
    }

    private fun buildCapabilitiesCsv(s: SwiftDeviceCapabilitySnapshot): String {
        return listOfNotNull(
            "apps",
            "battery",
            "clipboard",
            "settings",
            "files",
            if (s.micGranted) "mic" else null,
            if (s.cameraGranted) "camera" else null,
            if (s.locationGranted) "location" else null,
            if (s.accessibilityEnabled) "accessibility" else null,
            if (s.notificationListenerEnabled) "notifications" else null
        ).joinToString(",")
    }

    private fun isPackageInstalled(pm: android.content.pm.PackageManager, pkg: String): Boolean {
        return try {
            pm.getPackageInfo(pkg, 0)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun PairedDeviceEntity.toModel() = SwiftPairedDevice(
        deviceId = deviceId,
        deviceName = deviceName,
        platform = platform,
        appVersion = appVersion,
        localIp = localIp,
        lanPort = lanPort,
        transportMode = SwiftConnectionTransportMode.fromCode(transportMode),
        isOnline = isOnline,
        allowRemoteControl = allowRemoteControl,
        allowFileTransfer = allowFileTransfer,
        allowScreenStream = allowScreenStream,
        steamDetected = steamDetected,
        pairedAt = pairedAt,
        lastSeenAt = lastSeenAt,
        aliasName = aliasName,
        batteryPercent = batteryPercent,
        isScreenOn = isScreenOn,
        isDeviceLocked = isDeviceLocked,
        capabilitiesCsv = capabilitiesCsv,
        connectionLatencyMs = connectionLatencyMs
    )

    private fun SwiftPairedDevice.toEntity(userId: String) = PairedDeviceEntity(
        deviceId = deviceId,
        userId = userId,
        deviceName = deviceName,
        platform = platform,
        appVersion = appVersion,
        localIp = localIp,
        lanPort = lanPort,
        transportMode = transportMode.code,
        isOnline = isOnline,
        allowRemoteControl = allowRemoteControl,
        allowFileTransfer = allowFileTransfer,
        allowScreenStream = allowScreenStream,
        steamDetected = steamDetected,
        pairedAt = pairedAt,
        lastSeenAt = lastSeenAt,
        aliasName = aliasName,
        batteryPercent = batteryPercent,
        isScreenOn = isScreenOn,
        isDeviceLocked = isDeviceLocked,
        capabilitiesCsv = capabilitiesCsv,
        connectionLatencyMs = connectionLatencyMs
    )
}

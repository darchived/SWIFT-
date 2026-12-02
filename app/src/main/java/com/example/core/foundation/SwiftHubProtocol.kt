package com.example.core.foundation

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

enum class HubConnectionState(val label: String) {
    DISCONNECTED("Direct LAN + Cloud"),
    CONNECTING("Connecting Hub..."),
    CONNECTED("Hub Relay Connected"),
    RECONNECTING("Reconnecting Hub...")
}

data class HubActionRequest(
    val id: String = "ha_${UUID.randomUUID().toString().take(8)}",
    val fromDeviceId: String,
    val fromDeviceName: String,
    val targetDeviceId: String,
    val action: String,
    val arg: String,
    val status: String = "PENDING", // PENDING, APPROVED, DECLINED, COMPLETED
    val createdAtMs: Long = System.currentTimeMillis()
)

data class HubRemoteDevice(
    val id: String,
    val name: String,
    val kind: String,
    val os: String,
    val version: String,
    val online: Boolean,
    val actions: List<String>
)

/**
 * Unified SWIFT Hub Relay Client & Cross-Device Protocol (adapted from nanoMuse `nanomuse/hub/` & `cloud/hub.py`).
 * Speaks outbound WebSocket `/v1/hub` frames (`hello`, `welcome`, `devices`, `call`, `result`, `event`, `handoff`, `ping`)
 * with exponential backoff recovery alongside Firestore + LAN Bridge discovery.
 */
object SwiftHubProtocol {

    private const val TAG = "SwiftHubProtocol"

    private val client = OkHttpClient.Builder()
        .pingInterval(25, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _connectionState = MutableStateFlow(HubConnectionState.DISCONNECTED)
    val connectionState: StateFlow<HubConnectionState> = _connectionState.asStateFlow()

    private val _hubDevices = MutableStateFlow<List<HubRemoteDevice>>(emptyList())
    val hubDevices: StateFlow<List<HubRemoteDevice>> = _hubDevices.asStateFlow()

    private val _pendingHandoffs = MutableStateFlow<List<HubActionRequest>>(emptyList())
    val pendingHandoffs: StateFlow<List<HubActionRequest>> = _pendingHandoffs.asStateFlow()

    @Volatile
    private var activeSocket: WebSocket? = null
    @Volatile
    private var configuredRelayWsUrl: String = ""
    @Volatile
    private var shouldStayConnected: Boolean = false
    @Volatile
    private var reconnectAttempt: Int = 0
    @Volatile
    private var currentBearerToken: String = ""
    @Volatile
    private var localHelloPayload: JSONObject? = null
    @Volatile
    private var onIncomingCallHandler: (suspend (callId: String, fromName: String, action: String, args: JSONObject) -> Pair<Boolean, String>)? = null

    fun setIncomingCallHandler(
        handler: suspend (callId: String, fromName: String, action: String, args: JSONObject) -> Pair<Boolean, String>
    ) {
        onIncomingCallHandler = handler
    }

    fun buildHelloFrame(
        deviceId: String,
        deviceName: String,
        osVersion: String,
        appVersion: String,
        actions: List<String>,
        authKey: String? = null
    ): JSONObject {
        return JSONObject().apply {
            put("type", "hello")
            if (!authKey.isNullOrBlank()) put("key", authKey)
            put("device", JSONObject().apply {
                put("id", deviceId)
                put("name", deviceName)
                put("kind", "phone")
                put("os", "Android $osVersion")
                put("version", appVersion)
                put("actions", JSONArray(actions))
            })
        }
    }

    fun buildCallFrame(
        callId: String = "c_${UUID.randomUUID().toString().take(8)}",
        targetDeviceId: String,
        action: String,
        args: JSONObject = JSONObject()
    ): JSONObject {
        return JSONObject().apply {
            put("type", "call")
            put("id", callId)
            put("to", targetDeviceId)
            put("action", action)
            put("args", args)
        }
    }

    fun buildResultFrame(
        callId: String,
        ok: Boolean,
        message: String
    ): JSONObject {
        return JSONObject().apply {
            put("type", "result")
            put("id", callId)
            put("ok", ok)
            if (ok) {
                put("body", JSONObject().apply { put("message", message) })
            } else {
                put("error", "execution_failed")
                put("message", message)
            }
        }
    }

    fun enqueueHandoffApproval(request: HubActionRequest) {
        _pendingHandoffs.value = (listOf(request) + _pendingHandoffs.value).take(20)
    }

    fun resolveHandoffApproval(requestId: String, approved: Boolean): HubActionRequest? {
        val hit = _pendingHandoffs.value.firstOrNull { it.id == requestId } ?: return null
        _pendingHandoffs.value = _pendingHandoffs.value.filterNot { it.id == requestId }
        val updated = hit.copy(status = if (approved) "APPROVED" else "DECLINED")
        if (approved) {
            sendCall(
                targetDeviceId = hit.targetDeviceId,
                action = hit.action,
                args = JSONObject().apply { put("arg", hit.arg) }
            )
        }
        return updated
    }

    fun connect(
        relayWsUrl: String,
        bearerToken: String,
        helloDeviceFrame: JSONObject
    ) {
        val cleanUrl = relayWsUrl.trim()
        if (!cleanUrl.startsWith("wss://") && !cleanUrl.startsWith("ws://localhost") && !cleanUrl.startsWith("ws://127.0.0.1")) {
            return
        }
        configuredRelayWsUrl = cleanUrl
        currentBearerToken = bearerToken
        localHelloPayload = helloDeviceFrame
        shouldStayConnected = true
        reconnectAttempt = 0
        openSocketNow()
    }

    fun disconnect() {
        shouldStayConnected = false
        activeSocket?.close(1000, "User disconnected")
        activeSocket = null
        _connectionState.value = HubConnectionState.DISCONNECTED
    }

    fun sendCall(targetDeviceId: String, action: String, args: JSONObject = JSONObject()): Boolean {
        val ws = activeSocket ?: return false
        val frame = buildCallFrame(targetDeviceId = targetDeviceId, action = action, args = args)
        return ws.send(frame.toString())
    }

    fun parseIncomingFrame(rawText: String): JSONObject? =
        runCatching { JSONObject(rawText) }.getOrNull()

    private fun openSocketNow() {
        val url = configuredRelayWsUrl
        if (url.isBlank() || !shouldStayConnected) return
        _connectionState.value = if (reconnectAttempt == 0) HubConnectionState.CONNECTING else HubConnectionState.RECONNECTING

        val reqBuilder = Request.Builder().url(url)
        if (currentBearerToken.isNotBlank()) {
            reqBuilder.addHeader("Authorization", "Bearer $currentBearerToken")
        }

        activeSocket?.cancel()
        activeSocket = client.newWebSocket(reqBuilder.build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                reconnectAttempt = 0
                localHelloPayload?.let { webSocket.send(it.toString()) }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val frame = parseIncomingFrame(text) ?: return
                when (frame.optString("type")) {
                    "welcome" -> {
                        _connectionState.value = HubConnectionState.CONNECTED
                        updateDeviceList(frame.optJSONArray("devices"))
                    }
                    "devices" -> updateDeviceList(frame.optJSONArray("devices"))
                    "call" -> {
                        val callId = frame.optString("id")
                        val action = frame.optString("action")
                        val fromObj = frame.optJSONObject("from")
                        val fromId = fromObj?.optString("id").orEmpty()
                        val fromName = fromObj?.optString("name").orEmpty().ifBlank { "Paired Device" }
                        val args = frame.optJSONObject("args") ?: JSONObject()
                        scope.launch {
                            val risk = SwiftSentinelGate.classifyRisk(action, args.optString("arg"))
                            if (risk == SentinelRiskLevel.CRITICAL) {
                                enqueueHandoffApproval(
                                    HubActionRequest(
                                        id = callId.ifBlank { "ha_${UUID.randomUUID().toString().take(8)}" },
                                        fromDeviceId = fromId,
                                        fromDeviceName = fromName,
                                        targetDeviceId = "local",
                                        action = action,
                                        arg = args.optString("arg")
                                    )
                                )
                                webSocket.send(buildResultFrame(callId, false, "Awaiting user approval on receiving device.").toString())
                            } else {
                                val handler = onIncomingCallHandler
                                val (ok, msg) = if (handler != null) {
                                    runCatching { handler(callId, fromName, action, args) }
                                        .getOrElse { false to (it.message ?: "Call failed") }
                                } else {
                                    false to "No local handler registered"
                                }
                                webSocket.send(buildResultFrame(callId, ok, msg).toString())
                            }
                        }
                    }
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                handleDisconnect()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.w(TAG, "Hub WebSocket notice: ${t.message}")
                handleDisconnect()
            }
        })
    }

    private fun handleDisconnect() {
        activeSocket = null
        if (!shouldStayConnected) {
            _connectionState.value = HubConnectionState.DISCONNECTED
            return
        }
        _connectionState.value = HubConnectionState.RECONNECTING
        val attempt = reconnectAttempt++
        val delayMs = (1_000L shl attempt.coerceAtMost(5)).coerceAtMost(30_000L)
        scope.launch {
            delay(delayMs)
            if (shouldStayConnected) openSocketNow()
        }
    }

    private fun updateDeviceList(arr: JSONArray?) {
        if (arr == null) return
        val list = buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val actArr = o.optJSONArray("actions")
                val actions = buildList {
                    if (actArr != null) {
                        for (j in 0 until actArr.length()) {
                            actArr.optString(j).takeIf { it.isNotBlank() }?.let(::add)
                        }
                    }
                }
                add(
                    HubRemoteDevice(
                        id = o.optString("id"),
                        name = o.optString("name"),
                        kind = o.optString("kind"),
                        os = o.optString("os"),
                        version = o.optString("version"),
                        online = o.optBoolean("online", true),
                        actions = actions
                    )
                )
            }
        }
        _hubDevices.value = list
    }
}

package com.example

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.SwiftConnectionTransportMode
import com.example.data.model.SwiftPairedDevice
import com.example.data.tools.DeviceToolUiBridge
import com.example.data.tools.SwiftAiToolBridge
import com.example.system.SwiftActionHistoryStore
import com.example.system.SwiftClipboardLocationAndMacroStore
import com.example.system.SwiftConnectManager
import com.example.system.SwiftDeviceCapabilities
import com.example.system.SwiftLockStateCoordinator
import com.example.system.SwiftPhoneLanAgent
import com.example.system.SwiftScannerAndWebEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SwiftRealDeviceAndMultiPhoneTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        SwiftActionHistoryStore.clearForTesting()
        SwiftLockStateCoordinator.clearPendingTasksForTesting()
    }

    @After
    fun tearDown() {
        SwiftPhoneLanAgent.stop()
        SwiftActionHistoryStore.clearForTesting()
        SwiftLockStateCoordinator.clearPendingTasksForTesting()
    }

    @Test
    fun aiToolBridge_registers47RealDeviceTools_andExecutesLocalDeviceApis() = runBlocking {
        val specs = SwiftAiToolBridge.allToolSpecs()
        val decls = SwiftAiToolBridge.geminiFunctionDeclarations()
        assertEquals(47, specs.size)
        assertEquals(47, decls.size)

        val names = specs.map { it.name }.toSet()
        listOf(
            "open_app", "take_screenshot", "start_screen_recording", "stop_screen_recording",
            "capture_photo", "record_audio", "find_file", "read_file", "save_file",
            "get_battery_status", "get_device_information", "read_clipboard", "write_clipboard",
            "wake_phone", "control_paired_phones",
            "inspect_ui_tree", "click_element", "navigate_system", "uninstall_app", "run_autonomous_ui_task",
            "fetch_webpage", "list_directory", "scan_wifi_networks", "scan_bluetooth_devices",
            "get_clipboard_history", "clear_clipboard_history", "get_location_history",
            "run_sandbox_script", "save_macro", "run_macro",
            "capture_app_state_snapshot", "compose_sms", "dial_phone", "hand_over_to_user"
        ).forEach { expected ->
            assertTrue("Missing tool spec '$expected'", expected in names)
        }
        assertNotNull(SwiftAiToolBridge.geminiTool())

        val capCtx = SwiftDeviceCapabilities.buildAiCapabilityContextBlock(app)
        assertTrue("Capability block must report dynamic version", capCtx.contains("SWIFT v${BuildConfig.VERSION_NAME}"))
        assertTrue(capCtx.contains("47"))
        assertFalse(capCtx.contains("SWIFT 3.1") || capCtx.contains("SWIFT v3.1"))

        val bat = SwiftAiToolBridge.executeByStringArgs(app, "get_battery_status", emptyMap())
        assertTrue(bat.ok)
        assertTrue(bat.message.contains("Battery", ignoreCase = true))

        val info = SwiftAiToolBridge.executeByStringArgs(app, "get_device_information", emptyMap())
        assertTrue(info.ok)
        assertTrue(info.message.contains("Storage:", ignoreCase = true))

        val clipWrite = SwiftAiToolBridge.executeByStringArgs(app, "write_clipboard", mapOf("text" to "SWIFT 3.2 Token"))
        assertTrue(clipWrite.ok)
        val clipRead = SwiftAiToolBridge.executeByStringArgs(app, "read_clipboard", emptyMap())
        assertTrue(clipRead.ok)
        assertTrue(clipRead.message.contains("SWIFT 3.2 Token"))

        val clipHist = SwiftAiToolBridge.executeByStringArgs(app, "get_clipboard_history", emptyMap())
        assertTrue(clipHist.ok)
        assertTrue(clipHist.message.contains("SWIFT 3.2 Token"))

        SwiftClipboardLocationAndMacroStore.recordLocation(app, 37.4220, -122.0841, 12f, "Mountain View")
        val locHist = SwiftAiToolBridge.executeByStringArgs(app, "get_location_history", emptyMap())
        assertTrue(locHist.ok)
        assertTrue(locHist.message.contains("37.42200"))

        val exprRes = SwiftAiToolBridge.executeByStringArgs(
            app,
            "run_sandbox_script",
            mapOf("language" to "expr", "script" to "x = 7; y = x * 6; print(y + 1)")
        )
        assertTrue(exprRes.ok)
        assertEquals("43", exprRes.message.trim())

        val sqlRes = SwiftAiToolBridge.executeByStringArgs(
            app,
            "run_sandbox_script",
            mapOf("language" to "sql", "script" to "CREATE TABLE notes(id INT, label TEXT); INSERT INTO notes VALUES (1, 'v32'); SELECT label FROM notes;")
        )
        assertTrue(sqlRes.ok)
        assertTrue(sqlRes.message.contains("v32"))

        val savedMacro = SwiftAiToolBridge.executeByStringArgs(
            app,
            "save_macro",
            mapOf("name" to "health_check", "commands" to "check my battery and check storage")
        )
        assertTrue(savedMacro.ok)
        val ranMacro = SwiftAiToolBridge.executeByStringArgs(app, "run_macro", mapOf("name" to "health_check"))
        assertTrue(ranMacro.ok)
        assertTrue(ranMacro.message.contains("Battery", ignoreCase = true))

        val (webOk, webOut) = SwiftScannerAndWebEngine.fetchWebpage("https://example.org/docs") { _ ->
            200 to "<html><head><title>SWIFT Docs</title></head><body><h1>Android 14 Guide</h1><p>Welcome to <a href=\"https://example.org/start\">Quickstart</a>.</p><script>bad()</script></body></html>"
        }
        assertTrue(webOk)
        assertTrue(webOut.contains("Title: SWIFT Docs"))
        assertTrue(webOut.contains("Android 14 Guide"))
        assertFalse(webOut.contains("bad()"))

        val dirList = SwiftAiToolBridge.executeByStringArgs(app, "list_directory", mapOf("path" to "swift"))
        assertTrue(dirList.ok)

        val snapRes = SwiftAiToolBridge.executeByStringArgs(app, "capture_app_state_snapshot", emptyMap())
        assertTrue(snapRes.ok)
        assertTrue(snapRes.message.contains("App-State Snapshot"))

        val saved = SwiftAiToolBridge.executeByStringArgs(
            app,
            "save_file",
            mapOf("file_name" to "device_check.txt", "file_data" to "Verified v3.2")
        )
        assertTrue(saved.ok)
        val read = SwiftAiToolBridge.executeByStringArgs(app, "read_file", mapOf("file_id" to "device_check.txt"))
        assertTrue(read.ok)
        assertTrue(read.message.contains("Verified v3.2"))

        val gatedUninstall = SwiftAiToolBridge.executeByStringArgs(app, "uninstall_app", mapOf("app_name" to "NonExistentApp999"))
        assertFalse(gatedUninstall.ok)
        assertTrue(gatedUninstall.requiresUserConsent)

        val missingUninstall = SwiftAiToolBridge.executeByStringArgs(
            app,
            "uninstall_app",
            mapOf("app_name" to "NonExistentApp999", "confirmed" to "true")
        )
        assertFalse(missingUninstall.ok)
        assertTrue(missingUninstall.message.contains("not installed", ignoreCase = true))

        assertTrue(SwiftActionHistoryStore.records.value.isNotEmpty())
    }

    @Test
    fun aiToolBridge_missingPermissionsAndSpecialServices_returnConsentInsteadOfFakingSuccess() = runBlocking {
        val events = mutableListOf<String>()
        val bridge = object : DeviceToolUiBridge {
            override fun requestScreenshotConsent(analyzeAfter: Boolean) {
                events.add("screenshot:$analyzeAfter")
            }

            override fun requestScreenRecordingConsent() {
                events.add("screen_rec")
            }

            override fun requestCameraPhotoConsent() {
                events.add("camera_photo")
            }

            override fun requestRuntimePermission(permission: String, resumePrompt: String?) {
                events.add("perm:$permission")
            }

            override fun requestSpecialSetting(settingKind: String, title: String) {
                events.add("special:$settingKind")
            }
        }

        val mic = SwiftAiToolBridge.executeByStringArgs(app, "record_audio", emptyMap(), bridge)
        assertFalse(mic.ok)
        assertTrue(mic.requiresUserConsent)
        assertEquals("RUNTIME_PERMISSION_MICROPHONE", mic.consentKind)

        val loc = SwiftAiToolBridge.executeByStringArgs(app, "get_location", emptyMap(), bridge)
        assertFalse(loc.ok)
        assertTrue(loc.requiresUserConsent)
        assertEquals("RUNTIME_PERMISSION_LOCATION", loc.consentKind)

        val scroll = SwiftAiToolBridge.executeByStringArgs(app, "scroll_screen", mapOf("direction" to "down"), bridge)
        assertFalse(scroll.ok)
        assertTrue(scroll.requiresUserConsent)
        assertEquals("ACCESSIBILITY_SERVICE_REQUIRED", scroll.consentKind)

        val clickEl = SwiftAiToolBridge.executeByStringArgs(app, "click_element", mapOf("target" to "Uninstall"), bridge)
        assertFalse(clickEl.ok)
        assertTrue(clickEl.requiresUserConsent)
        assertEquals("ACCESSIBILITY_SERVICE_REQUIRED", clickEl.consentKind)

        val navBack = SwiftAiToolBridge.executeByStringArgs(app, "navigate_system", mapOf("target" to "back"), bridge)
        assertFalse(navBack.ok)
        assertTrue(navBack.requiresUserConsent)
        assertEquals("ACCESSIBILITY_SERVICE_REQUIRED", navBack.consentKind)

        val uiGoal = SwiftAiToolBridge.executeByStringArgs(app, "run_autonomous_ui_task", mapOf("goal" to "open YouTube and search cats"), bridge)
        assertFalse(uiGoal.ok)
        assertTrue(uiGoal.requiresUserConsent)
        assertEquals("ACCESSIBILITY_SERVICE_REQUIRED", uiGoal.consentKind)

        val notif = SwiftAiToolBridge.executeByStringArgs(app, "get_notifications", emptyMap(), bridge)
        assertFalse(notif.ok)
        assertTrue(notif.requiresUserConsent)
        assertEquals("NOTIFICATION_LISTENER_REQUIRED", notif.consentKind)

        val wifiScan = SwiftAiToolBridge.executeByStringArgs(app, "scan_wifi_networks", emptyMap(), bridge)
        assertFalse(wifiScan.ok)
        assertTrue(wifiScan.requiresUserConsent)

        val btScan = SwiftAiToolBridge.executeByStringArgs(app, "scan_bluetooth_devices", emptyMap(), bridge)
        assertFalse(btScan.ok)
        assertTrue(btScan.requiresUserConsent)

        val shot = SwiftAiToolBridge.executeByStringArgs(app, "take_screenshot", mapOf("analyze_after" to "true"), bridge)
        assertFalse(shot.ok)
        assertTrue(shot.requiresUserConsent)
        assertEquals("MEDIA_PROJECTION_SCREENSHOT", shot.consentKind)

        assertTrue(events.contains("screenshot:true"))
        assertTrue(events.contains("special:accessibility"))
        assertTrue(events.contains("special:notification_listener"))
    }

    @Test
    fun phoneLanAgent_servesStatusCommandsAndSha256VerifiedTransfers() {
        val port = SwiftPhoneLanAgent.start(app, port = 0)
        assertTrue(port > 0)

        val client = OkHttpClient()

        // 1. GET /swift/phone/status
        client.newCall(Request.Builder().url("http://127.0.0.1:$port/swift/phone/status").get().build()).execute().use { resp ->
            assertEquals(200, resp.code)
            val json = JSONObject(resp.body!!.string())
            assertTrue(json.getBoolean("ok"))
            assertTrue(json.getString("deviceId").isNotBlank())
        }

        // 2. POST /swift/phone/command (rename + battery)
        val cmdBody = JSONObject().put("action", "rename_alias").put("arg", "Studio Phone 1").toString()
        client.newCall(
            Request.Builder()
                .url("http://127.0.0.1:$port/swift/phone/command")
                .post(cmdBody.toRequestBody("application/json".toMediaType()))
                .build()
        ).execute().use { resp ->
            assertEquals(200, resp.code)
            val json = JSONObject(resp.body!!.string())
            assertTrue(json.getBoolean("ok"))
            assertEquals("Studio Phone 1", SwiftPhoneLanAgent.getAliasName(app))
        }

        // 3. POST /swift/phone/transfer (SHA-256 verified + mismatch rejection)
        val bytes = "SWIFT multi-phone payload v3.1".toByteArray()
        val shaHex = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        client.newCall(
            Request.Builder()
                .url("http://127.0.0.1:$port/swift/phone/transfer")
                .addHeader("X-Swift-File-Name", "multi_payload.txt")
                .addHeader("X-Swift-Expected-Sha256", shaHex)
                .post(bytes.toRequestBody("application/octet-stream".toMediaType()))
                .build()
        ).execute().use { resp ->
            assertEquals(200, resp.code)
            val json = JSONObject(resp.body!!.string())
            assertTrue(json.getBoolean("ok"))
            val savedPath = json.getString("savedPath")
            assertTrue(File(savedPath).exists())
            assertEquals("SWIFT multi-phone payload v3.1", File(savedPath).readText())
        }

        client.newCall(
            Request.Builder()
                .url("http://127.0.0.1:$port/swift/phone/transfer")
                .addHeader("X-Swift-File-Name", "tampered.txt")
                .addHeader("X-Swift-Expected-Sha256", "0000000000000000000000000000000000000000000000000000000000000000")
                .post(bytes.toRequestBody("application/octet-stream".toMediaType()))
                .build()
        ).execute().use { resp ->
            assertEquals(422, resp.code)
        }
    }

    @Test
    fun multiPhoneControl_targets3PhonesIndependentlyAndSimultaneously_withHonestVerification() = runBlocking {
        // Phone 1: Live local SwiftPhoneLanAgent (unlocked)
        val phone1Port = SwiftPhoneLanAgent.start(app, port = 0)

        // Phone 2: Simulated peer phone responding that its screen is currently locked & queued
        val phone2Server = ServerSocket(0)
        val phone2Port = phone2Server.localPort
        val serverThread = thread(isDaemon = true) {
            runCatching {
                phone2Server.accept().use { sock ->
                    val reader = sock.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val respJson = """{"ok":false,"locked":true,"requiresUnlock":true,"queuedForResume":true,"message":"Phone 2 is locked; screen woken & task queued until unlock."}"""
                    val raw = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${respJson.length}\r\nConnection: close\r\n\r\n$respJson"
                    sock.getOutputStream().write(raw.toByteArray())
                    sock.getOutputStream().flush()
                }
            }
        }

        // Phone 3: Unused closed port simulating an offline "Gaming Phone"
        val unusedSocket = ServerSocket(0)
        val phone3OfflinePort = unusedSocket.localPort
        unusedSocket.close()

        val cm = SwiftConnectManager.getInstance(app)
        cm.bindUser("multi_phone_tester")

        val phone1 = SwiftPairedDevice(
            deviceId = "phone_slot_1",
            deviceName = "Pixel 9",
            aliasName = "Phone 1",
            platform = "android",
            localIp = "127.0.0.1",
            lanPort = phone1Port,
            transportMode = SwiftConnectionTransportMode.LAN_DIRECT,
            isOnline = true
        )
        val phone2 = SwiftPairedDevice(
            deviceId = "phone_slot_2",
            deviceName = "Galaxy S24",
            aliasName = "Work Phone",
            platform = "android",
            localIp = "127.0.0.1",
            lanPort = phone2Port,
            transportMode = SwiftConnectionTransportMode.LAN_DIRECT,
            isOnline = true
        )
        val phone3 = SwiftPairedDevice(
            deviceId = "phone_slot_3",
            deviceName = "ROG Phone",
            aliasName = "Gaming Phone",
            platform = "android",
            localIp = "127.0.0.1",
            lanPort = phone3OfflinePort,
            transportMode = SwiftConnectionTransportMode.OFFLINE,
            isOnline = false
        )

        cm.saveDevice(phone1)
        cm.saveDevice(phone2)
        cm.saveDevice(phone3)

        // Independent target resolution checks
        assertEquals(3, cm.resolveTargetDevices("all three phones", platformFilter = "android").size)
        assertEquals(listOf("phone_slot_2"), cm.resolveTargetDevices("second phone", platformFilter = "android").map { it.deviceId })
        assertEquals(listOf("phone_slot_3"), cm.resolveTargetDevices("gaming phone", platformFilter = "android").map { it.deviceId })

        // Simultaneous broadcast across all 3 phones
        val summary = cm.executeMultiDeviceCommand(
            targets = cm.resolveTargetDevices("all three phones", platformFilter = "android"),
            action = "clipboard_push",
            arg = "Synced Note"
        )
        assertEquals(3, summary.totalTargeted)
        assertEquals(1, summary.succeededCount)
        assertEquals(1, summary.lockedCount)
        assertEquals(1, summary.failedCount)

        val report = summary.toReadableReport()
        assertTrue(report.contains("1/3 succeeded"))
        assertTrue(report.contains("1 locked"))
        assertTrue(report.contains("1 unreachable"))
        assertTrue(report.contains("Phone 1"))
        assertTrue(report.contains("Work Phone"))
        assertTrue(report.contains("Gaming Phone"))

        runCatching { phone2Server.close() }
        serverThread.join(1000)
    }

    @Test
    fun lockStateCoordinator_queuesTaskWhileLockedAndResumesOnUserPresent() = runBlocking {
        val resumed = AtomicBoolean(false)
        val latch = CountDownLatch(1)

        SwiftLockStateCoordinator.ensureReceiverRegistered(app)
        val km = app.getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
        Shadows.shadowOf(km).setKeyguardLocked(true)

        val snap = SwiftLockStateCoordinator.refreshState(app)
        assertTrue(snap.isDeviceLocked)

        SwiftLockStateCoordinator.queueUntilUnlocked(
            context = app,
            description = "Open Spotify after unlock",
            sourceDeviceName = "Windows Companion",
            wakeDisplayFirst = false
        ) {
            resumed.set(true)
            latch.countDown()
            "Opened Spotify cleanly"
        }

        assertEquals(1, SwiftLockStateCoordinator.state.value.pendingUnlockTaskCount)
        assertFalse(resumed.get())

        // Simulate real user unlocking their device
        Shadows.shadowOf(km).setKeyguardLocked(false)
        app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        Shadows.shadowOf(app.mainLooper).idle()

        assertTrue("Queued task should auto-resume on ACTION_USER_PRESENT", latch.await(3, TimeUnit.SECONDS))
        assertTrue(resumed.get())
        delay(100)
        assertEquals(0, SwiftLockStateCoordinator.state.value.pendingUnlockTaskCount)
    }

    @Test
    fun connectManager_sanitizesHostPort_restrictsLanHttp_andEnforcesRevokeAndDisconnect() = runBlocking {
        // 1. Duplicated port & URL sanitization (fixes 10.220.3.73:57420:57420 bug)
        assertEquals("10.220.3.73" to 57420, SwiftConnectManager.parseHostAndPort("10.220.3.73:57420", 57420))
        assertEquals("10.220.3.73" to 57420, SwiftConnectManager.parseHostAndPort("10.220.3.73:57420:57420", 57420))
        assertEquals("192.168.1.42" to 57421, SwiftConnectManager.parseHostAndPort("http://192.168.1.42:57421/swift", 57420))
        assertEquals("::1" to 57420, SwiftConnectManager.parseHostAndPort("[::1]:57420", 57421))

        // 2. Private-LAN cleartext security boundary
        assertTrue(SwiftConnectManager.isPrivateOrLoopbackHost("10.220.3.73"))
        assertTrue(SwiftConnectManager.isPrivateOrLoopbackHost("192.168.1.50"))
        assertTrue(SwiftConnectManager.isPrivateOrLoopbackHost("172.20.0.15"))
        assertTrue(SwiftConnectManager.isPrivateOrLoopbackHost("127.0.0.1"))
        assertFalse(SwiftConnectManager.isPrivateOrLoopbackHost("8.8.8.8"))
        assertFalse(SwiftConnectManager.isPrivateOrLoopbackHost("172.32.0.1"))

        // 3. Disconnect & Revoke enforcement blocks execution cleanly; Restore + Connect re-enables
        val livePort = SwiftPhoneLanAgent.start(app, port = 0)
        val cm = SwiftConnectManager.getInstance(app)
        cm.bindUser("lifecycle_tester")
        val target = SwiftPairedDevice(
            deviceId = "phone_lifecycle_1",
            deviceName = "Pixel Lifecycle",
            aliasName = "Test Phone",
            platform = "android",
            localIp = "127.0.0.1",
            lanPort = livePort,
            transportMode = SwiftConnectionTransportMode.LAN_DIRECT,
            isOnline = true
        )
        cm.saveDevice(target)

        val activeRes = cm.executeMultiDeviceCommand(listOf(target), "battery_status")
        assertEquals(1, activeRes.succeededCount)

        cm.disconnectDevice("phone_lifecycle_1")
        val disconnTarget = cm.devices.value.first { it.deviceId == "phone_lifecycle_1" }
        assertFalse(disconnTarget.isOnline)
        assertEquals("Disconnected", disconnTarget.connectionStatusLabel)
        val disconnDispatch = cm.executeMultiDeviceCommand(listOf(disconnTarget), "battery_status")
        assertEquals(0, disconnDispatch.succeededCount)
        assertTrue(disconnDispatch.outcomes.first().message.contains("Disconnected", ignoreCase = true))

        cm.revokeDevice("phone_lifecycle_1")
        val revokedTarget = cm.devices.value.first { it.deviceId == "phone_lifecycle_1" }
        assertTrue(revokedTarget.isRevoked)
        assertEquals("Revoked", revokedTarget.connectionStatusLabel)
        val revokedDispatch = cm.executeMultiDeviceCommand(listOf(revokedTarget), "battery_status")
        assertEquals(0, revokedDispatch.succeededCount)
        assertTrue(revokedDispatch.outcomes.first().message.contains("revoked", ignoreCase = true))

        cm.restoreDeviceAccess("phone_lifecycle_1")
        cm.connectDevice("phone_lifecycle_1")
        val restoredTarget = cm.devices.value.first { it.deviceId == "phone_lifecycle_1" }
        assertFalse(restoredTarget.isRevoked)
        assertTrue(restoredTarget.isOnline)
        val restoredDispatch = cm.executeMultiDeviceCommand(listOf(restoredTarget), "battery_status")
        assertEquals(1, restoredDispatch.succeededCount)
    }
}

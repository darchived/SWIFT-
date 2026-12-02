package com.example.system

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import android.view.KeyEvent
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.core.foundation.HoldSurface
import com.example.core.foundation.SentinelDecision
import com.example.core.foundation.SwiftHoldCoordinator
import com.example.core.foundation.SwiftSentinelGate
import com.example.data.ai.ActionEnvironment
import com.example.data.ai.ActionExecutionRecord
import com.example.data.ai.ActionExecutionStatus
import com.example.data.ai.CanonicalActionId
import com.example.data.ai.SemanticActionPlan
import com.example.data.ai.SemanticActionStep
import com.example.data.ai.SwiftUniversalPlanner
import com.example.data.model.ChatImageItem
import com.example.data.model.SwiftResearchReport
import com.example.util.SwiftNetworkMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume

data class StepExecutionResult(
    val step: SemanticActionStep,
    val status: ActionExecutionStatus,
    val message: String,
    val images: List<ChatImageItem> = emptyList(),
    val researchReport: SwiftResearchReport? = null,
    val openedProjectId: String? = null,
    val navigateToScreen: String? = null,
    val pendingConsentKind: String? = null,
    val pendingConsentDetail: String? = null,
    val analyzeScreenshotAfter: Boolean = false
)

data class PlanExecutionReport(
    val overallStatus: ActionExecutionStatus,
    val stepResults: List<StepExecutionResult>,
    val summaryText: String,
    val collectedImages: List<ChatImageItem> = emptyList(),
    val latestResearchReport: SwiftResearchReport? = null,
    val openedProjectId: String? = null,
    val navigateToScreen: String? = null,
    val pendingConsentKind: String? = null,
    val pendingConsentDetail: String? = null,
    val analyzeScreenshotAfter: Boolean = false
)

interface SwiftActionCallbacks {
    suspend fun createNote(title: String, content: String): String
    suspend fun createCodeProject(prompt: String, languageHint: String?): Pair<String, String>
    suspend fun fixCodeWithAi(codeContext: String, instruction: String): String
    suspend fun runAiTask(prompt: String): String
}

/**
 * Real Execution & Verification Router connecting [com.example.data.ai.SwiftUniversalPlanner]
 * to Android OS APIs, paired Windows PC Companion, Multi-Phone Mesh, Library, Images, Research & AI.
 */
object SwiftActionExecutor {

    suspend fun executePlan(
        context: Context,
        plan: SemanticActionPlan,
        callbacks: SwiftActionCallbacks
    ): PlanExecutionReport = withContext(Dispatchers.IO) {
        val results = mutableListOf<StepExecutionResult>()
        val collectedImages = mutableListOf<ChatImageItem>()
        var activeImage: ChatImageItem? = SwiftActionHistoryStore.snapshot().lastImage
        var activeFile: File? = SwiftActionHistoryStore.snapshot().lastFilePath?.let { File(it) }?.takeIf { it.exists() }
        var latestReport: SwiftResearchReport? = null
        var openedProjectId: String? = null
        var navigateScreen: String? = null
        var consentKind: String? = null
        var consentDetail: String? = null
        var analyzeShot = false

        val libraryManager = SwiftLibraryManager.getInstance(context)
        val connectManager = SwiftConnectManager.getInstance(context)
        val updateManager = SwiftUpdateAndChangelogManager.getInstance(context)

        for (step in plan.steps) {
            val stepRes = executeSingleStep(
                context = context,
                step = step,
                activeImage = activeImage,
                activeFile = activeFile,
                libraryManager = libraryManager,
                connectManager = connectManager,
                updateManager = updateManager,
                callbacks = callbacks
            ) { updatedImage, updatedFile ->
                if (updatedImage != null) {
                    activeImage = updatedImage
                    SwiftActionHistoryStore.updateImageContext(updatedImage)
                }
                if (updatedFile != null && updatedFile.exists()) {
                    activeFile = updatedFile
                    SwiftActionHistoryStore.updateFileContext(updatedFile.name, updatedFile.absolutePath)
                }
            }

            results.add(stepRes)
            if (stepRes.images.isNotEmpty()) collectedImages.addAll(stepRes.images)
            if (stepRes.researchReport != null) latestReport = stepRes.researchReport
            if (stepRes.openedProjectId != null) openedProjectId = stepRes.openedProjectId
            if (stepRes.navigateToScreen != null) navigateScreen = stepRes.navigateToScreen
            if (stepRes.pendingConsentKind != null && consentKind == null) {
                consentKind = stepRes.pendingConsentKind
                consentDetail = stepRes.pendingConsentDetail
                analyzeShot = stepRes.analyzeScreenshotAfter
            }

            val sentinelRisk = SwiftSentinelGate.classifyRisk(step.actionId.name, step.resolvedTarget.ifBlank { step.rawTarget })
            SwiftSentinelGate.recordAudit(
                toolId = step.actionId.name.lowercase(Locale.ROOT),
                target = step.resolvedTarget.ifBlank { step.rawTarget },
                risk = sentinelRisk,
                decision = if (stepRes.status == ActionExecutionStatus.NEEDS_CONFIRMATION) SentinelDecision.NEED_APPROVAL else SentinelDecision.ALLOW,
                rawOutcome = stepRes.message
            )

            SwiftActionHistoryStore.recordExecution(
                ActionExecutionRecord(
                    id = UUID.randomUUID().toString(),
                    intent = "${step.actionId.name}: ${step.rawClause}",
                    resolvedTarget = step.resolvedTarget.ifBlank { step.rawTarget },
                    environment = step.environment,
                    selectedCapability = step.category.label,
                    status = stepRes.status,
                    verificationResult = stepRes.message,
                    errorDetails = if (stepRes.status == ActionExecutionStatus.FAILED || stepRes.status == ActionExecutionStatus.UNSUPPORTED) {
                        stepRes.message
                    } else null
                )
            )
        }

        val succeededCount = results.count { it.status == ActionExecutionStatus.SUCCEEDED }
        val overall = when {
            results.isEmpty() -> ActionExecutionStatus.FAILED
            succeededCount == results.size -> ActionExecutionStatus.SUCCEEDED
            succeededCount > 0 -> ActionExecutionStatus.PARTIAL
            else -> results.first().status
        }

        val summaryText = if (results.size == 1) {
            results.first().message
        } else {
            results.mapIndexed { idx, r ->
                val icon = when (r.status) {
                    ActionExecutionStatus.SUCCEEDED -> "✓"
                    ActionExecutionStatus.PARTIAL -> "~"
                    ActionExecutionStatus.NEEDS_CONFIRMATION, ActionExecutionStatus.PERMISSION_REQUIRED -> "!"
                    else -> "×"
                }
                "${idx + 1}. [$icon] ${r.message}"
            }.joinToString("\n")
        }

        PlanExecutionReport(
            overallStatus = overall,
            stepResults = results,
            summaryText = summaryText,
            collectedImages = collectedImages,
            latestResearchReport = latestReport,
            openedProjectId = openedProjectId,
            navigateToScreen = navigateScreen,
            pendingConsentKind = consentKind,
            pendingConsentDetail = consentDetail,
            analyzeScreenshotAfter = analyzeShot
        )
    }

    private suspend fun executeSingleStep(
        context: Context,
        step: SemanticActionStep,
        activeImage: ChatImageItem?,
        activeFile: File?,
        libraryManager: SwiftLibraryManager,
        connectManager: SwiftConnectManager,
        updateManager: SwiftUpdateAndChangelogManager,
        callbacks: SwiftActionCallbacks,
        onArtifactProduced: (ChatImageItem?, File?) -> Unit
    ): StepExecutionResult {
        val target = step.resolvedTarget.ifBlank { step.rawTarget }.trim()
        val phoneQuery = step.args["target_devices_query"]?.takeIf { it.isNotBlank() }

        // Multi-phone routing when explicitly targeting paired phone(s) ("all three phones", "second phone", etc.)
        if (phoneQuery != null) {
            val multiHandled = maybeExecuteMultiPhoneAction(context, step, target, phoneQuery, activeImage, activeFile, connectManager)
            if (multiHandled != null) return multiHandled
        }

        // Human-in-the-Loop Hold Gate: wait cleanly if the user activated a Hold on this surface
        if (step.actionId in setOf(
                CanonicalActionId.TAP_SCREEN,
                CanonicalActionId.SCROLL_SCREEN,
                CanonicalActionId.TYPE_TEXT,
                CanonicalActionId.AUTONOMOUS_UI_TASK,
                CanonicalActionId.UNINSTALL_APP
            ) && SwiftHoldCoordinator.isHeld("default", HoldSurface.PHONE_UI)
        ) {
            val released = SwiftHoldCoordinator.awaitHoldRelease("default", HoldSurface.PHONE_UI)
            if (!released) {
                return StepExecutionResult(step, ActionExecutionStatus.CANCELLED, "Timed out waiting for human takeover hold to release.")
            }
        }

        return when (step.actionId) {
            CanonicalActionId.WAKE_DEVICE -> {
                val (ok, msg) = SwiftLockStateCoordinator.wakeScreen(context, "SWIFT Assistant")
                StepExecutionResult(step, if (ok) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED, msg)
            }

            CanonicalActionId.MULTI_DEVICE_COMMAND -> {
                val query = phoneQuery ?: "all phones"
                val cmd = step.args["command"] ?: "battery"
                val arg = step.args["arg"] ?: ""
                val targets = connectManager.resolveTargetDevices(query, platformFilter = "android")
                if (targets.isEmpty()) {
                    StepExecutionResult(step, ActionExecutionStatus.FAILED, "No paired phones matched \"$query\". Open SWIFT Connect to pair devices.")
                } else {
                    val summary = connectManager.executeMultiDeviceCommand(targets, cmd, arg)
                    val status = when {
                        summary.succeededCount == summary.totalTargeted -> ActionExecutionStatus.SUCCEEDED
                        summary.succeededCount > 0 || summary.lockedCount > 0 -> ActionExecutionStatus.PARTIAL
                        else -> ActionExecutionStatus.FAILED
                    }
                    StepExecutionResult(step, status, summary.toReadableReport())
                }
            }

            CanonicalActionId.CHECK_BATTERY -> {
                val msg = SwiftDeviceCapabilities.getBatteryReport(context)
                StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, msg)
            }

            CanonicalActionId.CHECK_STORAGE -> {
                val stat = StatFs(Environment.getDataDirectory().path)
                val free = stat.blockSizeLong * stat.availableBlocksLong
                val total = stat.blockSizeLong * stat.blockCountLong
                val freeGb = String.format(Locale.US, "%.2f", free.toDouble() / (1024 * 1024 * 1024))
                val totalGb = String.format(Locale.US, "%.2f", total.toDouble() / (1024 * 1024 * 1024))
                StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, "Internal storage: $freeGb GB free of $totalGb GB.")
            }

            CanonicalActionId.CHECK_NETWORK -> {
                val net = SwiftNetworkMonitor.getInstance(context).refresh()
                val msg = if (net.isOnline) "Connected (${net.networkType})." else "Offline — no active internet connection."
                StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, msg)
            }

            CanonicalActionId.CHECK_MICROPHONE -> {
                val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                val micDiag = SwiftMicrophoneManager.getInstance(context).diagnostics.value
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val isMuted = am.isMicrophoneMute
                if (!hasMic) {
                    StepExecutionResult(
                        step = step,
                        status = ActionExecutionStatus.PERMISSION_REQUIRED,
                        message = "Microphone permission (RECORD_AUDIO) is not granted yet. Requesting permission now.",
                        pendingConsentKind = "RUNTIME_PERMISSION",
                        pendingConsentDetail = Manifest.permission.RECORD_AUDIO
                    )
                } else {
                    StepExecutionResult(
                        step,
                        ActionExecutionStatus.SUCCEEDED,
                        "Microphone permission granted (${if (isMuted) "system mic muted" else "unmuted"}, engine state: ${micDiag.state.name})."
                    )
                }
            }

            CanonicalActionId.CHECK_PERMISSIONS -> {
                val snap = SwiftDeviceCapabilities.inspect(context)
                val msg = "Permissions — Mic: ${if (snap.micGranted) "OK" else "Missing"}, " +
                    "Camera: ${if (snap.cameraGranted) "OK" else "Missing"}, " +
                    "Location: ${if (snap.locationGranted) "OK" else "Missing"}, " +
                    "Overlay: ${if (snap.overlayGranted) "OK" else "Missing"}, " +
                    "Accessibility: ${if (snap.accessibilityEnabled) "On" else "Off"}, " +
                    "Notification Access: ${if (snap.notificationListenerEnabled) "On" else "Off"}."
                StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, msg)
            }

            CanonicalActionId.CHECK_PC_CONNECTION -> {
                val devices = connectManager.devices.value
                if (devices.isEmpty()) {
                    return StepExecutionResult(
                        step,
                        ActionExecutionStatus.FAILED,
                        "No Windows PC or peer phone is paired yet. Open SWIFT Connect to pair."
                    )
                }
                val refreshed = connectManager.pingAndRefreshAllDevices()
                val onlineCount = refreshed.count { it.isOnline }
                val lines = refreshed.joinToString("\n") { d ->
                    val stateTag = when {
                        !d.isOnline -> "Offline"
                        d.isDeviceLocked -> "Locked · ${d.batteryPercent.takeIf { it >= 0 } ?: "--"}%"
                        else -> "Online (${d.connectionLatencyMs}ms) · ${if (d.batteryPercent >= 0) "${d.batteryPercent}%" else d.platform.uppercase()}"
                    }
                    "• ${d.displayLabel()} [${d.platform.uppercase()}]: $stateTag"
                }
                SwiftActionHistoryStore.updateDeviceContext(refreshed.first().deviceId, refreshed.first().displayLabel())
                StepExecutionResult(
                    step,
                    if (onlineCount > 0) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.PARTIAL,
                    "Connected devices ($onlineCount/${refreshed.size} online):\n$lines"
                )
            }

            CanonicalActionId.CHECK_SYSTEM_SUMMARY -> {
                val msg = SwiftDeviceCapabilities.getDeviceInformationReport(context)
                StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, msg)
            }

            CanonicalActionId.GET_DEVICE_INFO -> {
                val msg = SwiftDeviceCapabilities.getDeviceInformationReport(context)
                StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, msg)
            }

            CanonicalActionId.GET_LOCATION -> {
                val hasLoc = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                if (!hasLoc) {
                    StepExecutionResult(
                        step = step,
                        status = ActionExecutionStatus.PERMISSION_REQUIRED,
                        message = "Location permission is not granted yet. Prompting user for Location permission.",
                        pendingConsentKind = "RUNTIME_PERMISSION",
                        pendingConsentDetail = Manifest.permission.ACCESS_FINE_LOCATION
                    )
                } else {
                    val (ok, report) = SwiftDeviceCapabilities.getLocationReport(context)
                    StepExecutionResult(step, if (ok) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED, report)
                }
            }

            CanonicalActionId.GET_NOTIFICATIONS -> {
                if (!SwiftNotificationListenerService.isEnabled(context)) {
                    StepExecutionResult(
                        step = step,
                        status = ActionExecutionStatus.PERMISSION_REQUIRED,
                        message = "Notification Listener access is required to read active notifications. Open Notification Access settings.",
                        pendingConsentKind = "SPECIAL_SETTING",
                        pendingConsentDetail = "notification_listener"
                    )
                } else {
                    val list = SwiftNotificationListenerService.getActiveSummaries(context)
                    val msg = if (list.isEmpty()) "No active notifications right now."
                    else list.joinToString("\n") { "• [${it.appLabel}] ${it.title}: ${it.text}".trim() }
                    StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, msg)
                }
            }

            CanonicalActionId.DISMISS_NOTIFICATION -> {
                if (!SwiftNotificationListenerService.isEnabled(context)) {
                    StepExecutionResult(
                        step = step,
                        status = ActionExecutionStatus.PERMISSION_REQUIRED,
                        message = "Notification Listener access is required to dismiss notifications.",
                        pendingConsentKind = "SPECIAL_SETTING",
                        pendingConsentDetail = "notification_listener"
                    )
                } else {
                    val q = step.args["query"].orEmpty().ifBlank { "all" }
                    val count = SwiftNotificationListenerService.dismissNotifications(q)
                    StepExecutionResult(
                        step,
                        if (count >= 0) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED,
                        if (count >= 0) "Dismissed $count notification(s)." else "Could not dismiss notifications."
                    )
                }
            }

            CanonicalActionId.READ_CLIPBOARD -> {
                val (ok, msg) = SwiftDeviceCapabilities.readClipboardText(context)
                StepExecutionResult(step, if (ok) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED, msg)
            }

            CanonicalActionId.WRITE_CLIPBOARD -> {
                val txt = step.args["text"].orEmpty().ifBlank { activeFile?.name ?: contextNoteFallback() }
                val (ok, msg) = SwiftDeviceCapabilities.writeClipboardText(context, txt)
                StepExecutionResult(step, if (ok) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED, msg)
            }

            CanonicalActionId.CLIPBOARD_PUSH -> {
                val clipRes = SwiftDeviceCapabilities.readClipboardText(context)
                val payload = step.args["text"]?.takeIf { it.isNotBlank() }
                    ?: clipRes.second.removePrefix("Clipboard text: \"").removeSuffix("\"")
                val dev = resolveOnlinePc(connectManager, step.targetIdentifier)
                    ?: return StepExecutionResult(step, ActionExecutionStatus.FAILED, "No paired Windows PC available for clipboard sync.")
                connectManager.sendRemoteCommand(dev, "clipboard_push", payload).fold(
                    onSuccess = { StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, it) },
                    onFailure = { StepExecutionResult(step, ActionExecutionStatus.FAILED, it.message ?: "Clipboard push failed.") }
                )
            }

            CanonicalActionId.TAKE_SCREENSHOT -> {
                val analyzeAfter = step.args["analyze_after"]?.toBooleanStrictOrNull() ?: false
                val a11ySvc = SwiftAccessibilityService.activeService()
                if (a11ySvc != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val bmp = suspendCancellableCoroutine { cont ->
                        a11ySvc.captureScreenshotBitmap { bitmap ->
                            if (cont.isActive) cont.resume(bitmap)
                        }
                    }
                    if (bmp != null) {
                        val artifact = SwiftScreenCaptureService.persistCapturedBitmap(context, bmp, analyzeAfter)
                        bmp.recycle()
                        val img = ChatImageItem(
                            id = artifact.id,
                            title = "Screenshot (${artifact.width}×${artifact.height})",
                            localCachePath = artifact.filePath,
                            sourceName = "Device Screen Capture"
                        )
                        onArtifactProduced(img, File(artifact.filePath))
                        StepExecutionResult(
                            step = step,
                            status = ActionExecutionStatus.SUCCEEDED,
                            message = "Screenshot captured (${artifact.width}×${artifact.height}) and saved to Pictures/SWIFT Screenshots.",
                            images = listOf(img)
                        )
                    } else {
                        StepExecutionResult(
                            step = step,
                            status = ActionExecutionStatus.PERMISSION_REQUIRED,
                            message = "Prompting Android MediaProjection consent to capture screenshot.",
                            pendingConsentKind = "MEDIA_PROJECTION_SCREENSHOT",
                            analyzeScreenshotAfter = analyzeAfter
                        )
                    }
                } else {
                    StepExecutionResult(
                        step = step,
                        status = ActionExecutionStatus.PERMISSION_REQUIRED,
                        message = "Prompting Android MediaProjection consent to capture your screen.",
                        pendingConsentKind = "MEDIA_PROJECTION_SCREENSHOT",
                        analyzeScreenshotAfter = analyzeAfter
                    )
                }
            }

            CanonicalActionId.START_SCREEN_RECORDING -> {
                if (SwiftScreenCaptureService.captureStatus.value.isRecording) {
                    StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, "Screen recording is already active.")
                } else {
                    StepExecutionResult(
                        step = step,
                        status = ActionExecutionStatus.PERMISSION_REQUIRED,
                        message = "Prompting Android MediaProjection consent to start screen recording.",
                        pendingConsentKind = "MEDIA_PROJECTION_RECORDING"
                    )
                }
            }

            CanonicalActionId.STOP_SCREEN_RECORDING -> {
                val res = AppIntegrationManager.stopScreenRecording(context)
                StepExecutionResult(step, if (res.success) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED, res.message)
            }

            CanonicalActionId.CAPTURE_PHOTO -> {
                val hasCam = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
                if (!hasCam) {
                    StepExecutionResult(
                        step = step,
                        status = ActionExecutionStatus.PERMISSION_REQUIRED,
                        message = "Camera permission is required before capturing a photo.",
                        pendingConsentKind = "RUNTIME_PERMISSION",
                        pendingConsentDetail = Manifest.permission.CAMERA
                    )
                } else {
                    StepExecutionResult(
                        step = step,
                        status = ActionExecutionStatus.PERMISSION_REQUIRED,
                        message = "Opening Camera photo capture flow.",
                        pendingConsentKind = "CAMERA_TAKE_PICTURE"
                    )
                }
            }

            CanonicalActionId.RECORD_AUDIO -> {
                val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                if (!hasMic) {
                    StepExecutionResult(
                        step = step,
                        status = ActionExecutionStatus.PERMISSION_REQUIRED,
                        message = "Microphone permission is required to record audio.",
                        pendingConsentKind = "RUNTIME_PERMISSION",
                        pendingConsentDetail = Manifest.permission.RECORD_AUDIO
                    )
                } else {
                    val (ok, msg) = SwiftAudioRecorderManager.startRecording(context)
                    StepExecutionResult(step, if (ok) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED, msg)
                }
            }

            CanonicalActionId.STOP_AUDIO_RECORDING -> {
                val (ok, msg) = SwiftAudioRecorderManager.stopRecording(context)
                StepExecutionResult(step, if (ok) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED, msg)
            }

            CanonicalActionId.READ_FILE -> {
                val q = step.args["file_id"].orEmpty().ifBlank { target }
                val (ok, content) = SwiftFileManager.readFileContent(context, q)
                StepExecutionResult(step, if (ok) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED, content)
            }

            CanonicalActionId.SAVE_FILE -> {
                val name = step.args["file_name"].orEmpty().ifBlank { "swift_${System.currentTimeMillis()}.txt" }
                val data = step.args["file_data"].orEmpty().ifBlank { step.rawClause }
                val (ok, summary) = SwiftFileManager.saveTextFile(context, name, data)
                if (ok && summary != null) {
                    onArtifactProduced(null, File(summary.path))
                    StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, "Saved ${summary.name} (${summary.sizeBytes} bytes) to Downloads/SWIFT.")
                } else {
                    StepExecutionResult(step, ActionExecutionStatus.FAILED, "Failed to save file $name.")
                }
            }

            CanonicalActionId.TAP_SCREEN -> {
                val svc = SwiftAccessibilityService.activeService()
                if (svc == null) {
                    StepExecutionResult(
                        step = step,
                        status = ActionExecutionStatus.PERMISSION_REQUIRED,
                        message = "Enable SWIFT Accessibility Control in Android Settings to tap screen elements.",
                        pendingConsentKind = "SPECIAL_SETTING",
                        pendingConsentDetail = "accessibility"
                    )
                } else {
                    val semanticTarget = step.args["target"]?.trim().orEmpty()
                    if (semanticTarget.isNotBlank()) {
                        val ok = svc.scrollAndFindAndClick(semanticTarget, direction = "down", maxSwipes = 2)
                        StepExecutionResult(
                            step,
                            if (ok) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED,
                            if (ok) "Tapped \"$semanticTarget\" on screen." else "Could not locate \"$semanticTarget\" on current screen (${svc.readVisibleScreenSummary(6)})."
                        )
                    } else {
                        val x = step.args["x"]?.toFloatOrNull() ?: 540f
                        val y = step.args["y"]?.toFloatOrNull() ?: 960f
                        val ok = svc.tapAt(x, y)
                        StepExecutionResult(step, if (ok) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED, if (ok) "Tapped at (${x.toInt()}, ${y.toInt()})." else "Tap cancelled.")
                    }
                }
            }

            CanonicalActionId.SCROLL_SCREEN -> {
                val svc = SwiftAccessibilityService.activeService()
                if (svc == null) {
                    StepExecutionResult(
                        step = step,
                        status = ActionExecutionStatus.PERMISSION_REQUIRED,
                        message = "Enable SWIFT Accessibility Control in Android Settings to scroll.",
                        pendingConsentKind = "SPECIAL_SETTING",
                        pendingConsentDetail = "accessibility"
                    )
                } else {
                    val dir = step.args["direction"] ?: "down"
                    val ok = svc.scroll(dir)
                    StepExecutionResult(step, if (ok) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED, if (ok) "Scrolled screen $dir." else "Scroll gesture failed.")
                }
            }

            CanonicalActionId.TYPE_TEXT -> {
                val svc = SwiftAccessibilityService.activeService()
                if (svc == null) {
                    StepExecutionResult(
                        step = step,
                        status = ActionExecutionStatus.PERMISSION_REQUIRED,
                        message = "Enable SWIFT Accessibility Control in Android Settings to type into apps.",
                        pendingConsentKind = "SPECIAL_SETTING",
                        pendingConsentDetail = "accessibility"
                    )
                } else {
                    val txt = step.args["text"].orEmpty()
                    val fieldHint = step.args["target"]
                    val pressEnter = step.args["submit"]?.toBooleanStrictOrNull() ?: false
                    val ok = svc.typeIntoField(fieldHint, txt, pressEnter = pressEnter)
                    StepExecutionResult(
                        step,
                        if (ok) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED,
                        if (ok) "Typed \"$txt\" into active input field." else "No editable field found on current screen."
                    )
                }
            }

            CanonicalActionId.SYSTEM_NAVIGATE -> {
                val svc = SwiftAccessibilityService.activeService()
                val navTarget = step.args["target"] ?: "back"
                if (svc == null) {
                    if (navTarget == "home") {
                        val ok = withContext(Dispatchers.Main) { AppIntegrationManager.performHome(context) }
                        StepExecutionResult(step, if (ok) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED, if (ok) "Returned to Home screen." else "Unable to return Home.")
                    } else {
                        StepExecutionResult(
                            step = step,
                            status = ActionExecutionStatus.PERMISSION_REQUIRED,
                            message = "Enable SWIFT Accessibility Control in Android Settings to perform Back/Recents/Quick Settings navigation.",
                            pendingConsentKind = "SPECIAL_SETTING",
                            pendingConsentDetail = "accessibility"
                        )
                    }
                } else {
                    val ok = svc.performSystemNavigation(navTarget)
                    StepExecutionResult(
                        step,
                        if (ok) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED,
                        if (ok) "Performed system navigation: $navTarget." else "System navigation ($navTarget) failed."
                    )
                }
            }

            CanonicalActionId.AUTONOMOUS_UI_TASK -> {
                val goal = step.args["goal"] ?: step.rawClause
                val res = SwiftAutonomousUiAgent.executeAutonomousGoal(
                    context = context,
                    rawGoal = goal,
                    args = step.args,
                    aiDecideStep = { prompt -> callbacks.runAiTask(prompt) }
                )
                StepExecutionResult(
                    step = step,
                    status = res.status,
                    message = res.message,
                    pendingConsentKind = res.pendingConsentKind,
                    pendingConsentDetail = res.pendingConsentDetail
                )
            }

            CanonicalActionId.UNINSTALL_APP -> {
                val res = SwiftAutonomousUiAgent.uninstallAppAutonomously(
                    context = context,
                    packageName = step.targetIdentifier,
                    displayName = step.resolvedTarget.ifBlank { target }
                )
                StepExecutionResult(
                    step = step,
                    status = res.status,
                    message = res.message,
                    pendingConsentKind = res.pendingConsentKind,
                    pendingConsentDetail = res.pendingConsentDetail
                )
            }

            CanonicalActionId.LIST_APPS -> {
                val apps = AppIntegrationManager.getAllInstalledLaunchableApps(context)
                val msg = if (apps.isEmpty()) "No launchable applications detected."
                else "Installed apps (${apps.size}): " + apps.take(30).joinToString(", ") { it.name }
                StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, msg)
            }

            CanonicalActionId.GO_HOME -> {
                val ok = withContext(Dispatchers.Main) { AppIntegrationManager.performHome(context) }
                StepExecutionResult(step, if (ok) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED, if (ok) "Returned to Android Home screen." else "Unable to return Home.")
            }

            CanonicalActionId.OPEN_SETTINGS -> {
                val setting = step.args["setting_name"] ?: target.ifBlank { "main" }
                val res = withContext(Dispatchers.Main) { AppIntegrationManager.openSystemSettingsPage(context, setting) }
                StepExecutionResult(step, if (res.success) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED, res.message)
            }

            CanonicalActionId.CHECK_APP_INSTALLED -> {
                val apps = AppIntegrationManager.getAllInstalledLaunchableApps(context)
                val match = apps.firstOrNull {
                    it.name.equals(target, ignoreCase = true) ||
                        it.name.contains(target, ignoreCase = true) ||
                        it.packageName.contains(target, ignoreCase = true)
                }
                val msg = if (match != null) {
                    "Yes, ${match.name} is installed (${match.packageName})."
                } else {
                    "${target.ifBlank { "That app" }} is not installed on this device."
                }
                StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, msg)
            }

            CanonicalActionId.OPEN_APP -> {
                if (step.environment == ActionEnvironment.WINDOWS_PC) {
                    val dev = resolveOnlinePc(connectManager, step.targetIdentifier)
                        ?: return StepExecutionResult(step, ActionExecutionStatus.FAILED, "No paired online Windows PC found to open $target.")
                    val res = connectManager.sendRemoteCommand(dev, "open_app", target)
                    res.fold(
                        onSuccess = {
                            SwiftActionHistoryStore.updateAppOpened(target, null, ActionEnvironment.WINDOWS_PC)
                            StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, it)
                        },
                        onFailure = { StepExecutionResult(step, ActionExecutionStatus.FAILED, it.message ?: "PC failed to open $target.") }
                    )
                } else {
                    val launch = withContext(Dispatchers.Main) {
                        AppIntegrationManager.launchAppByName(context, target)
                    }
                    if (launch.success) {
                        SwiftActionHistoryStore.updateAppOpened(launch.appName, step.targetIdentifier, ActionEnvironment.ANDROID_PHONE)
                        StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, launch.message)
                    } else {
                        StepExecutionResult(step, ActionExecutionStatus.FAILED, launch.message)
                    }
                }
            }

            CanonicalActionId.CLOSE_APP -> {
                if (step.environment == ActionEnvironment.WINDOWS_PC) {
                    val dev = resolveOnlinePc(connectManager, step.targetIdentifier)
                        ?: return StepExecutionResult(step, ActionExecutionStatus.FAILED, "No paired online Windows PC found to close $target.")
                    val res = connectManager.sendRemoteCommand(dev, "close_app", target)
                    res.fold(
                        onSuccess = { StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, it) },
                        onFailure = { StepExecutionResult(step, ActionExecutionStatus.FAILED, it.message ?: "Could not close $target on PC.") }
                    )
                } else {
                    if (target.equals("floating", true) || target.equals("overlay", true) || target.equals("swift", true)) {
                        withContext(Dispatchers.Main) { SwiftFloatingOverlayService.stop(context) }
                        StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, "Closed SWIFT floating overlay.")
                    } else {
                        val pkg = step.targetIdentifier
                        if (!pkg.isNullOrBlank() && pkg.contains(".")) {
                            withContext(Dispatchers.Main) {
                                runCatching {
                                    val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    context.startActivity(i)
                                }
                            }
                        } else {
                            withContext(Dispatchers.Main) { AppIntegrationManager.performHome(context) }
                        }
                        StepExecutionResult(
                            step,
                            ActionExecutionStatus.UNSUPPORTED,
                            "Android security prevents apps from force-closing $target directly; opened App Info / Home screen so you can close it safely."
                        )
                    }
                }
            }

            CanonicalActionId.TOGGLE_FLASHLIGHT -> {
                val turnOn = step.args["enable"]?.toBoolean() ?: true
                val msg = AppIntegrationManager.toggleFlashlight(context, turnOn)
                val ok = !msg.contains("failed", true) && !msg.contains("not available", true)
                StepExecutionResult(step, if (ok) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED, msg)
            }

            CanonicalActionId.CONTROL_VOLUME -> {
                val mode = step.args["mode"] ?: "inspect"
                if (step.environment == ActionEnvironment.WINDOWS_PC) {
                    val dev = resolveOnlinePc(connectManager, step.targetIdentifier)
                        ?: return StepExecutionResult(step, ActionExecutionStatus.FAILED, "No paired Windows PC reachable for volume control.")
                    val cmd = when (mode) {
                        "up" -> "volume_up"
                        "down" -> "volume_down"
                        else -> "mute"
                    }
                    connectManager.sendRemoteCommand(dev, cmd, "").fold(
                        onSuccess = { StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, it) },
                        onFailure = { StepExecutionResult(step, ActionExecutionStatus.FAILED, it.message ?: "PC volume failed") }
                    )
                } else {
                    val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    try {
                        when (mode) {
                            "up" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
                            "down" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
                            "mute" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
                            "unmute" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
                        }
                        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                        val pct = (cur * 100) / max
                        StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, "Media volume is now $pct% ($cur/$max).")
                    } catch (e: SecurityException) {
                        StepExecutionResult(step, ActionExecutionStatus.PERMISSION_REQUIRED, "Do Not Disturb access prevents mute changes (${e.message}).")
                    }
                }
            }

            CanonicalActionId.CONTROL_MEDIA -> {
                val cmd = step.args["cmd"] ?: "play_pause"
                if (step.environment == ActionEnvironment.WINDOWS_PC) {
                    val dev = resolveOnlinePc(connectManager, step.targetIdentifier)
                        ?: return StepExecutionResult(step, ActionExecutionStatus.FAILED, "No paired Windows PC reachable for media control.")
                    val action = when (cmd) {
                        "next" -> "media_next"
                        "prev" -> "media_prev"
                        else -> "media_play_pause"
                    }
                    connectManager.sendRemoteCommand(dev, action, "").fold(
                        onSuccess = { StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, it) },
                        onFailure = { StepExecutionResult(step, ActionExecutionStatus.FAILED, it.message ?: "PC media control failed") }
                    )
                } else {
                    val (ok, msg) = SwiftNotificationListenerService.controlMediaSession(context, cmd)
                    StepExecutionResult(step, if (ok) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED, msg)
                }
            }

            CanonicalActionId.SEARCH_WEB_IMAGES -> {
                val query = step.args["query"].orEmpty().ifBlank { "featured landscape photography" }
                SwiftActionHistoryStore.updateConversationText(searchQuery = query)
                val res = SwiftImageAssistant.searchWebImages(context, query)
                res.fold(
                    onSuccess = { list ->
                        if (list.isEmpty()) {
                            StepExecutionResult(step, ActionExecutionStatus.FAILED, "No web images found for \"$query\".")
                        } else {
                            onArtifactProduced(list.first(), list.first().localCachePath?.let(::File))
                            StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, "Found ${list.size} image(s) for \"$query\".", images = list)
                        }
                    },
                    onFailure = { StepExecutionResult(step, ActionExecutionStatus.FAILED, it.message ?: "Web image search failed.") }
                )
            }

            CanonicalActionId.CREATE_IMAGE -> {
                val prompt = step.args["prompt"].orEmpty().ifBlank { target }
                val res = SwiftImageAssistant.createAiImage(context, prompt)
                res.fold(
                    onSuccess = { img ->
                        onArtifactProduced(img, img.localCachePath?.let(::File))
                        StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, "Created image for \"$prompt\".", images = listOf(img))
                    },
                    onFailure = { StepExecutionResult(step, ActionExecutionStatus.FAILED, it.message ?: "Image creation failed.") }
                )
            }

            CanonicalActionId.FIND_DEVICE_IMAGES -> {
                val found = SwiftImageAssistant.findDeviceImages(context, step.args["query"].orEmpty())
                if (found.isEmpty()) {
                    StepExecutionResult(step, ActionExecutionStatus.FAILED, "No device images matched your query.")
                } else {
                    onArtifactProduced(found.first(), found.first().localCachePath?.let(::File))
                    StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, "Found ${found.size} device photo(s).", images = found)
                }
            }

            CanonicalActionId.SAVE_IMAGE_TO_ALBUM -> {
                val candidate = activeImage
                    ?: return StepExecutionResult(step, ActionExecutionStatus.FAILED, "No image selected or generated yet to save.")
                SwiftImageAssistant.saveImageToAlbum(context, candidate, target.ifBlank { "SWIFT" }).fold(
                    onSuccess = { StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, it) },
                    onFailure = { StepExecutionResult(step, ActionExecutionStatus.FAILED, it.message ?: "Album save failed.") }
                )
            }

            CanonicalActionId.SAVE_TO_LIBRARY -> {
                val candidate = activeImage
                if (candidate != null) {
                    val saved = libraryManager.saveFromChatImage(candidate)
                    val cached = candidate.localCachePath?.let(::File)?.takeIf { it.exists() } ?: run {
                        val bytes = SwiftImageAssistant.resolveImageBytes(context, candidate)
                        if (bytes != null) {
                            val dir = File(context.cacheDir, "swift_transfers").apply { mkdirs() }
                            File(dir, "${saved.fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")}.jpg").apply { writeBytes(bytes) }
                        } else null
                    }
                    onArtifactProduced(candidate, cached)
                    StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, "Saved '${saved.title}' to SWIFT Library.")
                } else if (activeFile != null && activeFile.exists()) {
                    val saved = libraryManager.importFromUri(Uri.fromFile(activeFile)).getOrNull()
                    StepExecutionResult(
                        step,
                        if (saved != null) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED,
                        if (saved != null) "Saved '${saved.title}' to SWIFT Library." else "Could not save file to Library."
                    )
                } else {
                    StepExecutionResult(step, ActionExecutionStatus.FAILED, "Nothing selected yet to save to Library.")
                }
            }

            CanonicalActionId.TRANSFER_TO_DEVICE -> {
                val dev = resolveOnlinePc(connectManager, step.targetIdentifier)
                    ?: return StepExecutionResult(step, ActionExecutionStatus.FAILED, "No paired device available for file transfer. Open SWIFT Connect to pair first.")
                val fileToSend = resolveTransferCandidateFile(context, activeFile, activeImage)
                    ?: return StepExecutionResult(step, ActionExecutionStatus.FAILED, "No file or image available to transfer to ${dev.displayLabel()}.")
                connectManager.sendFileToDevice(dev, fileToSend).fold(
                    onSuccess = { rec ->
                        StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, "Transferred ${rec.fileName} (${rec.totalBytes / 1024} KB) to ${dev.displayLabel()}.")
                    },
                    onFailure = { StepExecutionResult(step, ActionExecutionStatus.FAILED, it.message ?: "Transfer failed.") }
                )
            }

            CanonicalActionId.OPEN_CODE_PROJECT -> {
                val pid = step.targetIdentifier
                if (pid != null) {
                    SwiftActionHistoryStore.updateProjectContext(pid, target)
                    StepExecutionResult(
                        step,
                        ActionExecutionStatus.SUCCEEDED,
                        "Opening project \"$target\" in Coding Studio.",
                        openedProjectId = pid,
                        navigateToScreen = "CODING_STUDIO"
                    )
                } else {
                    StepExecutionResult(
                        step,
                        ActionExecutionStatus.FAILED,
                        "You don't have any saved Coding Studio projects yet. Say \"Build a Python tool\" to create one!"
                    )
                }
            }

            CanonicalActionId.CREATE_CODE_PROJECT -> {
                val (pid, summary) = callbacks.createCodeProject(step.rawClause, null)
                SwiftActionHistoryStore.updateProjectContext(pid, target)
                StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, summary, openedProjectId = pid)
            }

            CanonicalActionId.FIX_OR_DEBUG_CODE -> {
                val codeCtx = step.args["codeContext"].orEmpty()
                if (codeCtx.isBlank()) {
                    StepExecutionResult(step, ActionExecutionStatus.FAILED, "No code snippet or active project found to fix. Paste code or open a Coding Studio project first.")
                } else {
                    val fixed = callbacks.fixCodeWithAi(codeCtx, step.rawClause)
                    StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, fixed)
                }
            }

            CanonicalActionId.WEB_RESEARCH -> {
                val q = step.args["query"].orEmpty().ifBlank { target }
                val res = SwiftResearchEngine.research(context, q)
                res.fold(
                    onSuccess = { rep ->
                        StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, rep.summaryMarkdown, images = rep.relatedImages, researchReport = rep)
                    },
                    onFailure = { StepExecutionResult(step, ActionExecutionStatus.FAILED, it.message ?: "Web research failed.") }
                )
            }

            CanonicalActionId.FIND_FILES -> {
                val q = step.args["query"].orEmpty()
                val items = SwiftFileManager.searchRecentFiles(context, q, 6)
                if (items.isEmpty()) {
                    StepExecutionResult(step, ActionExecutionStatus.FAILED, "No local files matched \"${q.ifBlank { "recent" }}\".")
                } else {
                    val first = items.first()
                    if (first.path.isNotBlank() && File(first.path).exists()) {
                        onArtifactProduced(null, File(first.path))
                    }
                    val lines = items.joinToString("\n") { "• ${it.name} (${it.sizeBytes / 1024} KB)" }
                    StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, "Found ${items.size} file(s):\n$lines")
                }
            }

            CanonicalActionId.CREATE_NOTE, CanonicalActionId.REMIND_OR_SCHEDULE -> {
                val content = step.args["content"].orEmpty().ifBlank { step.rawClause }
                val title = if (step.actionId == CanonicalActionId.REMIND_OR_SCHEDULE) "Reminder from SWIFT" else "Note from SWIFT"
                val msg = callbacks.createNote(title, content)
                StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, msg)
            }

            CanonicalActionId.CHECK_UPDATES -> {
                val upd = updateManager.checkForUpdates()
                val msg = if (upd.updateAvailable) {
                    "A NEW SWIFT UPDATE IS AVAILABLE: v${upd.latestRelease?.versionName}"
                } else {
                    upd.errorMessage ?: "SWIFT ${upd.currentVersion} is up to date."
                }
                StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, msg, navigateToScreen = "UPDATES")
            }

            CanonicalActionId.STREAM_PHONE_SCREEN -> {
                StepExecutionResult(
                    step,
                    ActionExecutionStatus.SUCCEEDED,
                    "Opening SWIFT Connect Screen Streaming (grant MediaProjection consent to start).",
                    navigateToScreen = "CONNECT_HUB"
                )
            }

            CanonicalActionId.PAIR_DEVICE -> {
                connectManager.createPairingCode()
                StepExecutionResult(
                    step,
                    ActionExecutionStatus.SUCCEEDED,
                    "Opening SWIFT Connect multi-phone & PC hub with a fresh 6-digit pairing code.",
                    navigateToScreen = "CONNECT_HUB"
                )
            }

            CanonicalActionId.STEAM_BIG_PICTURE -> {
                val dev = resolveOnlinePc(connectManager, step.targetIdentifier)
                if (dev != null) {
                    connectManager.sendRemoteCommand(dev, "steam_big_picture", "").fold(
                        onSuccess = { StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, it) },
                        onFailure = { StepExecutionResult(step, ActionExecutionStatus.FAILED, it.message ?: "Failed launching Steam on PC.") }
                    )
                } else {
                    connectManager.launchSteamLinkOrPlayStore().fold(
                        onSuccess = { StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, it) },
                        onFailure = { StepExecutionResult(step, ActionExecutionStatus.FAILED, it.message ?: "Steam Link not installed & no online PC paired.") }
                    )
                }
            }

            CanonicalActionId.OPEN_SCREEN -> {
                val route = step.targetIdentifier ?: "ASSISTANT"
                StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, "Opening $target.", navigateToScreen = route)
            }

            CanonicalActionId.LOCK_DEVICE, CanonicalActionId.RESTART_OR_SHUTDOWN_DEVICE -> {
                val dev = resolveOnlinePc(connectManager, step.targetIdentifier)
                if (step.environment == ActionEnvironment.WINDOWS_PC && step.actionId == CanonicalActionId.LOCK_DEVICE && dev != null) {
                    connectManager.sendRemoteCommand(dev, "lock_pc", "").fold(
                        onSuccess = { StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, it) },
                        onFailure = { StepExecutionResult(step, ActionExecutionStatus.FAILED, it.message ?: "Could not lock PC.") }
                    )
                } else {
                    StepExecutionResult(
                        step,
                        ActionExecutionStatus.UNSUPPORTED,
                        "OS power/shutdown actions require your device's system power dialog or Administrator permissions."
                    )
                }
            }

            CanonicalActionId.DELETE_RESOURCE -> {
                val items = libraryManager.items.value
                val hit = items.firstOrNull { it.title.contains(target, true) || it.fileName.contains(target, true) }
                if (hit != null) {
                    libraryManager.deleteItem(hit.id)
                    StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, "Deleted '${hit.title}' from SWIFT Library.")
                } else {
                    StepExecutionResult(step, ActionExecutionStatus.FAILED, "Could not locate \"$target\" in SWIFT Library to delete.")
                }
            }

            CanonicalActionId.SENSITIVE_BLOCKED_OR_CONFIRM -> {
                StepExecutionResult(
                    step,
                    ActionExecutionStatus.UNSUPPORTED,
                    step.safetyReason ?: "This sensitive action is blocked by security policy."
                )
            }

            CanonicalActionId.INSPECT_UI_INTERACTION -> {
                val svc = SwiftAccessibilityService.activeService()
                if (svc != null) {
                    StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, svc.readVisibleScreenSummary())
                } else {
                    val aiOut = callbacks.runAiTask(step.rawClause)
                    StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, aiOut)
                }
            }

            CanonicalActionId.FETCH_WEBPAGE -> {
                val url = step.args["url"].orEmpty().ifBlank { target }
                val (ok, msg) = SwiftScannerAndWebEngine.fetchWebpage(url)
                StepExecutionResult(step, if (ok) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED, msg)
            }

            CanonicalActionId.LIST_DIRECTORY -> {
                val path = step.args["path"].orEmpty().ifBlank { target.ifBlank { "downloads" } }
                val (ok, msg) = SwiftScannerAndWebEngine.listDirectory(context, path)
                StepExecutionResult(step, if (ok) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED, msg)
            }

            CanonicalActionId.SCAN_WIFI -> {
                val res = SwiftScannerAndWebEngine.scanWifiNetworks(context)
                if (!res.ok && !res.missingPermission.isNullOrBlank()) {
                    StepExecutionResult(
                        step = step,
                        status = ActionExecutionStatus.PERMISSION_REQUIRED,
                        message = res.message,
                        pendingConsentKind = "RUNTIME_PERMISSION",
                        pendingConsentDetail = res.missingPermission
                    )
                } else {
                    StepExecutionResult(step, if (res.ok) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED, res.message)
                }
            }

            CanonicalActionId.SCAN_BLUETOOTH -> {
                val res = SwiftScannerAndWebEngine.scanBluetoothDevices(context)
                if (!res.ok && !res.missingPermission.isNullOrBlank()) {
                    StepExecutionResult(
                        step = step,
                        status = ActionExecutionStatus.PERMISSION_REQUIRED,
                        message = res.message,
                        pendingConsentKind = "RUNTIME_PERMISSION",
                        pendingConsentDetail = res.missingPermission
                    )
                } else {
                    StepExecutionResult(step, if (res.ok) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED, res.message)
                }
            }

            CanonicalActionId.GET_CLIPBOARD_HISTORY -> {
                if (step.args["clear"]?.toBooleanStrictOrNull() == true) {
                    SwiftClipboardLocationAndMacroStore.clearClipboardHistory(context)
                    StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, "Cleared SWIFT clipboard history.")
                } else {
                    val msg = SwiftClipboardLocationAndMacroStore.formatClipboardHistoryReport(context)
                    StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, msg)
                }
            }

            CanonicalActionId.GET_LOCATION_HISTORY -> {
                val msg = SwiftClipboardLocationAndMacroStore.formatLocationHistoryReport(context)
                StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, msg)
            }

            CanonicalActionId.CAPTURE_APP_STATE_SNAPSHOT -> {
                val msg = SwiftScannerAndWebEngine.captureAppStateSnapshot(context)
                StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, msg)
            }

            CanonicalActionId.RUN_SANDBOX_SCRIPT -> {
                val lang = step.args["language"].orEmpty().ifBlank { "expr" }
                val script = step.args["script"].orEmpty().ifBlank { target }
                val (ok, msg) = SwiftScannerAndWebEngine.runSandboxScript(lang, script)
                StepExecutionResult(step, if (ok) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED, msg)
            }

            CanonicalActionId.SAVE_MACRO -> {
                val name = step.args["name"].orEmpty().ifBlank { "macro_${System.currentTimeMillis() % 10000}" }
                val cmds = step.args["commands"].orEmpty().ifBlank { target }
                if (cmds.isBlank()) {
                    StepExecutionResult(step, ActionExecutionStatus.FAILED, "Provide commands to store in the macro (e.g., \"save macro morning: check battery and check network\").")
                } else {
                    val saved = SwiftClipboardLocationAndMacroStore.saveMacro(context, name, cmds)
                    StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, "Saved macro '${saved.name}': ${saved.commandsRaw}")
                }
            }

            CanonicalActionId.RUN_MACRO -> {
                val name = step.args["name"].orEmpty().ifBlank { target }
                val macro = SwiftClipboardLocationAndMacroStore.getMacro(context, name)
                    ?: return StepExecutionResult(step, ActionExecutionStatus.FAILED, "No saved macro matched \"$name\". Save one first using save_macro.")
                val installed = AppIntegrationManager.getAllInstalledLaunchableApps(context)
                val paired = connectManager.devices.value
                val nestedPlan = SwiftUniversalPlanner.planActions(
                    rawPrompt = macro.commandsRaw,
                    installedApps = installed,
                    pairedDevices = paired
                )
                val safeSteps = nestedPlan.steps.filter { it.actionId != CanonicalActionId.RUN_MACRO }
                SwiftClipboardLocationAndMacroStore.recordMacroRun(context, macro.name)
                if (safeSteps.isEmpty()) {
                    val aiOut = callbacks.runAiTask(macro.commandsRaw)
                    StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, "Ran macro '${macro.name}':\n$aiOut")
                } else {
                    val subReport = executePlan(
                        context = context,
                        plan = nestedPlan.copy(steps = safeSteps, requiresUserConfirmation = false),
                        callbacks = callbacks
                    )
                    StepExecutionResult(
                        step = step,
                        status = subReport.overallStatus,
                        message = "Macro '${macro.name}' executed:\n${subReport.summaryText}",
                        images = subReport.collectedImages,
                        researchReport = subReport.latestResearchReport,
                        openedProjectId = subReport.openedProjectId,
                        navigateToScreen = subReport.navigateToScreen,
                        pendingConsentKind = subReport.pendingConsentKind,
                        pendingConsentDetail = subReport.pendingConsentDetail,
                        analyzeScreenshotAfter = subReport.analyzeScreenshotAfter
                    )
                }
            }

            CanonicalActionId.COMPOSE_SMS -> {
                val phone = step.args["phone_number"].orEmpty().ifBlank { target }
                val body = step.args["message"].orEmpty()
                val (ok, msg) = withContext(Dispatchers.Main) {
                    SwiftScannerAndWebEngine.composeSms(context, phone, body)
                }
                StepExecutionResult(step, if (ok) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED, msg)
            }

            CanonicalActionId.DIAL_PHONE -> {
                val phone = step.args["phone_number"].orEmpty().ifBlank { target }
                val (ok, msg) = withContext(Dispatchers.Main) {
                    SwiftScannerAndWebEngine.dialPhone(context, phone)
                }
                StepExecutionResult(step, if (ok) ActionExecutionStatus.SUCCEEDED else ActionExecutionStatus.FAILED, msg)
            }

            CanonicalActionId.START_VOICE_TEST,
            CanonicalActionId.RUN_CALCULATOR_OR_CONVERSION,
            CanonicalActionId.SUMMARIZE_OR_EXTRACT,
            CanonicalActionId.TRANSLATE_TEXT,
            CanonicalActionId.AI_CONVERSATION_TASK,
            CanonicalActionId.EDIT_IMAGE,
            CanonicalActionId.GAME_COMMAND,
            CanonicalActionId.GROUP_OR_SESSION_ACTION -> {
                val aiOut = callbacks.runAiTask(step.rawClause)
                StepExecutionResult(step, ActionExecutionStatus.SUCCEEDED, aiOut)
            }
        }
    }

    private suspend fun maybeExecuteMultiPhoneAction(
        context: Context,
        step: SemanticActionStep,
        target: String,
        phoneQuery: String,
        activeImage: ChatImageItem?,
        activeFile: File?,
        connectManager: SwiftConnectManager
    ): StepExecutionResult? {
        val matchedPhones = connectManager.resolveTargetDevices(phoneQuery, platformFilter = "android")
        if (matchedPhones.isEmpty()) {
            return StepExecutionResult(
                step = step,
                status = ActionExecutionStatus.FAILED,
                message = "No paired Android phone matched \"$phoneQuery\". Open SWIFT Connect -> Multi-Phone Fleet to pair your phones first.",
                navigateToScreen = if (step.actionId == CanonicalActionId.PAIR_DEVICE) "CONNECT_HUB" else null
            )
        }

        if (step.actionId == CanonicalActionId.TRANSFER_TO_DEVICE) {
            val fileToSend = resolveTransferCandidateFile(context, activeFile, activeImage)
                ?: return StepExecutionResult(step, ActionExecutionStatus.FAILED, "No file or image ready to send to $phoneQuery.")
            val summary = connectManager.sendFileToMultipleDevices(matchedPhones, fileToSend)
            val status = when {
                summary.succeededCount == summary.totalTargeted -> ActionExecutionStatus.SUCCEEDED
                summary.succeededCount > 0 -> ActionExecutionStatus.PARTIAL
                else -> ActionExecutionStatus.FAILED
            }
            return StepExecutionResult(step, status, summary.toReadableReport())
        }

        val remoteCmd: Pair<String, String>? = when (step.actionId) {
            CanonicalActionId.OPEN_APP -> "open_app" to target
            CanonicalActionId.TAKE_SCREENSHOT -> "take_screenshot" to ""
            CanonicalActionId.WAKE_DEVICE -> "wake_screen" to "Multi-device wake request"
            CanonicalActionId.CHECK_BATTERY -> "battery" to ""
            CanonicalActionId.TOGGLE_FLASHLIGHT -> {
                val on = step.args["enable"]?.toBoolean() ?: true
                (if (on) "flashlight_on" else "flashlight_off") to ""
            }
            CanonicalActionId.CONTROL_VOLUME -> {
                val mode = step.args["mode"] ?: "inspect"
                val cmd = when (mode) {
                    "up" -> "volume_up"
                    "down" -> "volume_down"
                    "unmute" -> "unmute"
                    else -> "mute"
                }
                cmd to ""
            }
            CanonicalActionId.CONTROL_MEDIA -> {
                val c = step.args["cmd"] ?: "play_pause"
                "media_$c" to ""
            }
            else -> null
        }

        if (remoteCmd == null) return null

        val summary = connectManager.executeMultiDeviceCommand(matchedPhones, remoteCmd.first, remoteCmd.second)
        val status = when {
            summary.succeededCount == summary.totalTargeted -> ActionExecutionStatus.SUCCEEDED
            summary.succeededCount > 0 || summary.lockedCount > 0 -> ActionExecutionStatus.PARTIAL
            else -> ActionExecutionStatus.FAILED
        }
        return StepExecutionResult(step, status, summary.toReadableReport())
    }

    private suspend fun resolveTransferCandidateFile(
        context: Context,
        activeFile: File?,
        activeImage: ChatImageItem?
    ): File? {
        activeFile?.takeIf { it.exists() && it.isFile }?.let { return it }
        if (activeImage != null) {
            val bytes = SwiftImageAssistant.resolveImageBytes(context, activeImage)
            if (bytes != null && bytes.isNotEmpty()) {
                val dir = File(context.cacheDir, "swift_transfers").apply { mkdirs() }
                val safeName = activeImage.title.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(32).ifBlank { "swift_image" }
                return File(dir, "$safeName.jpg").apply { writeBytes(bytes) }
            }
        }
        return null
    }

    private fun contextNoteFallback(): String =
        SwiftActionHistoryStore.snapshot().lastNoteContent ?: "Copied from SWIFT"

    private fun resolveOnlinePc(connectManager: SwiftConnectManager, preferredId: String?): com.example.data.model.SwiftPairedDevice? {
        val list = connectManager.devices.value
        if (preferredId != null) {
            list.firstOrNull { it.deviceId == preferredId }?.let { return it }
        }
        return list.firstOrNull { !it.platform.equals("android", true) && it.isOnline }
            ?: list.firstOrNull { it.isOnline }
            ?: list.firstOrNull()
    }
}

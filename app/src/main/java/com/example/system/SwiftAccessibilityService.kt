package com.example.system

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Rect
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference

/**
 * Snapshot of an interactive or readable UI node in the active Android window.
 */
data class UiNodeSnapshot(
    val index: Int,
    val packageName: String,
    val className: String,
    val text: String,
    val contentDescription: String,
    val hintText: String,
    val viewId: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val checkable: Boolean,
    val checked: Boolean,
    val focused: Boolean,
    val enabled: Boolean
) {
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    fun primaryLabel(): String = when {
        text.isNotBlank() -> text
        contentDescription.isNotBlank() -> contentDescription
        hintText.isNotBlank() -> hintText
        viewId.isNotBlank() -> viewId.substringAfterLast('/')
        else -> className.substringAfterLast('.')
    }
}

/**
 * Real Android Accessibility Service enabling authorized autonomous UI interaction (tap, scroll,
 * swipe, semantic click by text/viewId, text input into targeted fields, global navigation actions,
 * structured screen node inspection, and API 30+ hardware-accelerated screenshots).
 *
 * Activated ONLY when the user explicitly turns on SWIFT Accessibility Control in Android Settings.
 */
class SwiftAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "SwiftAccessibilitySvc"
        private var activeRef: WeakReference<SwiftAccessibilityService>? = null

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val _activePackageName = MutableStateFlow("")
        val activePackageName: StateFlow<String> = _activePackageName.asStateFlow()

        @Volatile
        private var lastWindowEventAtMs: Long = 0L

        fun activeService(): SwiftAccessibilityService? = activeRef?.get()

        fun isEnabled(context: Context): Boolean {
            if (activeRef?.get() != null) return true
            return try {
                val enabled = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ).orEmpty()
                enabled.contains(context.packageName, ignoreCase = true)
            } catch (_: Throwable) {
                false
            }
        }

        fun openAccessibilitySettings(context: Context): Boolean {
            return try {
                val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                true
            } catch (e: Exception) {
                Log.w(TAG, "Failed opening accessibility settings: ${e.message}")
                false
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeRef = WeakReference(this)
        _isRunning.value = true
        Log.i(TAG, "SWIFT Accessibility Service connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString()?.takeIf { it.isNotBlank() }
        if (pkg != null) {
            _activePackageName.value = pkg
        }
        lastWindowEventAtMs = System.currentTimeMillis()
    }

    override fun onInterrupt() {
        Log.w(TAG, "SWIFT Accessibility Service interrupted")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (activeRef?.get() === this) {
            activeRef = null
        }
        _isRunning.value = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (activeRef?.get() === this) {
            activeRef = null
        }
        _isRunning.value = false
        super.onDestroy()
    }

    fun tapAt(x: Float, y: Float, onComplete: ((Boolean) -> Unit)? = null): Boolean {
        val metrics = resources.displayMetrics
        val safeX = x.coerceIn(1f, (metrics.widthPixels - 1).coerceAtLeast(2).toFloat())
        val safeY = y.coerceIn(1f, (metrics.heightPixels - 1).coerceAtLeast(2).toFloat())
        val path = Path().apply { moveTo(safeX, safeY) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 65L))
            .build()
        return dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    onComplete?.invoke(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    onComplete?.invoke(false)
                }
            },
            null
        )
    }

    fun scroll(direction: String, onComplete: ((Boolean) -> Unit)? = null): Boolean {
        val metrics = resources.displayMetrics
        val w = metrics.widthPixels.coerceAtLeast(360).toFloat()
        val h = metrics.heightPixels.coerceAtLeast(640).toFloat()
        val dir = direction.lowercase().trim()

        val (startX, startY, endX, endY) = when (dir) {
            "up" -> listOf(w * 0.5f, h * 0.30f, w * 0.5f, h * 0.72f)
            "left" -> listOf(w * 0.22f, h * 0.5f, w * 0.78f, h * 0.5f)
            "right" -> listOf(w * 0.78f, h * 0.5f, w * 0.22f, h * 0.5f)
            else -> listOf(w * 0.5f, h * 0.72f, w * 0.5f, h * 0.28f) // "down" scrolls content down
        }

        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 280L))
            .build()
        return dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    onComplete?.invoke(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    onComplete?.invoke(false)
                }
            },
            null
        )
    }

    fun dumpInteractiveTree(maxNodes: Int = 70): List<UiNodeSnapshot> {
        val out = mutableListOf<UiNodeSnapshot>()
        val roots = collectCandidateRoots()
        for (root in roots) {
            collectInteractiveNodes(root, out, maxNodes)
            if (out.size >= maxNodes) break
        }
        return out
    }

    fun formatTreeForAgent(maxNodes: Int = 55): String {
        val nodes = dumpInteractiveTree(maxNodes)
        if (nodes.isEmpty()) {
            val activePkg = rootInActiveWindow?.packageName?.toString() ?: _activePackageName.value.ifBlank { "unknown" }
            return "Active package: $activePkg | No visible interactive UI nodes exposed."
        }
        val pkg = nodes.first().packageName.ifBlank { _activePackageName.value.ifBlank { "unknown" } }
        val sb = StringBuilder()
        sb.appendLine("Active package: $pkg (${nodes.size} visible nodes)")
        nodes.forEach { n ->
            val flags = buildList {
                if (n.clickable) add("clickable")
                if (n.editable) add("editable")
                if (n.scrollable) add("scrollable")
                if (n.checkable) add(if (n.checked) "checked" else "unchecked")
                if (n.focused) add("focused")
            }.joinToString(",")
            val cls = n.className.substringAfterLast('.')
            val vid = n.viewId.substringAfterLast('/').takeIf { it.isNotBlank() }?.let { " id=$it" }.orEmpty()
            val desc = n.contentDescription.takeIf { it.isNotBlank() && it != n.text }?.let { " desc=\"${it.take(50)}\"" }.orEmpty()
            val hint = n.hintText.takeIf { it.isNotBlank() }?.let { " hint=\"${it.take(40)}\"" }.orEmpty()
            val txt = n.text.takeIf { it.isNotBlank() }?.let { " \"${it.take(70)}\"" }.orEmpty()
            sb.appendLine("[${n.index}] $cls$txt$desc$hint$vid [$flags] @(${n.centerX.toInt()},${n.centerY.toInt()})")
        }
        return sb.toString().trim()
    }

    fun clickNodeByIndex(index: Int): Boolean {
        val snap = dumpInteractiveTree(100).firstOrNull { it.index == index } ?: return false
        return clickMatchingRawNode { node ->
            val rect = Rect()
            node.getBoundsInScreen(rect)
            rect.left == snap.left && rect.top == snap.top && rect.right == snap.right && rect.bottom == snap.bottom
        } ?: tapAt(snap.centerX, snap.centerY)
    }

    fun clickNodeByText(
        query: String,
        exact: Boolean = false,
        excludeExact: Set<String> = emptySet()
    ): Boolean {
        val needle = query.trim().lowercase()
        if (needle.isBlank()) return false
        val excluded = excludeExact.map { it.trim().lowercase() }.toSet()

        val roots = collectCandidateRoots()
        val exactCandidates = mutableListOf<AccessibilityNodeInfo>()
        val partialCandidates = mutableListOf<AccessibilityNodeInfo>()

        for (root in roots) {
            findMatchingNodes(root, needle, excluded, exactCandidates, partialCandidates)
        }

        val ordered = if (exact) exactCandidates else (exactCandidates + partialCandidates)
        // Prefer interactive clickable targets first
        val sorted = ordered.sortedByDescending { node ->
            var score = 0
            if (node.isClickable) score += 4
            if (findClickableTarget(node) != null) score += 2
            if (node.isEnabled) score += 1
            score
        }

        for (node in sorted) {
            if (clickNodeOrAncestor(node)) return true
        }
        return false
    }

    fun longClickNodeByText(query: String): Boolean {
        val needle = query.trim().lowercase()
        if (needle.isBlank()) return false
        val exact = mutableListOf<AccessibilityNodeInfo>()
        val partial = mutableListOf<AccessibilityNodeInfo>()
        for (root in collectCandidateRoots()) {
            findMatchingNodes(root, needle, emptySet(), exact, partial)
        }
        for (node in exact + partial) {
            var cur: AccessibilityNodeInfo? = node
            repeat(5) {
                if (cur != null && cur!!.isLongClickable && cur!!.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) {
                    return true
                }
                cur = cur?.parent
            }
        }
        return false
    }

    fun typeTextIntoFocused(text: String): Boolean = typeIntoField(targetHint = null, text = text, pressEnter = false)

    fun typeIntoField(
        targetHint: String?,
        text: String,
        pressEnter: Boolean = false
    ): Boolean {
        val roots = collectCandidateRoots()
        val hintLower = targetHint?.trim()?.lowercase().orEmpty()
        var targetNode: AccessibilityNodeInfo? = null

        if (hintLower.isNotBlank()) {
            for (root in roots) {
                targetNode = findMatchingEditableNode(root, hintLower)
                if (targetNode != null) break
            }
        }
        if (targetNode == null) {
            for (root in roots) {
                targetNode = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
                    ?: findFirstEditableNode(root)
                if (targetNode != null) break
            }
        }
        // Fallback: tap a visible search icon/bar if hint looks like search and no edit box is open yet
        if (targetNode == null && (hintLower.isBlank() || hintLower.contains("search"))) {
            if (clickNodeByText("Search", exact = false)) {
                SystemClockSafeWait(350)
                for (root in collectCandidateRoots()) {
                    targetNode = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
                        ?: findFirstEditableNode(root)
                    if (targetNode != null) break
                }
            }
        }
        val edit = targetNode ?: return false

        edit.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        edit.performAction(AccessibilityNodeInfo.ACTION_CLICK)

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        var ok = edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!ok) {
            ok = pasteViaClipboardFallback(edit, text)
        }

        if (ok && pressEnter) {
            var submitted = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                submitted = edit.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            }
            if (!submitted) {
                val submitLabels = listOf("Search", "Send", "Go", "Done", "Submit", "Next")
                for (lbl in submitLabels) {
                    if (clickNodeByText(lbl, exact = false)) {
                        break
                    }
                }
            }
        }
        return ok
    }

    suspend fun scrollAndFindAndClick(
        query: String,
        direction: String = "down",
        maxSwipes: Int = 5
    ): Boolean {
        if (clickNodeByText(query)) return true
        repeat(maxSwipes.coerceIn(1, 10)) {
            if (!scroll(direction)) return false
            delay(550)
            if (clickNodeByText(query)) return true
        }
        return false
    }

    suspend fun waitForAnyNodeText(
        candidates: List<String>,
        forbiddenExact: Set<String> = emptySet(),
        timeoutMs: Long = 4500L
    ): UiNodeSnapshot? {
        val needles = candidates.map { it.trim().lowercase() }.filter { it.isNotBlank() }
        val forbidden = forbiddenExact.map { it.trim().lowercase() }.toSet()
        val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(300L)
        while (System.currentTimeMillis() <= deadline) {
            val nodes = dumpInteractiveTree(90)
            val hit = nodes.firstOrNull { node ->
                val txt = node.text.trim().lowercase()
                val desc = node.contentDescription.trim().lowercase()
                val vid = node.viewId.substringAfterLast('/').lowercase()
                if (txt in forbidden || desc in forbidden) return@firstOrNull false
                needles.any { n ->
                    txt == n || desc == n || txt.contains(n) || desc.contains(n) || vid.contains(n)
                }
            }
            if (hit != null) return hit
            delay(220)
        }
        return null
    }

    fun performSystemNavigation(target: String): Boolean {
        val action = when (target.lowercase().trim()) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents", "recent", "overview" -> GLOBAL_ACTION_RECENTS
            "notifications", "notification_shade" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS
            else -> GLOBAL_ACTION_HOME
        }
        return performGlobalAction(action)
    }

    fun readVisibleScreenSummary(maxItems: Int = 25): String {
        val nodes = dumpInteractiveTree(maxItems)
        if (nodes.isEmpty()) {
            val root = rootInActiveWindow ?: return "No active window tree available."
            val items = mutableListOf<String>()
            collectNodeText(root, items, maxItems)
            return if (items.isEmpty()) {
                "Active app (${root.packageName ?: "unknown"}) exposes no readable text labels."
            } else {
                "Screen (${root.packageName ?: "active window"}): " + items.joinToString(" | ")
            }
        }
        val pkg = nodes.first().packageName.ifBlank { "active window" }
        val labels = nodes.map { it.primaryLabel() }.filter { it.isNotBlank() }.distinct().take(maxItems)
        return "Screen ($pkg): ${labels.joinToString(" | ")}"
    }

    fun captureScreenshotBitmap(onBitmap: (Bitmap?) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            onBitmap(null)
            return
        }
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val buffer = screenshot.hardwareBuffer
                        try {
                            val wrapped = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                            val software = wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                            wrapped?.recycle()
                            onBitmap(software)
                        } catch (e: Exception) {
                            Log.e(TAG, "Screenshot wrap failed: ${e.message}", e)
                            onBitmap(null)
                        } finally {
                            buffer.close()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        Log.w(TAG, "Accessibility takeScreenshot failed with errorCode=$errorCode")
                        onBitmap(null)
                    }
                }
            )
        } catch (e: Exception) {
            Log.e(TAG, "takeScreenshot threw: ${e.message}", e)
            onBitmap(null)
        }
    }

    private fun collectCandidateRoots(): List<AccessibilityNodeInfo> {
        val list = mutableListOf<AccessibilityNodeInfo>()
        rootInActiveWindow?.let { list.add(it) }
        try {
            windows?.forEach { win ->
                val wRoot = win.root
                if (wRoot != null && list.none { it == wRoot }) {
                    list.add(wRoot)
                }
            }
        } catch (_: Throwable) {
        }
        return list
    }

    private fun collectInteractiveNodes(
        node: AccessibilityNodeInfo?,
        out: MutableList<UiNodeSnapshot>,
        maxNodes: Int
    ) {
        if (node == null || out.size >= maxNodes) return
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val txt = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            node.hintText?.toString()?.trim().orEmpty()
        } else {
            ""
        }
        val vid = node.viewIdResourceName?.trim().orEmpty()
        val interesting = node.isVisibleToUser && (rect.width() > 0 && rect.height() > 0) &&
            (txt.isNotBlank() || desc.isNotBlank() || hint.isNotBlank() ||
                node.isClickable || node.isEditable || node.isCheckable)

        if (interesting) {
            out.add(
                UiNodeSnapshot(
                    index = out.size,
                    packageName = node.packageName?.toString().orEmpty(),
                    className = node.className?.toString().orEmpty(),
                    text = txt,
                    contentDescription = desc,
                    hintText = hint,
                    viewId = vid,
                    left = rect.left,
                    top = rect.top,
                    right = rect.right,
                    bottom = rect.bottom,
                    clickable = node.isClickable,
                    editable = node.isEditable,
                    scrollable = node.isScrollable,
                    checkable = node.isCheckable,
                    checked = node.isChecked,
                    focused = node.isFocused,
                    enabled = node.isEnabled
                )
            )
        }
        for (i in 0 until node.childCount) {
            if (out.size >= maxNodes) break
            collectInteractiveNodes(node.getChild(i), out, maxNodes)
        }
    }

    private fun findMatchingNodes(
        node: AccessibilityNodeInfo?,
        needle: String,
        excluded: Set<String>,
        exactOut: MutableList<AccessibilityNodeInfo>,
        partialOut: MutableList<AccessibilityNodeInfo>
    ) {
        if (node == null) return
        if (node.isVisibleToUser) {
            val txt = node.text?.toString()?.trim()?.lowercase().orEmpty()
            val desc = node.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
            val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                node.hintText?.toString()?.trim()?.lowercase().orEmpty()
            } else {
                ""
            }
            val vid = node.viewIdResourceName?.substringAfterLast('/')?.lowercase().orEmpty()

            if (txt !in excluded && desc !in excluded) {
                when {
                    txt == needle || desc == needle || hint == needle -> exactOut.add(node)
                    txt.contains(needle) || desc.contains(needle) || hint.contains(needle) || vid == needle -> partialOut.add(node)
                }
            }
        }
        for (i in 0 until node.childCount) {
            findMatchingNodes(node.getChild(i), needle, excluded, exactOut, partialOut)
        }
    }

    private fun findClickableTarget(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        var cur = node
        repeat(5) {
            if (cur == null) return null
            if (cur!!.isClickable && cur!!.isEnabled) return cur
            cur = cur?.parent
        }
        return null
    }

    private fun clickNodeOrAncestor(node: AccessibilityNodeInfo): Boolean {
        val clickable = findClickableTarget(node)
        if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return true
        }
        if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return true
        }
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (rect.width() > 2 && rect.height() > 2) {
            return tapAt(rect.exactCenterX(), rect.exactCenterY())
        }
        return false
    }

    private fun clickMatchingRawNode(predicate: (AccessibilityNodeInfo) -> Boolean): Boolean? {
        fun search(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (predicate(node)) return node
            for (i in 0 until node.childCount) {
                val hit = search(node.getChild(i))
                if (hit != null) return hit
            }
            return null
        }
        for (root in collectCandidateRoots()) {
            val hit = search(root)
            if (hit != null) return clickNodeOrAncestor(hit)
        }
        return null
    }

    private fun findMatchingEditableNode(node: AccessibilityNodeInfo?, hintLower: String): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable && node.isVisibleToUser) {
            val txt = node.text?.toString()?.trim()?.lowercase().orEmpty()
            val desc = node.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
            val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                node.hintText?.toString()?.trim()?.lowercase().orEmpty()
            } else {
                ""
            }
            val vid = node.viewIdResourceName?.substringAfterLast('/')?.lowercase().orEmpty()
            if (txt.contains(hintLower) || desc.contains(hintLower) || hint.contains(hintLower) || vid.contains(hintLower)) {
                return node
            }
        }
        for (i in 0 until node.childCount) {
            val hit = findMatchingEditableNode(node.getChild(i), hintLower)
            if (hit != null) return hit
        }
        return null
    }

    private fun pasteViaClipboardFallback(node: AccessibilityNodeInfo, text: String): Boolean {
        return try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
            cm.setPrimaryClip(ClipData.newPlainText("swift_input", text))
            node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        } catch (_: Throwable) {
            false
        }
    }

    private fun SystemClockSafeWait(ms: Long) {
        try {
            Thread.sleep(ms.coerceIn(50L, 1000L))
        } catch (_: InterruptedException) {
        }
    }

    private fun findFirstEditableNode(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val hit = findFirstEditableNode(node.getChild(i))
            if (hit != null) return hit
        }
        return null
    }

    private fun collectNodeText(node: AccessibilityNodeInfo?, out: MutableList<String>, limit: Int) {
        if (node == null || out.size >= limit) return
        val label = node.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
            ?: node.contentDescription?.toString()?.trim()?.takeIf { it.isNotBlank() }
        if (label != null && label !in out) {
            out.add(label.take(80))
        }
        for (i in 0 until node.childCount) {
            if (out.size >= limit) break
            collectNodeText(node.getChild(i), out, limit)
        }
    }
}


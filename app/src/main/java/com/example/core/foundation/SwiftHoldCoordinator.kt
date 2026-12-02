package com.example.core.foundation

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class HoldSurface(val label: String) {
    PHONE_UI("Phone Screen"),
    BROWSER("Web Browser"),
    DESKTOP("Windows PC")
}

enum class HoldActor(val raw: String) {
    USER("user"),
    AGENT("agent")
}

data class ActiveHold(
    val id: String = "h_${UUID.randomUUID().toString().take(10)}",
    val threadId: String,
    val surface: HoldSurface,
    val by: HoldActor,
    val reason: String,
    val isOpen: Boolean = true,
    val startedAtMs: Long = System.currentTimeMillis(),
    val doneAtMs: Long? = null
)

/**
 * Human-in-the-Loop Handover & Hold Coordinator (adapted from nanoMuse `Holds` protocol).
 * Allows the user to tap "Take Over" or the agent to yield control for logins, 2FA, CAPTCHAs,
 * or payments, pausing UI automation cleanly until the user taps "Done · Resume SWIFT".
 */
object SwiftHoldCoordinator {

    private const val DEFAULT_HOLD_TIMEOUT_MS = 10 * 60_000L

    private val _activeHolds = MutableStateFlow<List<ActiveHold>>(emptyList())
    val activeHolds: StateFlow<List<ActiveHold>> = _activeHolds.asStateFlow()

    private val waiters = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    fun requestAgentHold(
        threadId: String,
        surface: HoldSurface,
        reason: String
    ): ActiveHold {
        return openHold(
            threadId = threadId,
            surface = surface,
            by = HoldActor.AGENT,
            reason = reason.ifBlank { "Waiting for you to finish signing in or verifying." }
        )
    }

    fun startUserTakeover(
        threadId: String,
        surface: HoldSurface,
        reason: String = "You took manual control — tap Done when ready for SWIFT to resume."
    ): ActiveHold {
        return openHold(threadId, surface, HoldActor.USER, reason)
    }

    @Synchronized
    private fun openHold(
        threadId: String,
        surface: HoldSurface,
        by: HoldActor,
        reason: String
    ): ActiveHold {
        val key = keyFor(threadId, surface)
        val existing = _activeHolds.value.firstOrNull { it.isOpen && it.threadId == threadId && it.surface == surface }
        if (existing != null) {
            return existing
        }
        val hold = ActiveHold(
            threadId = threadId,
            surface = surface,
            by = by,
            reason = reason,
            isOpen = true
        )
        waiters[key] = CompletableDeferred()
        _activeHolds.value = listOf(hold) + _activeHolds.value
        return hold
    }

    @Synchronized
    fun releaseHold(holdId: String): ActiveHold? {
        val current = _activeHolds.value.firstOrNull { it.id == holdId && it.isOpen } ?: return null
        val closed = current.copy(isOpen = false, doneAtMs = System.currentTimeMillis())
        _activeHolds.value = _activeHolds.value.filterNot { it.id == holdId }
        waiters.remove(keyFor(current.threadId, current.surface))?.complete(Unit)
        return closed
    }

    @Synchronized
    fun releaseAllForThread(threadId: String) {
        val matching = _activeHolds.value.filter { it.threadId == threadId }
        _activeHolds.value = _activeHolds.value.filterNot { it.threadId == threadId }
        matching.forEach { h ->
            waiters.remove(keyFor(h.threadId, h.surface))?.complete(Unit)
        }
    }

    fun isHeld(threadId: String, surface: HoldSurface): Boolean =
        _activeHolds.value.any { it.isOpen && it.threadId == threadId && it.surface == surface }

    /**
     * Suspends UI automation while a hold is active on [threadId] + [surface].
     * Returns true if the hold was released normally or wasn't held; false if timed out.
     */
    suspend fun awaitHoldRelease(
        threadId: String,
        surface: HoldSurface,
        timeoutMs: Long = DEFAULT_HOLD_TIMEOUT_MS
    ): Boolean {
        val waiter = waiters[keyFor(threadId, surface)] ?: return true
        return withTimeoutOrNull(timeoutMs) {
            waiter.await()
            true
        } ?: false
    }

    private fun keyFor(threadId: String, surface: HoldSurface): String = "${threadId}::${surface.name}"
}

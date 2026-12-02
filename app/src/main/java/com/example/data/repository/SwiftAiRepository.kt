package com.example.data.repository

import android.content.Context
import com.example.data.ai.AiConnectionTestResult
import com.example.data.ai.AiDiagnosticsSnapshot
import com.example.data.ai.AiResponseResult
import com.example.data.ai.SwiftAiDiagnostics
import com.example.data.ai.SwiftAiService
import com.example.util.inspectAppCheckConfiguration
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Base Repository managing Gemini AI Communication via Firebase AI Logic + App Check.
 * Validates actual Firebase & App Check configuration without leaking any keys or secrets.
 */
open class SwiftAiRepository(private val context: Context? = null) {

    private val swiftAiService = SwiftAiService(context)

    val diagnostics: StateFlow<AiDiagnosticsSnapshot>
        get() = SwiftAiDiagnostics.snapshot

    /**
     * Checks genuine Firebase & App Check configuration status (no hardcoded true fallback).
     */
    fun isAiConfigured(): Boolean {
        val ctx = context ?: return false
        return inspectAppCheckConfiguration(ctx).isValid
    }

    /**
     * Sends a text prompt to the Gemini model and returns the response string.
     */
    open suspend fun sendPrompt(prompt: String): String {
        return swiftAiService.sendMessage(prompt)
    }

    /**
     * Sends a prompt and returns structured response + source/error diagnostics.
     */
    open suspend fun sendPromptDetailed(
        prompt: String,
        onPartialText: (String) -> Unit = {}
    ): AiResponseResult {
        return swiftAiService.sendMessageDetailed(prompt, onPartialText = onPartialText)
    }

    /**
     * Streams responses chunk-by-chunk for real-time response rendering.
     */
    open fun streamPrompt(prompt: String): Flow<String> {
        return swiftAiService.sendMessageStream(prompt)
    }

    /**
     * Probes live connectivity and Gemini response latency.
     */
    open suspend fun testConnection(): AiConnectionTestResult {
        return swiftAiService.testConnection()
    }

    /**
     * Edits content or optimizes code snippets.
     */
    open suspend fun editCodeOrText(content: String, action: String): String {
        return swiftAiService.editContent(content, action)
    }
}

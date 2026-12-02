package com.raikaai.app.core.engine

import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.GenerateContentRequest
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.raikaai.app.util.KLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Optional on-device co-processor backed by Android AICore / ML Kit GenAI
 * (Gemini Nano). Used opportunistically for lightweight tasks such as `/btw`
 * or rolling-summary compaction when no local LiteRT model is loaded.
 *
 * Gracefully returns null on devices without AICore support.
 */
object AiCoreAssistant {
    private const val TAG = "AiCoreAssistant"

    @Volatile
    private var client: GenerativeModel? = null

    @Volatile
    private var unavailableCached: Boolean = false

    private fun getOrCreateClient(): GenerativeModel? {
        if (unavailableCached) return null
        client?.let { return it }
        return synchronized(this) {
            if (unavailableCached) return null
            client ?: runCatching { Generation.getClient() }
                .onFailure {
                    unavailableCached = true
                    KLog.d(TAG, "AICore Generation client unavailable: ${it.message}")
                }.getOrNull()
                ?.also { client = it }
        }
    }

    /** Returns true when Gemini Nano via AICore is already downloaded and ready. */
    suspend fun isAvailable(): Boolean =
        withContext(Dispatchers.IO) {
            val model = getOrCreateClient() ?: return@withContext false
            runCatching { model.checkStatus() == FeatureStatus.AVAILABLE }
                .onFailure { KLog.d(TAG, "AICore status check failed: ${it.message}") }
                .getOrDefault(false)
        }

    /** Generates a concise response on AICore if available; returns null otherwise. */
    suspend fun generateIfAvailable(prompt: String): String? =
        withContext(Dispatchers.IO) {
            val model = getOrCreateClient() ?: return@withContext null
            runCatching {
                if (model.checkStatus() != FeatureStatus.AVAILABLE) return@withContext null
                val request = GenerateContentRequest.Builder(TextPart(prompt)).build()
                val response = model.generateContent(request)
                response.candidates.firstOrNull()?.text?.trim()?.takeIf { it.isNotEmpty() }
            }.onFailure {
                KLog.w(TAG, "AICore generateContent failed: ${it.message}")
            }.getOrNull()
        }

    fun close() {
        synchronized(this) {
            runCatching { client?.close() }
            client = null
        }
    }
}

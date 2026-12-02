package com.raikaai.app.core.engine

import com.raikaai.app.data.ChatConstants
import java.security.MessageDigest

/**
 * Pure session-matching and backend-fallback logic for [LiteRtEngineManager].
 *
 * Kept free of Android/JNI types so it can be thoroughly unit-tested on the JVM.
 */
object LiteRtSessionCache {
    data class SessionFingerprint(
        val modelPath: String,
        val backend: String,
        val systemPromptHash: String,
        val temperature: Float,
        val topK: Int,
        val topP: Float,
        val toolsSignature: String,
    )

    data class TurnMessage(
        val role: String,
        val content: String,
    )

    sealed interface CacheDecision {
        /** Cached native Conversation matches prefix; send only the latest delta turn. */
        data object ReuseWarmCache : CacheDecision

        /** Prefix diverged (edit, branch, switch, compaction, config change); rebuild Conversation. */
        data class Rebuild(val reason: String) : CacheDecision
    }

    fun buildFingerprint(
        modelPath: String,
        backend: String,
        systemPrompt: String,
        temperature: Float,
        topK: Int,
        topP: Float,
        toolsSignature: String,
    ): SessionFingerprint =
        SessionFingerprint(
            modelPath = modelPath,
            backend = ChatConstants.normalizeBackend(backend),
            systemPromptHash = sha256Hex(systemPrompt),
            temperature = temperature,
            topK = topK,
            topP = topP,
            toolsSignature = toolsSignature,
        )

    fun historyDigest(messages: List<TurnMessage>): String {
        val sb = StringBuilder()
        messages.forEachIndexed { idx, msg ->
            sb.append(idx).append(':').append(msg.role.lowercase()).append(':').append(msg.content).append('\n')
        }
        return sha256Hex(sb.toString())
    }

    /**
     * Decides whether an existing cached [Conversation] for [cachedSessionId] can
     * serve the next turn without recreating the native session and re-prefilling
     * the entire prefix KV-cache.
     */
    fun evaluateCacheReuse(
        cachedSessionId: String?,
        cachedFingerprint: SessionFingerprint?,
        cachedHistoryDigests: List<String>,
        requestedSessionId: String,
        requestedFingerprint: SessionFingerprint,
        historyPrefix: List<TurnMessage>,
        estimatedUsedTokens: Int,
        tokenBudget: Int,
    ): CacheDecision {
        if (cachedSessionId == null || cachedFingerprint == null) {
            return CacheDecision.Rebuild("no_cached_session")
        }
        if (cachedSessionId != requestedSessionId) {
            return CacheDecision.Rebuild("session_changed")
        }
        if (cachedFingerprint != requestedFingerprint) {
            return CacheDecision.Rebuild("config_changed")
        }
        if (tokenBudget > 0 && estimatedUsedTokens >= (tokenBudget * 0.90).toInt()) {
            return CacheDecision.Rebuild("budget_threshold")
        }
        if (historyPrefix.size < cachedHistoryDigests.size) {
            return CacheDecision.Rebuild("history_shrunk_or_branched")
        }
        val prefixToCompare = historyPrefix.take(cachedHistoryDigests.size)
        val expectedDigest = cachedHistoryDigests.lastOrNull()
        val actualDigest = if (prefixToCompare.isEmpty()) "" else historyDigest(prefixToCompare)
        if (cachedHistoryDigests.isNotEmpty() && actualDigest != expectedDigest) {
            return CacheDecision.Rebuild("prefix_modified")
        }
        // Only warm-reuse when the delta since last cached turn is at most 1 assistant
        // + 1 user (or 0 if first incremental follow-up) — if multiple missed turns exist,
        // rebuilding with initialMessages ensures strict parity.
        val unseenTurns = historyPrefix.size - cachedHistoryDigests.size
        if (unseenTurns > 2) {
            return CacheDecision.Rebuild("unseen_turns=$unseenTurns")
        }
        return CacheDecision.ReuseWarmCache
    }

    /**
     * Returns the ordered list of hardware acceleration backends to try.
     * Supports NPU -> GPU -> CPU graceful fallback.
     */
    fun backendFallbackChain(requestedBackend: String): List<String> =
        when (ChatConstants.normalizeBackend(requestedBackend)) {
            ChatConstants.BACKEND_NPU -> listOf(ChatConstants.BACKEND_NPU, ChatConstants.BACKEND_GPU, ChatConstants.BACKEND_CPU)
            ChatConstants.BACKEND_CPU -> listOf(ChatConstants.BACKEND_CPU)
            else -> listOf(ChatConstants.BACKEND_GPU, ChatConstants.BACKEND_CPU)
        }

    internal fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}

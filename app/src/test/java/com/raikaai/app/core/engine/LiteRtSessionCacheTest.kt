package com.raikaai.app.core.engine

import com.raikaai.app.data.ChatConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteRtSessionCacheTest {
    private fun fp(
        model: String = "/models/gemma4.litertlm",
        backend: String = "GPU",
        sys: String = "You are Raika.",
        tools: String = "t1",
    ) = LiteRtSessionCache.buildFingerprint(
        modelPath = model,
        backend = backend,
        systemPrompt = sys,
        temperature = 0.2f,
        topK = 40,
        topP = 0.9f,
        toolsSignature = tools,
    )

    @Test
    fun rebuildsWhenNoCachedSession() {
        val decision =
            LiteRtSessionCache.evaluateCacheReuse(
                cachedSessionId = null,
                cachedFingerprint = null,
                cachedPrefixCount = 0,
                cachedPrefixDigest = "",
                requestedSessionId = "chat_1",
                requestedFingerprint = fp(),
                historyPrefix = emptyList(),
                estimatedUsedTokens = 0,
                tokenBudget = 2048,
            )
        assertTrue(decision is LiteRtSessionCache.CacheDecision.Rebuild)
    }

    @Test
    fun reusesWarmCacheWhenSessionAndPrefixMatch() {
        val prefix =
            listOf(
                LiteRtSessionCache.TurnMessage("user", "Hello"),
                LiteRtSessionCache.TurnMessage("assistant", "Hi!"),
            )
        val digest = LiteRtSessionCache.historyDigest(prefix)
        val decision =
            LiteRtSessionCache.evaluateCacheReuse(
                cachedSessionId = "chat_1",
                cachedFingerprint = fp(),
                cachedPrefixCount = prefix.size,
                cachedPrefixDigest = digest,
                requestedSessionId = "chat_1",
                requestedFingerprint = fp(),
                historyPrefix = prefix,
                estimatedUsedTokens = 120,
                tokenBudget = 2048,
            )
        assertEquals(LiteRtSessionCache.CacheDecision.ReuseWarmCache, decision)
    }

    @Test
    fun rebuildsOnSessionChangeConfigChangeOrBudgetThreshold() {
        val prefix = listOf(LiteRtSessionCache.TurnMessage("user", "Hello"))
        val digest = LiteRtSessionCache.historyDigest(prefix)

        val switched =
            LiteRtSessionCache.evaluateCacheReuse(
                cachedSessionId = "chat_1",
                cachedFingerprint = fp(),
                cachedPrefixCount = prefix.size,
                cachedPrefixDigest = digest,
                requestedSessionId = "chat_2",
                requestedFingerprint = fp(),
                historyPrefix = prefix,
                estimatedUsedTokens = 100,
                tokenBudget = 2048,
            )
        assertTrue(switched is LiteRtSessionCache.CacheDecision.Rebuild)

        val configChanged =
            LiteRtSessionCache.evaluateCacheReuse(
                cachedSessionId = "chat_1",
                cachedFingerprint = fp(sys = "old"),
                cachedPrefixCount = prefix.size,
                cachedPrefixDigest = digest,
                requestedSessionId = "chat_1",
                requestedFingerprint = fp(sys = "new"),
                historyPrefix = prefix,
                estimatedUsedTokens = 100,
                tokenBudget = 2048,
            )
        assertTrue(configChanged is LiteRtSessionCache.CacheDecision.Rebuild)

        val nearBudget =
            LiteRtSessionCache.evaluateCacheReuse(
                cachedSessionId = "chat_1",
                cachedFingerprint = fp(),
                cachedPrefixCount = prefix.size,
                cachedPrefixDigest = digest,
                requestedSessionId = "chat_1",
                requestedFingerprint = fp(),
                historyPrefix = prefix,
                estimatedUsedTokens = 1900,
                tokenBudget = 2048,
            )
        assertTrue(nearBudget is LiteRtSessionCache.CacheDecision.Rebuild)
    }

    @Test
    fun rebuildsWhenPrefixEditedOrBranched() {
        val oldPrefix =
            listOf(
                LiteRtSessionCache.TurnMessage("user", "Hello"),
                LiteRtSessionCache.TurnMessage("assistant", "Hi"),
            )
        val oldDigest = LiteRtSessionCache.historyDigest(oldPrefix)
        val editedPrefix =
            listOf(
                LiteRtSessionCache.TurnMessage("user", "Hello edited"),
                LiteRtSessionCache.TurnMessage("assistant", "Hi"),
            )
        val decision =
            LiteRtSessionCache.evaluateCacheReuse(
                cachedSessionId = "chat_1",
                cachedFingerprint = fp(),
                cachedPrefixCount = oldPrefix.size,
                cachedPrefixDigest = oldDigest,
                requestedSessionId = "chat_1",
                requestedFingerprint = fp(),
                historyPrefix = editedPrefix,
                estimatedUsedTokens = 100,
                tokenBudget = 2048,
            )
        assertTrue(decision is LiteRtSessionCache.CacheDecision.Rebuild)
    }

    @Test
    fun backendFallbackChainOrdersProperly() {
        assertEquals(
            listOf(ChatConstants.BACKEND_NPU, ChatConstants.BACKEND_GPU, ChatConstants.BACKEND_CPU),
            LiteRtSessionCache.backendFallbackChain("NPU"),
        )
        assertEquals(
            listOf(ChatConstants.BACKEND_GPU, ChatConstants.BACKEND_CPU),
            LiteRtSessionCache.backendFallbackChain("GPU"),
        )
        assertEquals(
            listOf(ChatConstants.BACKEND_CPU),
            LiteRtSessionCache.backendFallbackChain("CPU"),
        )
    }
}

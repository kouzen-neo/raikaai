package com.raikaai.app.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class HybridRagScorerTest {
    private fun tokenize(text: String): List<String> =
        text.lowercase(Locale.ROOT).split(Regex("[^\\p{L}\\p{Nd}]+")).filter { it.length > 1 }

    @Test
    fun lexicalMatchRanksRelevantChunkFirst() {
        val pool =
            listOf(
                HybridRagScorer.buildChunk("d1", "notes.md", 0, "Baking sourdough bread requires flour and water.", false, ::tokenize),
                HybridRagScorer.buildChunk("d2", "arch.md", 0, "LiteRT-LM runs quantized Gemma 4 models on Android GPU.", false, ::tokenize),
            )
        val hits = HybridRagScorer.scorePool("Gemma 4 LiteRT GPU", pool, topK = 2, includeMemory = false, tokenize = ::tokenize)
        assertTrue(hits.isNotEmpty())
        assertEquals("arch.md", hits.first().docName)
    }

    @Test
    fun subwordTrigramAndBilingualExpansionRetrieveFuzzyAndCrossLingualMatches() {
        val pool =
            listOf(
                HybridRagScorer.buildChunk("d1", "ui.md", 0, "AppFunctionService exposes local tools to system assistants.", false, ::tokenize),
                HybridRagScorer.buildChunk("d2", "theme.md", 0, "Theme settings only support Light and Dark appearance modes.", false, ::tokenize),
            )
        val fuzzy = HybridRagScorer.scorePool("AppFunctions", pool, topK = 2, includeMemory = false, tokenize = ::tokenize)
        assertTrue(fuzzy.any { it.docName == "ui.md" })

        val crossLingual = HybridRagScorer.scorePool("pengaturan tema", pool, topK = 2, includeMemory = false, tokenize = ::tokenize)
        assertEquals("theme.md", crossLingual.first().docName)
    }

    @Test
    fun externalSemanticScorerHookContributesToRanking() {
        val pool =
            listOf(
                HybridRagScorer.buildChunk("d1", "a.md", 0, "Alpha generic text.", false, ::tokenize),
                HybridRagScorer.buildChunk("d2", "b.md", 0, "Beta target text.", false, ::tokenize),
            )
        val hits =
            HybridRagScorer.scorePool(
                query = "unrelated semantic query",
                pool = pool,
                topK = 2,
                includeMemory = false,
                tokenize = ::tokenize,
                semanticScorer = HybridRagScorer.SemanticScorer { _, text -> if ("Beta" in text) 0.95 else 0.05 },
            )
        assertEquals(1, hits.size)
        assertEquals("b.md", hits.first().docName)
    }
}

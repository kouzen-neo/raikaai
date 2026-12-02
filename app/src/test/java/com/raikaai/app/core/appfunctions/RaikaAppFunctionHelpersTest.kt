package com.raikaai.app.core.appfunctions

import com.raikaai.app.rag.RagHit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RaikaAppFunctionHelpersTest {
    @Test
    fun sanitizesAndCapsInputs() {
        assertEquals("hello world", RaikaAppFunctionHelpers.sanitizeQuery("  hello   \n world  "))
        assertEquals(500, RaikaAppFunctionHelpers.sanitizeQuery("a".repeat(700)).length)
        assertEquals(300, RaikaAppFunctionHelpers.sanitizeFact("b".repeat(450)).length)
    }

    @Test
    fun formatsKnowledgeHitsAndWorkspaceStatus() {
        assertTrue(RaikaAppFunctionHelpers.formatKnowledgeHits("kotlin", emptyList()).contains("No matching"))
        val hitsText =
            RaikaAppFunctionHelpers.formatKnowledgeHits(
                "kotlin",
                listOf(RagHit("notes.md", 1, "Kotlin Coroutines guide", 0.9)),
            )
        assertTrue(hitsText.contains("notes.md"))
        assertTrue(hitsText.contains("section 2"))

        val status = RaikaAppFunctionHelpers.formatWorkspaceStatus(true, 2, true, "NPU")
        assertTrue(status.contains("installed"))
        assertTrue(status.contains("Local models downloaded: 2"))
        assertTrue(status.contains("loaded (NPU)"))
    }
}

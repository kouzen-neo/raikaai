package com.raikaai.app.core.agent

import com.raikaai.app.core.remote.RemoteChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentLoopPolicyTest {
    @Test
    fun classifiesBuiltInToolFamilies() {
        assertTrue(AgentLoopPolicy.isContainerTool("execute_in_container"))
        assertTrue(AgentLoopPolicy.isContainerTool("bash"))
        assertTrue(AgentLoopPolicy.isContainerTool("write_file"))
        assertTrue(AgentLoopPolicy.isSelfTool("remember"))
        assertTrue(AgentLoopPolicy.isSelfTool("ADD_MCP_SERVER"))
        assertTrue(AgentLoopPolicy.isWebSearchTool("web_search_id"))
        assertTrue(AgentLoopPolicy.isImageTool("generate_image"))
        assertFalse(AgentLoopPolicy.isContainerTool("remember"))
    }

    @Test
    fun prunesOnlyOlderLargeToolOutputs() {
        val bigToolOut = "[CONTAINER TOOL RESULT]\n" + (1..40).joinToString("\n") { "line $it " + "x".repeat(40) }
        val msgs =
            listOf(
                RemoteChatMessage("system", "sys"),
                RemoteChatMessage("user", bigToolOut),
                RemoteChatMessage("assistant", "step 1"),
                RemoteChatMessage("user", "[MCP TOOL RESULT]\n" + "y".repeat(1200)),
                RemoteChatMessage("assistant", "step 2"),
                RemoteChatMessage("user", "latest normal question"),
            )
        val pruned = AgentLoopPolicy.pruneOlderToolResults(msgs, keepLastN = 2)
        assertTrue(pruned[1].text.contains("output trimmed to preserve context"))
        assertTrue(pruned[3].text.contains("output trimmed to preserve context"))
        assertEquals("latest normal question", pruned[5].text)
    }
}

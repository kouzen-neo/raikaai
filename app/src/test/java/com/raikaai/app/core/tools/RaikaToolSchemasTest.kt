package com.raikaai.app.core.tools

import com.google.gson.JsonObject
import com.raikaai.app.mcp.McpTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RaikaToolSchemasTest {
    private fun fakeMcpTools(count: Int): List<McpTool> =
        (1..count).map { i ->
            McpTool(
                serverId = "s1",
                serverName = "test-srv",
                name = "mcp_tool_$i",
                description = "Description $i",
                inputSchema = JsonObject().apply { addProperty("type", "object") },
            )
        }

    @Test
    fun roleplayModeKeepsToolsOutExceptOptionalImage() {
        val noImg =
            RaikaToolSchemas.activeSpecs(
                roleplay = true,
                compact = false,
                containerReady = true,
                webSearchEnabled = true,
                imageEnabled = false,
                mcpTools = fakeMcpTools(3),
            )
        assertTrue(noImg.isEmpty())

        val withImg =
            RaikaToolSchemas.activeSpecs(
                roleplay = true,
                compact = false,
                containerReady = true,
                webSearchEnabled = true,
                imageEnabled = true,
                mcpTools = fakeMcpTools(3),
            )
        assertEquals(listOf("generate_image"), withImg.map { it.name })
    }

    @Test
    fun compactOnDeviceCapsMcpToolsAtSix() {
        val specs =
            RaikaToolSchemas.activeSpecs(
                roleplay = false,
                compact = true,
                containerReady = true,
                webSearchEnabled = true,
                imageEnabled = false,
                mcpTools = fakeMcpTools(12),
            )
        val mcpCount = specs.count { it.name.startsWith("mcp_tool_") }
        assertEquals(6, mcpCount)
        assertFalse(specs.any { it.name == "ensure_package" })
        assertTrue(specs.any { it.name == "execute_in_container" })
    }

    @Test
    fun openAiToolsJsonAndLiteRtToolsBuildCleanly() {
        val specs =
            RaikaToolSchemas.activeSpecs(
                roleplay = false,
                compact = false,
                containerReady = true,
                webSearchEnabled = true,
                imageEnabled = true,
                mcpTools = fakeMcpTools(2),
            )
        val openAi = RaikaToolSchemas.toOpenAiToolsJson(specs)
        assertEquals(specs.size, openAi.length())
        val first = openAi.getJSONObject(0)
        assertEquals("function", first.getString("type"))
        assertTrue(first.getJSONObject("function").getString("name").isNotBlank())

        val liteRt = RaikaToolSchemas.toLiteRtOpenApiTools(specs)
        assertEquals(specs.size, liteRt.size)
        assertTrue(liteRt.first().getToolDescriptionJsonString().contains("\"parameters\""))
        assertTrue(liteRt.first().execute("{}").contains("deferred_to_permission_gate"))
    }
}

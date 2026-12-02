package com.raikaai.app.core.tools

import com.google.ai.edge.litertlm.OpenApiTool
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.raikaai.app.mcp.McpTool
import org.json.JSONArray
import org.json.JSONObject

/**
 * Canonical JSON Schema definitions for RaikaAI tools.
 *
 * Shared by both:
 * - Remote OpenAI-compatible requests (`tools` array in [com.raikaai.app.core.remote.RemoteAiClient])
 * - On-device LiteRT-LM structured decoding ([OpenApiTool] list with `automaticToolCalling = false`)
 */
object RaikaToolSchemas {
    data class ToolSpec(
        val name: String,
        val description: String,
        val parametersJson: String,
    )

    private val gson = Gson()

    val WEB_SEARCH =
        ToolSpec(
            name = "web_search",
            description = "Search the web for up-to-date information.",
            parametersJson = """{"type":"object","properties":{"query":{"type":"string","description":"Search query"}},"required":["query"]}""",
        )

    val REMEMBER =
        ToolSpec(
            name = "remember",
            description = "Save a lasting fact or preference about the user to MEMORY.md.",
            parametersJson = """{"type":"object","properties":{"text":{"type":"string","description":"Concise fact to remember"}},"required":["text"]}""",
        )

    val ADD_MCP_SERVER =
        ToolSpec(
            name = "add_mcp_server",
            description = "Register a new MCP server (stdio command in Linux or Streamable HTTP URL) after user approval.",
            parametersJson = """{"type":"object","properties":{"name":{"type":"string"},"command":{"type":"string"},"url":{"type":"string"},"token":{"type":"string"}},"required":["name"]}""",
        )

    val EXECUTE_IN_CONTAINER =
        ToolSpec(
            name = "execute_in_container",
            description = "Run a shell command inside the Alpine Linux workspace (/workspace).",
            parametersJson = """{"type":"object","properties":{"command":{"type":"string","description":"Shell command to run"}},"required":["command"]}""",
        )

    val READ_FILE =
        ToolSpec(
            name = "read_file",
            description = "Read a file in /workspace with line numbers.",
            parametersJson = """{"type":"object","properties":{"path":{"type":"string"}},"required":["path"]}""",
        )

    val WRITE_FILE =
        ToolSpec(
            name = "write_file",
            description = "Write or overwrite a file in /workspace.",
            parametersJson = """{"type":"object","properties":{"path":{"type":"string"},"content":{"type":"string"}},"required":["path","content"]}""",
        )

    val EDIT_FILE =
        ToolSpec(
            name = "edit_file",
            description = "Replace exact text in a file under /workspace.",
            parametersJson = """{"type":"object","properties":{"path":{"type":"string"},"old_string":{"type":"string"},"new_string":{"type":"string"}},"required":["path","old_string","new_string"]}""",
        )

    val ENSURE_PACKAGE =
        ToolSpec(
            name = "ensure_package",
            description = "Install an Alpine package via apk add.",
            parametersJson = """{"type":"object","properties":{"package":{"type":"string"}},"required":["package"]}""",
        )

    val LIST_DAEMONS =
        ToolSpec(
            name = "list_daemons",
            description = "List background server daemons running in Alpine.",
            parametersJson = """{"type":"object","properties":{}}""",
        )

    val STOP_DAEMON =
        ToolSpec(
            name = "stop_daemon",
            description = "Stop a running background daemon by id.",
            parametersJson = """{"type":"object","properties":{"id":{"type":"string"}},"required":["id"]}""",
        )

    val GENERATE_IMAGE =
        ToolSpec(
            name = "generate_image",
            description = "Generate up to 4 images for the user.",
            parametersJson = """{"type":"object","properties":{"prompt":{"type":"string"},"count":{"type":"integer"},"caption":{"type":"string"},"self":{"type":"boolean"}},"required":["prompt"]}""",
        )

    fun activeSpecs(
        roleplay: Boolean,
        compact: Boolean,
        containerReady: Boolean,
        webSearchEnabled: Boolean,
        imageEnabled: Boolean,
        mcpTools: List<McpTool>,
    ): List<ToolSpec> {
        if (roleplay) {
            return if (imageEnabled) listOf(GENERATE_IMAGE) else emptyList()
        }
        val out = mutableListOf<ToolSpec>()
        out += REMEMBER
        if (webSearchEnabled) out += WEB_SEARCH
        if (imageEnabled) out += GENERATE_IMAGE
        if (containerReady) {
            out += EXECUTE_IN_CONTAINER
            out += READ_FILE
            out += WRITE_FILE
            out += EDIT_FILE
            if (!compact) {
                out += ENSURE_PACKAGE
                out += LIST_DAEMONS
                out += STOP_DAEMON
                out += ADD_MCP_SERVER
            }
        }
        val mcpCap = if (compact) 6 else 24
        mcpTools.take(mcpCap).forEach { tool ->
            val schemaStr =
                runCatching {
                    if (tool.inputSchema.size() == 0) {
                        """{"type":"object","properties":{}}"""
                    } else {
                        gson.toJson(tool.inputSchema)
                    }
                }.getOrDefault("""{"type":"object","properties":{}}""")
            out +=
                ToolSpec(
                    name = tool.name,
                    description = tool.description.take(if (compact) 80 else 240).ifBlank { "MCP tool from ${tool.serverName}" },
                    parametersJson = schemaStr,
                )
        }
        return out
    }

    /** Formats [specs] into an OpenAI `tools` JSONArray for `/v1/chat/completions`. */
    fun toOpenAiToolsJson(specs: List<ToolSpec>): JSONArray {
        val arr = JSONArray()
        for (spec in specs) {
            val paramsObj = runCatching { JSONObject(spec.parametersJson) }.getOrElse { JSONObject().put("type", "object") }
            val fn =
                JSONObject()
                    .put("name", spec.name)
                    .put("description", spec.description)
                    .put("parameters", paramsObj)
            arr.put(
                JSONObject()
                    .put("type", "function")
                    .put("function", fn),
            )
        }
        return arr
    }

    /** Formats [specs] into LiteRT-LM [OpenApiTool] wrappers (manual execution via permission gate). */
    fun toLiteRtOpenApiTools(specs: List<ToolSpec>): List<OpenApiTool> =
        specs.map { spec ->
            val jsonSchema =
                buildString {
                    append("""{"name":""")
                    append(JSONObject.quote(spec.name))
                    append(""","description":""")
                    append(JSONObject.quote(spec.description))
                    append(""","parameters":""")
                    val validParams =
                        runCatching {
                            JsonParser.parseString(spec.parametersJson).asJsonObject
                            spec.parametersJson
                        }.getOrDefault("""{"type":"object","properties":{}}""")
                    append(validParams)
                    append("}")
                }
            object : OpenApiTool {
                override fun getToolDescriptionJsonString(): String = jsonSchema

                override fun execute(paramsJsonString: String): String =
                    // RaikaAI enforces user permission gates (Ask / Auto / Full access)
                    // before executing tools, so automatic execution is disabled.
                    """{"status":"deferred_to_permission_gate"}"""
            }
        }

    fun signatureFor(specs: List<ToolSpec>): String =
        specs.joinToString("|") { "${it.name}:${it.parametersJson.hashCode()}" }
}

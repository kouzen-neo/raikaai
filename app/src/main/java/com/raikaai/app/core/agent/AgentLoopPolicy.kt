package com.raikaai.app.core.agent

import com.raikaai.app.core.remote.RemoteChatMessage

/**
 * Pure policy & context-pruning helpers shared by both local and remote agent loops.
 */
object AgentLoopPolicy {
    private val CONTAINER_EXEC_NAMES =
        setOf(
            "execute_in_container", "run_command", "run", "shell", "exec",
            "bash", "terminal", "command",
        )
    private val CONTAINER_INSTALL_NAMES =
        setOf(
            "ensure_package", "install_package", "apk_add",
        )
    private val CONTAINER_DAEMON_NAMES =
        setOf(
            "list_daemons", "stop_daemon",
        )
    private val CONTAINER_WRITE_NAMES =
        setOf(
            "write_file", "write", "create_file", "save_file",
        )
    private val CONTAINER_EDIT_NAMES =
        setOf(
            "edit_file", "edit", "replace_in_file",
        )
    private val CONTAINER_READ_NAMES =
        setOf(
            "read_file", "read", "view_file", "cat_file",
        )
    val SELF_TOOLS = setOf("remember", "add_mcp_server")

    fun isContainerTool(name: String): Boolean {
        val n = name.lowercase()
        return n in CONTAINER_EXEC_NAMES ||
            n in CONTAINER_INSTALL_NAMES ||
            n in CONTAINER_DAEMON_NAMES ||
            n in CONTAINER_WRITE_NAMES ||
            n in CONTAINER_EDIT_NAMES ||
            n in CONTAINER_READ_NAMES
    }

    fun isSelfTool(name: String): Boolean = name.lowercase() in SELF_TOOLS

    fun isWebSearchTool(name: String): Boolean = name.lowercase().startsWith("web_search")

    fun isImageTool(name: String): Boolean = name.equals("generate_image", ignoreCase = true)

    /**
     * Prunes older tool-result turns in multi-round agent loops to avoid
     * blowing the context budget while preserving full detail for the latest rounds.
     */
    fun pruneOlderToolResults(
        messages: List<RemoteChatMessage>,
        keepLastN: Int = 4,
    ): List<RemoteChatMessage> {
        if (messages.size <= keepLastN) return messages
        val cutoff = messages.size - keepLastN
        return messages.mapIndexed { i, m ->
            val isToolMsg =
                m.role == "user" &&
                    (
                        m.text.startsWith("[CONTAINER TOOL RESULT]") ||
                            m.text.startsWith("[MCP TOOL RESULT]") ||
                            m.text.startsWith("[WEB SEARCH RESULTS]")
                    )
            if (i < cutoff && isToolMsg && m.text.length > 1000) {
                val lines = m.text.lines()
                val head = lines.take(12).joinToString("\n")
                val tail = lines.takeLast(4).joinToString("\n")
                m.copy(text = "$head\n\n[... output trimmed to preserve context ...]\n\n$tail")
            } else {
                m
            }
        }
    }
}

package com.raikaai.app.ui.chat

import com.raikaai.app.core.agent.AgentLoop
import com.raikaai.app.core.remote.NativeToolCalls
import com.raikaai.app.core.remote.RemoteChatMessage
import com.raikaai.app.skills.ParsedToolCall
import com.raikaai.app.skills.ToolCallParser
import com.raikaai.app.util.KLog
import kotlinx.coroutines.CancellationException

/** What a tool call produced: text for the model, a card for the chat. */
internal data class ContainerDispatch(
    val toolContext: String,
    val block: String?,
    val exitCode: Int?,
    /** The user refused, so whatever the model planned next is off. */
    val denied: Boolean = false,
)

/**
 * One turn of a remote model: stream a reply, run its tool calls, send the
 * results back, until the model finishes. Kept free of Android so the ways a
 * turn can stop are covered by unit tests with a scripted model.
 *
 * Only text the model wrote in the current round is read for tool calls. Tool
 * output shown in the message is not, so a file or web page cannot make the
 * agent run commands. Whenever the turn stops early, the chat says why.
 */
internal class AgentTurn(
    private val host: Host,
    private val maxCalls: Int = MAX_CONTAINER_ROUNDS,
) {
    interface Host {
        /** The reply on screen, tool cards included. */
        var text: String

        /** False once the user opened another chat in this place. */
        fun isCurrent(): Boolean

        /** Streams a reply, appending to [text]. Returns the finish reason, null when the stream just ended. */
        suspend fun stream(messages: List<RemoteChatMessage>, maxTokens: Int, pinnedIndex: Int): String?

        suspend fun pause(millis: Long)

        fun isTool(name: String): Boolean

        /** True for Linux tools. */
        fun needsLinux(name: String): Boolean

        fun linuxReady(): Boolean

        fun toolNames(): List<String>

        /** [onStatus] shows a "running" card in place of the call. */
        suspend fun run(call: ToolCallParser.GenericToolCall, onStatus: (String) -> Unit): ContainerDispatch

        suspend fun search(call: ParsedToolCall): ContainerDispatch

        fun error(message: String)
    }

    /** [modelText] is what the model wrote last, without tool output. */
    class End(val modelText: String, val finishReason: String?)

    /**
     * Streams one reply. A reply cut by the token cap, or by a lost connection
     * inside a tool call, is resumed; network errors and rate limits are
     * retried before giving up.
     */
    suspend fun reply(
        base: List<RemoteChatMessage>,
        pinnedIndex: Int,
        maxTokens: Int,
        maxTokensLimit: Int,
    ): String? {
        val start = host.text.length
        fun written(): String = host.text.let { it.substring(start.coerceAtMost(it.length)) }
        fun rewrite(text: String) {
            host.text = host.text.let { it.substring(0, start.coerceAtMost(it.length)) } + text
        }
        var budget = maxTokens
        var continues = 0
        var retries = 0
        while (true) {
            // Only visible text can be resumed; half a thought is started over.
            val before = written().let { if (AgentLoop.visibleText(it).isEmpty()) "" else it }
            if (before.isEmpty() && written().isNotEmpty()) rewrite("")
            val request =
                if (before.isEmpty()) {
                    base
                } else {
                    base + RemoteChatMessage("assistant", AgentLoop.visibleText(before)) +
                        RemoteChatMessage("user", AgentLoop.CONTINUE_PROMPT)
                }
            val finish =
                try {
                    host.stream(request, budget, pinnedIndex)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!host.isCurrent() || retries >= AgentLoop.MAX_RETRIES || !AgentLoop.isTransient(e)) throw e
                    retries++
                    KLog.w("AgentTurn", "Reply interrupted (${e.message}); retry $retries/${AgentLoop.MAX_RETRIES}")
                    host.pause(AgentLoop.retryDelayMs(retries))
                    continue
                }
            if (!host.isCurrent()) return finish
            if (before.isNotEmpty()) {
                val joined = AgentLoop.joinContinuation(before, written().removePrefix(before))
                // Native markup split over two replies is only complete now.
                rewrite(if (NativeToolCalls.START.containsMatchIn(joined)) NativeToolCalls.convert(joined) else joined)
            }
            val text = written()
            val cut = finish == "length" || (finish == null && AgentLoop.hasCutToolCall(text))
            if (!cut || text.isEmpty() || continues >= AgentLoop.MAX_CONTINUES) return finish
            continues++
            // Reasoning used the whole budget: the same budget would end the same way.
            if (AgentLoop.visibleText(text).isEmpty()) budget = maxOf(budget, minOf(budget * 2, maxTokensLimit))
            KLog.d("AgentTurn", "Reply cut off (finish_reason=${finish ?: "none"}); resuming $continues/${AgentLoop.MAX_CONTINUES}")
        }
    }

    /**
     * Runs the tool calls of the reply already in [Host.text] and everything
     * that follows from them. Null when the chat was switched away.
     */
    suspend fun run(
        history: List<RemoteChatMessage>,
        firstFinishReason: String?,
        maxTokens: Int,
        maxTokensLimit: Int,
    ): End? {
        val agentMessages = history.toMutableList()
        // The request of this turn stays in the prompt however long the turn gets.
        val taskIndex = agentMessages.indexOfLast { it.role == "user" }
        var roundStart = 0
        var callCount = 0
        var nudges = 0
        var toolsRan = false
        var finish = firstFinishReason

        fun roundText(): String = host.text.let { it.substring(roundStart.coerceAtMost(it.length)) }
        fun setRoundText(text: String) {
            host.text = host.text.let { it.substring(0, roundStart.coerceAtMost(it.length)) } + text
        }
        fun stopped(reason: String): End {
            host.text = host.text.trimEnd() + AgentLoop.stopNote(reason)
            return End("", finish)
        }

        while (true) {
            if (!host.isCurrent()) return null
            val modelText = roundText()
            val cut = AgentLoop.hasCutToolCall(modelText)
            val usable = if (cut) AgentLoop.dropCutToolCall(modelText) else modelText
            val parsed = ToolCallParser.parseGenericCalls(usable)
            // Pictures are drawn after the reply, by the caller.
            if (parsed.firstOrNull()?.name.equals("generate_image", ignoreCase = true)) return End(modelText, finish)
            // JSON the model merely shows (a package.json has a "name" too) is not a call.
            val calls =
                parsed.filter {
                    host.isTool(it.name) &&
                        (it.rawCallText.startsWith("<") || it.rawCallText.startsWith("`") || it.rawCallText.contains("\"arguments\""))
                }
            val unknown = parsed.firstOrNull { it !in calls && it.rawCallText.startsWith("<tool_call", ignoreCase = true) }
            val search =
                if (parsed.isEmpty()) {
                    ToolCallParser.parse(AgentLoop.visibleText(usable))
                        ?.takeIf { it.name.startsWith("web_search", ignoreCase = true) && it.rawCallText.startsWith("<") }
                } else {
                    null
                }
            if (calls.any { host.needsLinux(it.name) } && !host.linuxReady()) {
                host.error("Terminal not ready. Install it from Terminal in the sidebar (or /env install), then retry.")
                return End("", finish)
            }

            // Only this round's own words go into the history. Sending rendered
            // result cards back made models imitate them.
            agentMessages.add(RemoteChatMessage("assistant", AgentLoop.visibleText(modelText).ifEmpty { "(no reply)" }))
            val results = mutableListOf<String>()
            for (call in calls) {
                if (callCount >= maxCalls) break
                callCount++
                KLog.d("AgentTurn", "Tool call $callCount/$maxCalls: ${call.name}")
                var marker: String? = null
                val done =
                    host.run(call) { card ->
                        if (host.isCurrent() && roundText().contains(call.rawCallText)) {
                            marker = card
                            setRoundText(roundText().replaceFirstLiteral(call.rawCallText, card))
                        }
                    }
                if (!host.isCurrent()) return null
                setRoundText(swapInToolResult(roundText(), marker, call.rawCallText, done.block.orEmpty()))
                results += done.toolContext
                // The user said no: later calls of this reply built on it.
                if (done.denied) break
            }
            if (search != null) {
                callCount++
                val done = host.search(search)
                if (!host.isCurrent()) return null
                setRoundText(swapInToolResult(roundText(), null, search.rawCallText, done.block.orEmpty()))
                results += done.toolContext
            }
            if (results.isNotEmpty()) {
                toolsRan = true
                nudges = 0
            }

            // Is the model done, or did it get stuck without saying so?
            val problem =
                when {
                    cut -> AgentLoop.CUT_CALL
                    results.isNotEmpty() -> null
                    unknown != null -> AgentLoop.unknownTool(unknown.name, host.toolNames())
                    AgentLoop.mentionsToolCall(usable) -> AgentLoop.UNREADABLE_CALL
                    AgentLoop.fakesResult(modelText) -> AgentLoop.FAKE_RESULT
                    toolsRan && AgentLoop.visibleText(modelText).isEmpty() -> AgentLoop.EMPTY_REPLY
                    toolsRan && AgentLoop.announcesNextStep(modelText, working = true) -> AgentLoop.NOTHING_SENT
                    // Before any tool ran this may be plain conversation: remind once at most.
                    !toolsRan && nudges == 0 && host.linuxReady() &&
                        AgentLoop.announcesNextStep(modelText, working = false) -> AgentLoop.NOTHING_SENT
                    else -> null
                }
            if (problem != null) {
                if (cut) setRoundText(AgentLoop.dropCutToolCall(roundText()))
                if (unknown != null || problem == AgentLoop.UNREADABLE_CALL) setRoundText(AgentLoop.withoutToolMarkup(roundText()))
                if (nudges >= AgentLoop.MAX_NUDGES) {
                    return when (problem) {
                        AgentLoop.CUT_CALL -> stopped("the model's tool calls keep arriving incomplete.")
                        AgentLoop.EMPTY_REPLY -> stopped("the model keeps sending empty replies.")
                        AgentLoop.NOTHING_SENT -> End("", finish)
                        else -> stopped("the model keeps sending tool calls that can't be used.")
                    }
                }
                nudges++
                KLog.d("AgentTurn", "Model is stuck, reminding it ($nudges/${AgentLoop.MAX_NUDGES}): ${problem.lineSequence().first()}")
                results += problem
            }
            if (results.isEmpty()) return End(modelText, finish)
            if (callCount >= maxCalls) return stopped("$maxCalls tool calls in one turn.")
            agentMessages.add(RemoteChatMessage("user", results.joinToString("\n\n")))

            host.text = host.text.trimEnd() + "\n\n"
            roundStart = host.text.length
            try {
                finish = reply(pruneOlderToolResults(agentMessages, keepLastN = 4), taskIndex, maxTokens, maxTokensLimit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!host.isCurrent()) return null
                KLog.w("AgentTurn", "Follow-up failed: ${e.message}")
                host.error("Follow-up stream interrupted: ${e.message ?: e.javaClass.simpleName}")
                return stopped("the connection to the model failed.")
            }
        }
    }

    /**
     * Shortens older tool outputs in long turns so the prompt does not grow
     * without end, while recent rounds stay complete.
     */
    private fun pruneOlderToolResults(messages: List<RemoteChatMessage>, keepLastN: Int): List<RemoteChatMessage> {
        val cutoff = messages.size - keepLastN
        return messages.mapIndexed { i, m ->
            if (i < cutoff && m.role == "user" && m.text.startsWith("[") && m.text.contains(" TOOL RESULT]") && m.text.length > 1000) {
                val lines = m.text.lines()
                val head = lines.take(12).joinToString("\n").take(2000)
                val tail = lines.takeLast(4).joinToString("\n").takeLast(1000)
                m.copy(text = "$head\n\n[... output trimmed to preserve context ...]\n\n$tail")
            } else {
                m
            }
        }
    }
}

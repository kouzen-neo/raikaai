package com.raikaai.app.core.agent

import com.raikaai.app.core.remote.NativeToolCalls

/**
 * Decisions of the agent loop that need no Android or UI state: is a reply
 * finished, was it cut off, did the model only announce its next step, may a
 * command run again. The loop used to stop without a word in all of these.
 */
object AgentLoop {
    /** Resumes of one reply that hit the token cap or lost its connection. */
    const val MAX_CONTINUES = 4

    /** Reconnects per reply, on top of the client's own quick retries. */
    const val MAX_RETRIES = 3

    /** Reminders per turn when the model stops without acting. */
    const val MAX_NUDGES = 3

    private const val AGENT_REPLY_TOKENS = 4096

    /**
     * Reply budget for a remote agent round. The shared setting defaults to
     * 512 tokens (sized for on-device models), which cuts most file writes in
     * half. Small context windows keep at least three quarters for the prompt.
     */
    fun replyTokens(setting: Int, window: Int): Int = maxOf(setting, minOf(AGENT_REPLY_TOKENS, window / 4))

    /** Waits before reconnecting; long enough for a per-minute rate limit to ease. */
    fun retryDelayMs(attempt: Int): Long = longArrayOf(3_000, 10_000, 30_000)[(attempt - 1).coerceIn(0, 2)]

    private val HTTP_CODE = Regex("""HTTP (\d{3})""")

    /** False for answers that will not change by asking again (bad key, bad request). */
    fun isTransient(e: Throwable): Boolean {
        val code = HTTP_CODE.find(e.message.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
        return if (code != null) code == 408 || code == 429 || code >= 500 else e is java.io.IOException
    }

    // ── What a reply contains ────────────────────────────────

    private val THINK = Regex("<(think|thinking|thought)(?:\\s[^>]*)?>[\\s\\S]*?(?:</\\1>|$)", RegexOption.IGNORE_CASE)
    private val TOOL_OPEN = Regex("<tool_call(?:\\s[^>]*)?>|```tool_call\\b", RegexOption.IGNORE_CASE)
    private val TOOL_CLOSE = Regex("</tool_call>", RegexOption.IGNORE_CASE)

    fun visibleText(text: String): String = THINK.replace(text, "").trim()

    /** Start of a trailing tool call that never finished, or -1. */
    private fun cutStart(text: String): Int {
        val masked = THINK.replace(text) { " ".repeat(it.value.length) }
        val open = TOOL_OPEN.findAll(masked).lastOrNull()
        if (open != null) {
            val body = masked.substring(open.range.last + 1)
            val closed = if (open.value.startsWith("`")) body.contains("```") else TOOL_CLOSE.containsMatchIn(body)
            // Some models stop right after the JSON and leave out the closing tag.
            return if (closed || isCompleteBody(body)) -1 else open.range.first
        }
        // Native markup that the stream filter could not convert is incomplete.
        val native = NativeToolCalls.START.findAll(masked).lastOrNull() ?: return -1
        val tail = masked.substring(native.range.first)
        return if (NativeToolCalls.START.containsMatchIn(NativeToolCalls.convert(tail))) native.range.first else -1
    }

    private fun isCompleteBody(body: String): Boolean {
        val t = body.trim()
        if (t.contains("</arguments>", ignoreCase = true)) return true
        if (!t.startsWith("{")) return false
        var depth = 0
        var inString = false
        var i = 0
        while (i < t.length) {
            val c = t[i]
            if (inString) {
                if (c == '\\') i++ else if (c == '"') inString = false
            } else {
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> if (--depth == 0) return true
                }
            }
            i++
        }
        return false
    }

    /**
     * True when the reply ends inside a tool call. Such a call must never run:
     * a cut `write_file` parses as a valid call without content.
     */
    fun hasCutToolCall(text: String): Boolean = cutStart(text) >= 0

    fun dropCutToolCall(text: String): String {
        val i = cutStart(text)
        return if (i < 0) text else text.substring(0, i).trimEnd()
    }

    /** Joins a resumed reply; a model that starts the cut call over replaces it. */
    fun joinContinuation(before: String, more: String): String {
        if (!hasCutToolCall(before)) return before + more
        // Reasoning in front of the rest must not end up inside the call.
        val rest = if (THINK.find(more.trimStart())?.range?.first == 0) THINK.replace(more, "").trimStart() else more
        val restarted = TOOL_OPEN.find(rest.trimStart())?.range?.first == 0
        return if (restarted) dropCutToolCall(before) + "\n" + rest.trimStart() else before + rest
    }

    /** Tool-call markup is present (used when nothing in it could be parsed). */
    fun mentionsToolCall(text: String): Boolean = TOOL_OPEN.containsMatchIn(visibleText(text))

    /** Removes tool-call markup that will not run, so it is not shown raw. */
    fun withoutToolMarkup(text: String): String =
        text.replace(Regex("<tool_call(?:\\s[^>]*)?>[\\s\\S]*?(?:</tool_call>|$)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("```tool_call\\b[\\s\\S]*?(?:```|$)", RegexOption.IGNORE_CASE), "").trimEnd()

    /**
     * A result card as the app renders it. Output inside a card has its code
     * fences replaced, so nothing in it can end the card early.
     */
    private val RESULT_CARD =
        Regex("""(?m)^`[^`\n]*`(?: \[auto])?\n```\n[\s\S]*?\nexit=-?\d+(?: \(timed out\))?\n```[ \t]*$""")
    private val STATUS_CARD = Regex("""(?m)^```raika-tool\n[\s\S]*?\n```[ \t]*$""")

    /** Only what the model wrote: tool output must never be read as a tool call. */
    fun withoutResultCards(text: String): String = STATUS_CARD.replace(RESULT_CARD.replace(text, ""), "")

    /** The model typed a result card itself instead of calling the tool. */
    fun fakesResult(modelText: String): Boolean = RESULT_CARD.containsMatchIn(modelText)

    private val NEXT_STEP =
        Regex(
            """\b(?:let me|let's|i'll|i will|i'm going to|i am going to|i'm now|now i|next,? i|i need to|i should)\b""" +
                """|\b(?:saya|aku|gue|gw|kita)\s+(?:akan|mau|coba|perlu|cek|lanjut|perbaiki|buat|jalankan)\b""" +
                """|\b(?:sekarang|selanjutnya|berikutnya|lalu)\s+(?:saya|aku|kita)\b""" +
                """|\b(?:biar|mari)\s+(?:saya|aku|kita)\b""",
            RegexOption.IGNORE_CASE,
        )
    private val OFFER =
        Regex(
            """\b(?:let me know|if you|when you|whenever|once you|kalau|jika|bila|silakan|kabari|beri tahu)\b""",
            RegexOption.IGNORE_CASE,
        )

    private val TOOL_WORK =
        Regex(
            """\b(?:check|look|read|run|list|install|create|write|open|inspect|search|fix|test|explore|start by|cek|lihat|baca|jalankan|buat|instal|cari|buka|periksa|tulis|perbaiki|mulai)\w*\b""",
            RegexOption.IGNORE_CASE,
        )

    /**
     * True when the reply ends by announcing work ("Now I'll fix the import:")
     * that never follows. Questions and offers to the user are real endings.
     * Before any tool ran ([working] false) this may be plain conversation, so
     * the sentence must also name something a tool would do.
     */
    fun announcesNextStep(text: String, working: Boolean): Boolean {
        val t = visibleText(text).replace('’', '\'').trimEnd('*', '_', ' ', '\n')
        if (t.isEmpty() || t.endsWith("?") || t.endsWith("```")) return false
        val lastLine = t.lines().last { it.isNotBlank() }.trim()
        val sentence = lastLine.split(Regex("""(?<=[.!?])\s+""")).last()
        if (sentence.length > 300 || OFFER.containsMatchIn(sentence)) return false
        val announces = NEXT_STEP.containsMatchIn(sentence)
        return if (working) announces || sentence.endsWith(":") else announces && TOOL_WORK.containsMatchIn(sentence)
    }

    // ── Messages to the model ────────────────────────────────

    const val CONTINUE_PROMPT =
        "Continue writing directly from where you were cut off. Do not repeat text already written."

    const val CUT_CALL =
        "[TOOL CALL CUT OFF]\nYour last tool call was too long and arrived incomplete, so it did NOT run. " +
            "Send it again in smaller parts: write the first part of the file with write_file, then add the rest with edit_file."

    const val UNREADABLE_CALL =
        "[TOOL CALL ERROR]\nYour last tool call could not be read, so nothing ran. Send exactly one block of valid JSON: " +
            "<tool_call>{\"name\": \"...\", \"arguments\": {...}}</tool_call>"

    const val FAKE_RESULT =
        "[TOOL CALL ERROR]\nYou wrote a tool result yourself; no command ran. Send a real <tool_call> and wait for its result."

    const val NOTHING_SENT =
        "[NO TOOL CALL]\nYou described the next step but sent no tool call, so nothing happened. " +
            "If the task is not finished, send the <tool_call> now. If it is finished, reply with a short summary."

    const val EMPTY_REPLY =
        "[EMPTY REPLY]\nYour last reply was empty. Continue the task with a <tool_call>, or summarize what was done if it is finished."

    fun unknownTool(name: String, available: List<String>): String =
        "[TOOL CALL ERROR]\nThere is no tool named \"${name.take(60)}\", so nothing ran. Available tools: ${available.joinToString(", ")}."

    /** Shown in the chat, so a stop always has a visible reason. */
    fun stopNote(reason: String): String = "\n\n_(Stopped: $reason Send \"continue\" to carry on.)_"
}

/**
 * Stops a model from repeating one command forever, without blocking the
 * normal cycle of test, fix, test again: any change (a file edit, another
 * command that may write) makes earlier commands and reads allowed again.
 */
class RepeatGuard {
    private val sinceChange = mutableMapOf<String, Int>()
    private val total = mutableMapOf<String, Int>()
    private val exits = mutableMapOf<String, Int>()

    /** True when [key] already ran [limit] times and nothing changed since. */
    fun blocks(key: String, limit: Int): Boolean =
        (sinceChange[key] ?: 0) >= limit || (total[key] ?: 0) >= MAX_PER_TURN

    fun lastExit(key: String): Int? = exits[key]

    fun record(key: String, exitCode: Int) {
        sinceChange.merge(key, 1, Int::plus)
        total.merge(key, 1, Int::plus)
        exits[key] = exitCode
    }

    /** Something may have changed; [except] keeps its own count. */
    fun changed(except: String? = null) {
        sinceChange.keys.retainAll { it == except }
    }

    private companion object {
        const val MAX_PER_TURN = 10
    }
}

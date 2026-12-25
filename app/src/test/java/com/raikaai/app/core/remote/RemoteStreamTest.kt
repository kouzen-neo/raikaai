package com.raikaai.app.core.remote

import com.raikaai.app.skills.ToolCallParser
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/** Streams from a real local HTTP server. */
class RemoteStreamTest {
    private fun stream(vararg events: String): Pair<String, String?> {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            thread(isDaemon = true) {
                server.accept().use { s ->
                    val input = s.getInputStream().bufferedReader()
                    var length = 0
                    while (true) {
                        val line = input.readLine().orEmpty()
                        if (line.isEmpty()) break
                        if (line.startsWith("Content-Length:", ignoreCase = true)) length = line.substringAfter(':').trim().toInt()
                    }
                    repeat(length) { input.read() }
                    val body = events.joinToString("") { "data: $it\n\n" }
                    s.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n$body".toByteArray())
                        flush()
                    }
                }
            }
            var finish: String? = null
            val text = runBlocking {
                RemoteAiClient.streamChat(
                    baseUrl = "http://127.0.0.1:${server.localPort}/v1",
                    model = "m",
                    messages = listOf(RemoteChatMessage("user", "hi")),
                    onFinishReason = { finish = it },
                ).toList().joinToString("")
            }
            return text to finish
        }
    }

    @Test
    fun structuredToolCallsAreNotLost() {
        val (text, finish) = stream(
            """{"choices":[{"delta":{"content":"Checking."}}]}""",
            """{"choices":[{"delta":{"content":null,"tool_calls":[{"index":0,"function":{"name":"run_command","arguments":""}}]}}]}""",
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"{\"command\":\"ls\"}"}}]}}]}""",
            """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
            "[DONE]",
        )
        assertEquals("tool_calls", finish)
        val call = ToolCallParser.parseGenericCalls(text).single()
        assertEquals("run_command", call.name)
        assertEquals("ls", call.arguments.get("command").asString)
    }

    @Test
    fun aDroppedStreamHasNoFinishReason() {
        val (text, finish) = stream("""{"choices":[{"delta":{"content":"Half an ans"}}]}""")
        assertEquals("Half an ans", text)
        assertEquals(null, finish)
    }
}

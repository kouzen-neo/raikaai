package com.raikaai.app.core.remote

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAiToolCallAccumulatorTest {
    @Test
    fun accumulatesStreamedChunksAcrossIndices() {
        val acc = OpenAiToolCallAccumulator()
        acc.acceptDelta(
            JSONArray().put(
                JSONObject()
                    .put("index", 0)
                    .put("function", JSONObject().put("name", "execute_in_container").put("arguments", "{\"comm")),
            ),
        )
        acc.acceptDelta(
            JSONArray().put(
                JSONObject()
                    .put("index", 0)
                    .put("function", JSONObject().put("arguments", "and\":\"ls -la\"}")),
            ),
        )
        acc.acceptDelta(
            JSONArray().put(
                JSONObject()
                    .put("index", 1)
                    .put("function", JSONObject().put("name", "remember").put("arguments", "{\"text\":\"likes kotlin\"}")),
            ),
        )

        val blocks = acc.buildToolCallBlocks()
        assertTrue(blocks.contains("\"name\":\"execute_in_container\""))
        assertTrue(blocks.contains("\"command\":\"ls -la\""))
        assertTrue(blocks.contains("\"name\":\"remember\""))
        assertTrue(blocks.contains("\"text\":\"likes kotlin\""))
        assertEquals(2, Regex("<tool_call>").findAll(blocks).count())
    }

    @Test
    fun malformedArgsFallBackToEmptyJsonObject() {
        val acc = OpenAiToolCallAccumulator()
        acc.acceptDelta(
            JSONArray().put(
                JSONObject()
                    .put("index", 0)
                    .put("function", JSONObject().put("name", "list_daemons").put("arguments", "{bad")),
            ),
        )
        val blocks = acc.buildToolCallBlocks()
        assertEquals("""<tool_call>{"name":"list_daemons","arguments":{}}</tool_call>""", blocks)
    }
}

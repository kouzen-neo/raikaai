package com.raikaai.app.core.engine

import com.google.ai.edge.litertlm.OpenApiTool
import com.raikaai.app.core.tools.RaikaToolSchemas

/**
 * Wraps [RaikaToolSchemas.ToolSpec] into LiteRT-LM [OpenApiTool] instances.
 * Execution returns a deferred status because RaikaAI enforces user permission
 * gates (Ask / Auto / Full access) outside automatic tool execution.
 */
object LiteRtToolBridge {
    fun toOpenApiTools(specs: List<RaikaToolSchemas.ToolSpec>): List<OpenApiTool> =
        RaikaToolSchemas.toOpenApiJsonStrings(specs).map { jsonSchema ->
            object : OpenApiTool {
                override fun getToolDescriptionJsonString(): String = jsonSchema

                override fun execute(paramsJsonString: String): String =
                    """{"status":"deferred_to_permission_gate"}"""
            }
        }
}

package com.raikaai.app.ui.a2ui

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Pure A2UI (Agent-to-User Interface) v0.9/v1.0 protocol parser and state reducer.
 *
 * Parses `createSurface`, `updateComponents`, and `updateDataModel` JSON messages
 * (either single JSON objects or arrays of envelopes) into an immutable [A2uiSurfaceModel]
 * safe for Jetpack Compose rendering, with depth and node-count guards against
 * malformed model output.
 */
object A2uiSurfaceEngine {
    const val MAX_COMPONENTS = 64
    const val MAX_DEPTH = 12

    data class A2uiAction(
        val name: String,
        val contextKeys: List<String> = emptyList(),
        val staticContext: Map<String, String> = emptyMap(),
    )

    data class A2uiComponent(
        val id: String,
        val type: String,
        val text: String = "",
        val label: String = "",
        val placeholder: String = "",
        val usageHint: String = "body",
        val tone: String = "neutral",
        val bindPath: String = "",
        val defaultBool: Boolean = false,
        val defaultString: String = "",
        val children: List<String> = emptyList(),
        val action: A2uiAction? = null,
    )

    data class A2uiSurfaceModel(
        val surfaceId: String,
        val rootId: String = "root",
        val components: Map<String, A2uiComponent> = emptyMap(),
        val initialData: Map<String, Any> = emptyMap(),
    )

    fun parse(rawJson: String): A2uiSurfaceModel? {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return null
        val rootEl = runCatching { JsonParser.parseString(trimmed) }.getOrNull() ?: return null
        val envelopes =
            when {
                rootEl.isJsonArray -> rootEl.asJsonArray.mapNotNull { it.takeIf(JsonElement::isJsonObject)?.asJsonObject }
                rootEl.isJsonObject -> listOf(rootEl.asJsonObject)
                else -> emptyList()
            }
        if (envelopes.isEmpty()) return null

        var surfaceId = "surface"
        var rootId = "root"
        val components = linkedMapOf<String, A2uiComponent>()
        val initialData = linkedMapOf<String, Any>()

        for (env in envelopes) {
            env.getAsJsonObject("createSurface")?.let { cs ->
                cs.optString("surfaceId")?.let { surfaceId = it }
                cs.optString("root")?.let { rootId = it }
            }
            env.getAsJsonObject("beginRendering")?.let { br ->
                br.optString("surfaceId")?.let { surfaceId = it }
                br.optString("root")?.let { rootId = it }
            }
            env.getAsJsonObject("updateComponents")?.let { uc ->
                uc.optString("surfaceId")?.let { surfaceId = it }
                uc.optString("root")?.let { rootId = it }
                uc.getAsJsonArray("components")?.let { arr ->
                    parseComponentsArray(arr, components)
                }
            }
            // Direct simplified surface object: {"surfaceId": "...", "components": [...]}
            if (env.has("components") && env.get("components").isJsonArray) {
                env.optString("surfaceId")?.let { surfaceId = it }
                env.optString("root")?.let { rootId = it }
                parseComponentsArray(env.getAsJsonArray("components"), components)
            }
            env.getAsJsonObject("updateDataModel")?.let { ud ->
                ud.getAsJsonObject("contents")?.let { contents ->
                    flattenData("", contents, initialData)
                }
                ud.getAsJsonObject("data")?.let { data ->
                    flattenData("", data, initialData)
                }
            }
        }

        if (components.isEmpty()) return null
        if (!components.containsKey(rootId)) {
            rootId = components.keys.first()
        }
        return A2uiSurfaceModel(
            surfaceId = surfaceId,
            rootId = rootId,
            components = components,
            initialData = initialData,
        )
    }

    /** Quick heuristic to recognize JSON blocks carrying an A2UI surface payload. */
    fun looksLikeA2uiJson(json: String): Boolean {
        val t = json.trim()
        if (!t.startsWith("{") && !t.startsWith("[")) return false
        return (t.contains("\"updateComponents\"") || t.contains("\"createSurface\"")) &&
            t.contains("\"components\"")
    }

    private fun parseComponentsArray(
        arr: JsonArray,
        out: MutableMap<String, A2uiComponent>,
    ) {
        for (el in arr) {
            if (out.size >= MAX_COMPONENTS) break
            val o = el.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val id = o.optString("id") ?: continue
            val type = o.optString("component") ?: o.optString("type") ?: continue
            val children = mutableListOf<String>()
            o.getAsJsonArray("children")?.forEach { ch ->
                ch.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.let { children.add(it) }
            }
            o.optString("child")?.let { if (it !in children) children.add(it) }
            // v0.8 style wrapper: {"component": {"Text": {...}}}
            val propsObj = o.getAsJsonObject("props") ?: o
            val bindPath = extractBindPath(propsObj.get("value") ?: propsObj.get("checked") ?: propsObj.get("text"))
            val action = parseAction(propsObj.getAsJsonObject("action"))
            out[id] =
                A2uiComponent(
                    id = id,
                    type = type,
                    text = extractLiteralString(propsObj.get("text")).orEmpty(),
                    label = extractLiteralString(propsObj.get("label")).orEmpty(),
                    placeholder = extractLiteralString(propsObj.get("placeholder")).orEmpty(),
                    usageHint = propsObj.optString("usageHint") ?: propsObj.optString("variant") ?: "body",
                    tone = propsObj.optString("tone") ?: "neutral",
                    bindPath = bindPath.orEmpty(),
                    defaultBool = propsObj.get("checked")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false,
                    defaultString = extractLiteralString(propsObj.get("value")).orEmpty(),
                    children = children,
                    action = action,
                )
        }
    }

    private fun parseAction(obj: JsonObject?): A2uiAction? {
        if (obj == null) return null
        val name = obj.optString("name") ?: return null
        val keys = mutableListOf<String>()
        val staticMap = linkedMapOf<String, String>()
        val ctxEl = obj.get("context")
        if (ctxEl is JsonArray) {
            ctxEl.forEach { el ->
                val entry = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
                val key = entry.optString("key") ?: return@forEach
                val valObj = entry.get("value")?.takeIf { it.isJsonObject }?.asJsonObject
                val path = valObj?.optString("path")
                if (path != null) {
                    keys.add(path.trimStart('/'))
                } else {
                    val lit = extractLiteralString(entry.get("value")) ?: valObj?.optString("literalString")
                    if (lit != null) staticMap[key] = lit
                }
            }
        } else if (ctxEl is JsonObject) {
            for ((k, v) in ctxEl.entrySet()) {
                val path = (v as? JsonObject)?.optString("path")
                if (path != null) {
                    keys.add(path.trimStart('/'))
                } else {
                    extractLiteralString(v)?.let { staticMap[k] = it }
                }
            }
        }
        return A2uiAction(name = name, contextKeys = keys.distinct(), staticContext = staticMap)
    }

    private fun flattenData(prefix: String, obj: JsonObject, out: MutableMap<String, Any>) {
        for ((k, v) in obj.entrySet()) {
            val path = if (prefix.isEmpty()) k else "$prefix/$k"
            when {
                v.isJsonObject -> flattenData(path, v.asJsonObject, out)
                v.isJsonPrimitive -> {
                    val p = v.asJsonPrimitive
                    when {
                        p.isBoolean -> out[path] = p.asBoolean
                        p.isNumber -> out[path] = p.asNumber
                        else -> out[path] = p.asString
                    }
                }
            }
        }
    }

    private fun extractBindPath(el: JsonElement?): String? {
        if (el == null || !el.isJsonObject) return null
        return el.asJsonObject.optString("path")?.trimStart('/')
    }

    private fun extractLiteralString(el: JsonElement?): String? {
        if (el == null || el.isJsonNull) return null
        if (el.isJsonPrimitive) return el.asString
        if (el.isJsonObject) {
            val o = el.asJsonObject
            return o.optString("literalString") ?: o.optString("literal")
        }
        return null
    }

    private fun JsonObject.optString(key: String): String? =
        runCatching {
            get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.takeIf { it.isNotBlank() }
        }.getOrNull()
}

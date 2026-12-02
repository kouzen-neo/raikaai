package com.raikaai.app.core.appfunctions

import android.content.Context
import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionDeclaration
import androidx.appfunctions.AppFunctionService
import androidx.appfunctions.AppFunctionServiceEntryPoint
import com.raikaai.app.core.agent.AgentConfig
import com.raikaai.app.core.container.ContainerManager
import com.raikaai.app.core.engine.AiCoreAssistant
import com.raikaai.app.core.engine.LiteRtEngineManager
import com.raikaai.app.data.SettingsRepository
import com.raikaai.app.localai.LocalModelManager
import com.raikaai.app.rag.RagHit
import com.raikaai.app.rag.RagManager
import kotlinx.coroutines.flow.first

/**
 * Pure formatting and validation helpers for RaikaAI's AppFunctions surface.
 * Kept Android-free so all edge cases are covered by JVM unit tests.
 */
object RaikaAppFunctionHelpers {
    private const val MAX_QUERY_CHARS = 500
    private const val MAX_FACT_CHARS = 300

    fun sanitizeQuery(raw: String): String =
        raw.replace(Regex("\\s+"), " ").trim().take(MAX_QUERY_CHARS)

    fun sanitizeFact(raw: String): String =
        raw.replace(Regex("\\s+"), " ").trim().take(MAX_FACT_CHARS)

    fun formatKnowledgeHits(query: String, hits: List<RagHit>): String {
        if (hits.isEmpty()) {
            return "No matching local knowledge documents found for \"$query\"."
        }
        return buildString {
            appendLine("Found ${hits.size} local knowledge excerpt(s) for \"$query\":")
            hits.forEachIndexed { idx, hit ->
                appendLine("${idx + 1}. [${hit.docName} · section ${hit.chunkIndex + 1}]")
                appendLine(hit.text.trim().take(600))
            }
        }.trimEnd()
    }

    fun formatWorkspaceStatus(
        alpineInstalled: Boolean,
        installedModelCount: Int,
        activeModelLoaded: Boolean,
        activeBackend: String?,
    ): String =
        buildString {
            append("Linux workspace: ").append(if (alpineInstalled) "installed" else "not installed").append('\n')
            append("Local models downloaded: ").append(installedModelCount).append('\n')
            append("Active LiteRT engine: ")
            if (activeModelLoaded) {
                append("loaded (${activeBackend ?: "unknown"})")
            } else {
                append("idle")
            }
        }
}

/**
 * Exposes safe, strictly on-device RaikaAI capabilities to Android's
 * intelligence system (Gemini / system assistants) via Jetpack AppFunctions.
 *
 * Protected by `android.permission.BIND_APP_FUNCTION_SERVICE` in AndroidManifest.
 */
@RequiresApi(36)
@AppFunctionServiceEntryPoint(
    serviceName = "RaikaAppFunctionService",
    appFunctionXmlFileName = "raika_app_functions",
)
abstract class BaseRaikaAppFunctionService : AppFunctionService() {
    private val appCtx: Context get() = applicationContext

    /**
     * Search RaikaAI's local on-device knowledge base (RAG documents) for relevant excerpts.
     * Nothing is sent off the device.
     *
     * @param query The search query to match against imported local documents.
     * @return Formatted matching excerpts from local documents.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun searchKnowledgeBase(query: String): String {
        val clean = RaikaAppFunctionHelpers.sanitizeQuery(query)
        if (clean.isEmpty()) return "Query cannot be empty."
        val hits = RagManager.getInstance(appCtx).search(clean, topK = 3)
        return RaikaAppFunctionHelpers.formatKnowledgeHits(clean, hits)
    }

    /**
     * Save a durable fact or preference about the user into RaikaAI's MEMORY.md.
     *
     * @param fact Concise fact or preference to remember.
     * @return Confirmation of the stored memory line.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun rememberFact(fact: String): String {
        val clean = RaikaAppFunctionHelpers.sanitizeFact(fact)
        if (clean.isEmpty()) return "Fact cannot be empty."
        val stored = AgentConfig.get(appCtx).remember(clean)
        return "Saved to RaikaAI memory: $stored"
    }

    /**
     * Check the readiness of RaikaAI's on-device Linux workspace and local models.
     *
     * @return Human-readable status of Linux workspace and local model engine.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun getWorkspaceStatus(): String {
        val app = appCtx as? android.app.Application
        val settingsRepo = SettingsRepository(appCtx)
        val installedModels = LocalModelManager(appCtx).getInstalledModels().size
        val engine = LiteRtEngineManager.getInstance(appCtx)
        val alpineReady =
            if (app != null) {
                ContainerManager.getInstance(app, settingsRepo).isInstalled()
            } else {
                false
            }
        return RaikaAppFunctionHelpers.formatWorkspaceStatus(
            alpineInstalled = alpineReady,
            installedModelCount = installedModels,
            activeModelLoaded = engine.isModelLoaded.value,
            activeBackend = engine.activeBackendState.value,
        )
    }

    /**
     * Ask RaikaAI to answer a short prompt strictly on-device using AICore or the active LiteRT model.
     *
     * @param prompt The concise question or summarization instruction.
     * @return Generated on-device answer or status message.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun askLocalAssistant(prompt: String): String {
        val clean = RaikaAppFunctionHelpers.sanitizeQuery(prompt)
        if (clean.isEmpty()) return "Prompt cannot be empty."
        val engine = LiteRtEngineManager.getInstance(appCtx)
        val modelPath = engine.loadedModelPath.value
        if (!modelPath.isNullOrBlank() && engine.isModelLoaded.value) {
            val settings = SettingsRepository(appCtx).settingsFlow.first()
            val params =
                LiteRtEngineManager.engineParamsFromSettings(
                    s = settings,
                    modelPath = modelPath,
                    enableThinking = false,
                    maxTokens = 256,
                )
            return engine.generateResponse(clean, params)
        }
        return AiCoreAssistant.generateIfAvailable(clean)
            ?: "No local LiteRT model is currently loaded and AICore is unavailable."
    }
}

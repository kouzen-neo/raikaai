package com.raikaai.app.rag

import java.util.Locale
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Pure hybrid retrieval scorer combining:
 * 1. Exact BM25 lexical matching
 * 2. Character 3-gram subword cosine similarity (handles morphology & typos)
 * 3. Lightweight ID <-> EN query expansion + optional external [SemanticScorer]
 */
object HybridRagScorer {
    private const val BM25_K1 = 1.4
    private const val BM25_B = 0.72
    private const val WEIGHT_BM25 = 0.65
    private const val WEIGHT_CHAR_NGRAM = 0.35

    /** Pluggable vector similarity hook for future on-device embedding models. */
    fun interface SemanticScorer {
        fun score(query: String, chunkText: String): Double
    }

    data class ScorableChunk(
        val docId: String,
        val docName: String,
        val idx: Int,
        val raw: String,
        val tf: Map<String, Int>,
        val trigrams: Map<String, Int>,
        val trigramNorm: Double,
        val isMemory: Boolean,
    ) {
        val length: Int get() = tf.values.sum()
    }

    private val BILINGUAL_SYNONYMS: Map<String, List<String>> =
        mapOf(
            "pengaturan" to listOf("settings", "config"),
            "settings" to listOf("pengaturan", "konfigurasi"),
            "memori" to listOf("memory", "remember"),
            "memory" to listOf("memori", "ingatan"),
            "kesalahan" to listOf("error", "bug", "failed"),
            "error" to listOf("kesalahan", "gagal"),
            "perintah" to listOf("command", "terminal", "shell"),
            "command" to listOf("perintah", "shell"),
            "unduh" to listOf("download"),
            "download" to listOf("unduh"),
            "tema" to listOf("theme", "dark", "light"),
            "theme" to listOf("tema"),
            "model" to listOf("llm", "litert"),
            "sandi" to listOf("password", "token", "key"),
            "kunci" to listOf("key", "token"),
            "berkas" to listOf("file", "document"),
            "file" to listOf("berkas", "dokumen"),
        )

    fun buildChunk(
        docId: String,
        docName: String,
        idx: Int,
        raw: String,
        isMemory: Boolean,
        tokenize: (String) -> List<String>,
    ): ScorableChunk {
        val tf = HashMap<String, Int>()
        tokenize(raw).forEach { t -> tf[t] = (tf[t] ?: 0) + 1 }
        val tris = charTrigrams(raw)
        val norm = sqrt(tris.values.sumOf { it.toDouble() * it.toDouble() })
        return ScorableChunk(
            docId = docId,
            docName = docName,
            idx = idx,
            raw = raw,
            tf = tf,
            trigrams = tris,
            trigramNorm = norm,
            isMemory = isMemory,
        )
    }

    fun scorePool(
        query: String,
        pool: List<ScorableChunk>,
        topK: Int,
        includeMemory: Boolean,
        tokenize: (String) -> List<String>,
        semanticScorer: SemanticScorer? = null,
    ): List<RagHit> {
        if (pool.isEmpty()) return emptyList()
        val baseTokens = tokenize(query).distinct()
        if (baseTokens.isEmpty()) return emptyList()
        val expandedTokens =
            buildList {
                addAll(baseTokens)
                baseTokens.forEach { t -> BILINGUAL_SYNONYMS[t]?.let { addAll(it) } }
            }.distinct()
        val qTokenSet = expandedTokens.toSet()

        val poolDf = HashMap<String, Int>()
        for (c in pool) {
            for (t in c.tf.keys) {
                if (t in qTokenSet) poolDf[t] = (poolDf[t] ?: 0) + 1
            }
        }
        val n = pool.size.toDouble()
        val avgLen = (pool.sumOf { it.length } / n.coerceAtLeast(1.0)).coerceAtLeast(1.0)

        val qTrigrams = charTrigrams(query)
        val qTriNorm = sqrt(qTrigrams.values.sumOf { it.toDouble() * it.toDouble() })

        val bm25Raw = DoubleArray(pool.size)
        var maxBm25 = 0.0
        for ((i, c) in pool.withIndex()) {
            var score = 0.0
            for (t in expandedTokens) {
                val tf = c.tf[t]?.toDouble() ?: continue
                val dfN = (poolDf[t] ?: 0).toDouble()
                val idf = ln(1.0 + (n - dfN + 0.5) / (dfN + 0.5))
                val tokenWeight = if (t in baseTokens) 1.0 else 0.45
                score += tokenWeight * idf * (tf * (BM25_K1 + 1.0)) /
                    (tf + BM25_K1 * (1.0 - BM25_B + BM25_B * c.length / avgLen))
            }
            bm25Raw[i] = score
            if (score > maxBm25) maxBm25 = score
        }

        val hits = ArrayList<RagHit>()
        for ((i, c) in pool.withIndex()) {
            val bm25Norm = if (maxBm25 > 0.0) bm25Raw[i] / maxBm25 else 0.0
            val cosine = cosineTrigram(qTrigrams, qTriNorm, c.trigrams, c.trigramNorm)
            val ext = semanticScorer?.score(query, c.raw)?.coerceIn(0.0, 1.0)
            val combined =
                if (ext != null) {
                    0.50 * bm25Norm + 0.20 * cosine + 0.30 * ext
                } else {
                    WEIGHT_BM25 * bm25Norm + WEIGHT_CHAR_NGRAM * cosine
                }
            // Require either a lexical match or meaningful subword overlap.
            if (bm25Raw[i] > 0.0 || cosine >= 0.12 || (ext != null && ext >= 0.35)) {
                hits.add(RagHit(c.docName, c.idx, c.raw, combined, isMemory = includeMemory))
            }
        }
        return hits.sortedByDescending { it.score }.take(topK)
    }

    internal fun charTrigrams(text: String): Map<String, Int> {
        val clean = text.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()
        if (clean.length < 3) return if (clean.isEmpty()) emptyMap() else mapOf(clean to 1)
        val map = HashMap<String, Int>()
        for (i in 0..clean.length - 3) {
            val tri = clean.substring(i, i + 3)
            if (tri.isBlank()) continue
            map[tri] = (map[tri] ?: 0) + 1
        }
        return map
    }

    private fun cosineTrigram(
        q: Map<String, Int>,
        qNorm: Double,
        d: Map<String, Int>,
        dNorm: Double,
    ): Double {
        if (qNorm <= 0.0 || dNorm <= 0.0 || q.isEmpty() || d.isEmpty()) return 0.0
        var dot = 0.0
        val (smaller, larger) = if (q.size <= d.size) q to d else d to q
        for ((k, v) in smaller) {
            val other = larger[k] ?: continue
            dot += v.toDouble() * other.toDouble()
        }
        return (dot / (qNorm * dNorm)).coerceIn(0.0, 1.0)
    }
}

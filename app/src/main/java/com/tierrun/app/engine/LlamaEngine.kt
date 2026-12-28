package com.tierrun.app.engine

import com.tierrun.app.model.ChatTurn
import com.tierrun.app.model.MemoryPlan
import com.tierrun.app.model.ModelRecord
import net.ladenthin.llama.LlamaModel
import net.ladenthin.llama.args.CacheType
import net.ladenthin.llama.args.FlashAttn
import net.ladenthin.llama.args.LazyMode
import net.ladenthin.llama.args.LoadMode
import net.ladenthin.llama.callback.LoadProgressCallback
import net.ladenthin.llama.parameters.InferenceParameters
import net.ladenthin.llama.parameters.ModelParameters
import net.ladenthin.llama.value.Pair

data class LoadedModelInfo(
    val modelId: String,
    val displayName: String,
    val path: String,
    val contextSize: Int,
    val threads: Int,
    val kvPrecision: String,
    val lazyMode: String,
    val flashAttention: Boolean,
    val moeCacheMib: Int,
    val loadedAt: Long,
)

data class GenerationResult(
    val outputs: Int,
    val seconds: Double,
    val tokensPerSecond: Double,
    val firstTokenSeconds: Double,
    val stoppedByUser: Boolean,
    val stoppedByMemoryGuard: Boolean,
)

/**
 * Thin wrapper around the prebuilt llama.cpp Android library.
 * Weights are always memory-mapped, never fully copied into RAM, and mlock is never requested.
 */
class LlamaEngine {
    @Volatile
    private var model: LlamaModel? = null

    @Volatile
    var loaded: LoadedModelInfo? = null
        private set

    @Volatile
    var isGenerating: Boolean = false
        private set

    @Volatile
    var isLoading: Boolean = false
        private set

    fun isLoaded(): Boolean = model != null

    @Synchronized
    fun load(
        record: ModelRecord,
        plan: MemoryPlan,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit,
    ): LoadedModelInfo {
        closeLocked()
        isLoading = true
        try {
        val cacheType = when (plan.kvPrecision) {
            com.tierrun.app.model.KvPrecision.F16 -> CacheType.F16
            com.tierrun.app.model.KvPrecision.Q8_0 -> CacheType.Q8_0
            com.tierrun.app.model.KvPrecision.Q4_0 -> CacheType.Q4_0
        }
        // Keep a share of cold MoE experts cached in RAM, taken from spare budget left after the
        // always-used core, KV cache and compute buffers. The rest reads from ROM through mmap.
        val moeCacheMib = if (plan.coldBytes > 0L) {
            (plan.coldResidentBytes / (1024L * 1024L)).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        } else {
            0
        }
        val params = ModelParameters()
            .setModel(record.path)
            .setCtxSize(plan.contextSize)
            .setThreads(plan.threads)
            .setThreadsBatch(plan.threads)
            .setBatchSize(plan.batchSize)
            .setUbatchSize(plan.ubatchSize)
            .setGpuLayers(0)
            .setDevices("none")
            .setLoadMode(LoadMode.MMAP)
            .setLazyMode(if (plan.lazyMode == "on") LazyMode.ON else LazyMode.AUTO)
            .setCacheTypeK(cacheType)
            .setCacheTypeV(cacheType)
            .setFlashAttn(FlashAttn.ON)
            .enableContBatching()
            .setCacheReuse(CACHE_REUSE_TOKENS)
            .setMoeCacheMib(moeCacheMib)
            .setParallel(1)
            .setCacheRamMib(0)
            .disableKvOffload()
        val callback = LoadProgressCallback { progress ->
            onProgress(progress.coerceIn(0f, 1f))
            !isCancelled()
        }
        val created = LlamaModel(params, callback)
        val info = LoadedModelInfo(
            modelId = record.id,
            displayName = record.displayName,
            path = record.path,
            contextSize = plan.contextSize,
            threads = plan.threads,
            kvPrecision = plan.kvPrecision.label,
            lazyMode = plan.lazyMode,
            flashAttention = true,
            moeCacheMib = moeCacheMib,
            loadedAt = System.currentTimeMillis(),
        )
        model = created
        loaded = info
        return info
        } finally {
            isLoading = false
        }
    }

    /**
     * Streams a chat reply. [stopReason] returns "user", "memory" or null and is checked before
     * every token. That lets the Stop button or the memory guard end generation without freeing
     * native memory from another thread.
     */
    fun generate(
        history: List<ChatTurn>,
        maxNewTokens: Int,
        temperature: Float = 0.7f,
        systemPrompt: String = SYSTEM_PROMPT,
        stopReason: () -> String?,
        onToken: (String) -> Unit,
    ): GenerationResult {
        val current = model ?: throw IllegalStateException("Load a model first.")
        val pairs = history
            .filter { it.role == "user" || it.role == "assistant" }
            .map { Pair(it.role, it.content) }
        val params = InferenceParameters.empty()
            .withMessages(systemPrompt, pairs)
            .withNPredict(maxNewTokens.coerceAtLeast(1))
            .withTemperature(temperature)
            .withTopP(0.9f)
            .withTopK(40)
            .withRepeatPenalty(1.1f)
            .withSeed(-1)
        val iterable = current.generateChat(params)
        isGenerating = true
        var outputs = 0
        var stoppedByUser = false
        var stoppedByMemory = false
        val startNs = System.nanoTime()
        var firstNs = 0L
        var lastNs = startNs
        try {
            val iterator = iterable.iterator()
            while (iterator.hasNext()) {
                when (stopReason()) {
                    "user" -> {
                        stoppedByUser = true
                        break
                    }
                    "memory" -> {
                        stoppedByMemory = true
                        break
                    }
                }
                val out = iterator.next()
                val text = out.text
                if (text.isNotEmpty()) {
                    onToken(text)
                    outputs++
                    val now = System.nanoTime()
                    if (firstNs == 0L) firstNs = now
                    lastNs = now
                }
                if (out.stop) break
            }
        } finally {
            runCatching { iterable.close() }
            isGenerating = false
        }
        val totalNs = (System.nanoTime() - startNs).coerceAtLeast(1L)
        val generationNs = if (outputs > 1 && firstNs > 0L) (lastNs - firstNs).coerceAtLeast(1L) else totalNs
        val seconds = generationNs / 1_000_000_000.0
        val tokenCount = if (outputs > 1) outputs - 1 else outputs
        val tps = if (tokenCount > 0) tokenCount / seconds else 0.0
        val firstTokenSeconds = if (firstNs > 0L) (firstNs - startNs).coerceAtLeast(1L) / 1_000_000_000.0 else seconds
        return GenerationResult(
            outputs = outputs,
            seconds = seconds,
            tokensPerSecond = tps,
            firstTokenSeconds = firstTokenSeconds,
            stoppedByUser = stoppedByUser,
            stoppedByMemoryGuard = stoppedByMemory,
        )
    }

    @Synchronized
    fun close() {
        closeLocked()
    }

    private fun closeLocked() {
        val current = model
        model = null
        loaded = null
        runCatching { current?.close() }
    }

    companion object {
        /** Shared prompt prefix tokens reused from the KV cache between turns. */
        const val CACHE_REUSE_TOKENS = 256

        const val SYSTEM_PROMPT =
            "You are a helpful, concise assistant running locally on the user's phone. " +
                "Give clear answers. If you are unsure, say so."
    }
}

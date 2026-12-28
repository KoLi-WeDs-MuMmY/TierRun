package com.tierrun.app.core

import com.tierrun.app.model.DeviceProfile
import com.tierrun.app.model.FitLevel
import com.tierrun.app.model.GgufInfo
import com.tierrun.app.model.KvPrecision
import com.tierrun.app.model.MemoryPlan
import com.tierrun.app.model.ModelRecord
import com.tierrun.app.model.ModelShape
import kotlin.math.max
import kotlin.math.min

/**
 * Pure, unit-testable RAM planner.
 *
 * TierRun does not copy a fixed slice of a model into RAM. llama.cpp maps the GGUF file and the
 * Android kernel loads the pages that are read. This planner decides how large a model a device
 * can use safely, how much anonymous memory (KV cache, compute buffers, app shell) is needed, and
 * how much spare RAM can act as a cache for cold expert pages. The rest stays on storage.
 */
object MemoryPlanner {
    const val KIB = 1024L
    const val MIB = 1024L * KIB
    const val GIB = 1024L * MIB

    const val APP_OVERHEAD_BYTES = 96L * MIB
    private const val MIN_COMPUTE_BYTES = 72L * MIB
    private const val MAX_COMPUTE_BYTES = 640L * MIB

    const val BATCH_SIZE = 256
    const val UBATCH_SIZE = 128

    private val DEFAULT_CONTEXT_STEPS = listOf(4096, 2048, 1024, 512)
    private val KV_ORDER = listOf(KvPrecision.F16, KvPrecision.Q8_0, KvPrecision.Q4_0)

    fun systemReserve(device: DeviceProfile): Long {
        if (device.totalRamBytes <= 0L) return 0L
        val base = maxOf(
            384L * MIB,
            (device.totalRamBytes * 10L) / 100L,
            (device.thresholdBytes * 5L) / 4L,
        )
        return if (device.lowRamDevice) base + 128L * MIB else base
    }

    fun safeBudget(device: DeviceProfile): Long {
        val reserve = systemReserve(device)
        return max(0L, min(device.availRamBytes, device.totalRamBytes) - reserve)
    }

    /** KV cache bytes per token at F16. Falls back to a file-size estimate when metadata is missing. */
    fun estimateKvPerTokenF16(
        blockCount: Int,
        headCountKv: Int,
        keyLength: Int,
        valueLength: Int,
        embeddingLength: Int,
        headCount: Int,
        fileBytes: Long,
    ): Long {
        val derivedHeadDim = if (headCount > 0 && embeddingLength > 0) embeddingLength / headCount else 0
        val headDim = maxOf(keyLength, valueLength, derivedHeadDim)
        if (blockCount > 0 && headCountKv > 0 && headDim > 0) {
            val perToken = 2L * blockCount * headCountKv * headDim * 2L
            return perToken.coerceIn(512L, 4L * MIB)
        }
        val fallback = if (fileBytes > 0) fileBytes / 32768L else 0L
        return fallback.coerceIn(4096L, 256L * KIB)
    }

    fun shapeOf(info: GgufInfo): ModelShape {
        estimateKvPerTokenF16(
            blockCount = info.blockCount,
            headCountKv = info.headCountKv,
            keyLength = info.keyLength,
            valueLength = info.valueLength,
            embeddingLength = info.embeddingLength,
            headCount = info.headCount,
            fileBytes = info.fileSizeBytes,
        ).let { kv ->
            val fromMetadata = info.blockCount > 0 && info.headCountKv > 0 &&
                maxOf(info.keyLength, info.valueLength, if (info.headCount > 0) info.embeddingLength / info.headCount else 0) > 0
            val cold = if (info.isMoE) info.coldTensorBytes else 0L
            val hotWeight = if (cold > 0L) info.hotTensorBytes else info.tensorBytes
            return ModelShape(
                fileBytes = info.fileSizeBytes,
                hotWeightBytes = hotWeight,
                coldWeightBytes = cold,
                otherBytes = info.otherBytes,
                kvPerTokenF16 = kv,
                kvFromMetadata = fromMetadata,
                isMoE = info.isMoE,
                parsed = true,
            )
        }
    }

    fun shapeOf(record: ModelRecord): ModelShape {
        val kv = estimateKvPerTokenF16(
            record.blockCount,
            record.headCountKv,
            record.keyLength,
            record.valueLength,
            record.embeddingLength,
            record.headCount,
            record.sizeBytes,
        )
        val headDim = maxOf(
            record.keyLength,
            record.valueLength,
            if (record.headCount > 0) record.embeddingLength / record.headCount else 0,
        )
        val fromMetadata = record.blockCount > 0 && record.headCountKv > 0 && headDim > 0
        val moeLayout = record.isMoE && record.coldTensorBytes > 0L
        return ModelShape(
            fileBytes = record.sizeBytes,
            hotWeightBytes = if (moeLayout) record.hotTensorBytes else record.tensorBytes,
            coldWeightBytes = if (moeLayout) record.coldTensorBytes else 0L,
            otherBytes = record.otherBytes,
            kvPerTokenF16 = kv,
            kvFromMetadata = fromMetadata,
            isMoE = record.isMoE,
            parsed = true,
        )
    }

    /** Conservative pre-download check: treats every byte of the file as used. */
    fun quickEstimate(device: DeviceProfile, fileBytes: Long, contextLimit: Int = 2048): MemoryPlan {
        val kv = estimateKvPerTokenF16(0, 0, 0, 0, 0, 0, fileBytes)
        val shape = ModelShape(
            fileBytes = fileBytes,
            hotWeightBytes = fileBytes,
            coldWeightBytes = 0L,
            otherBytes = 0L,
            kvPerTokenF16 = kv,
            kvFromMetadata = false,
            isMoE = false,
            parsed = false,
        )
        return plan(device, shape, contextLimit = contextLimit, modelContext = 0)
    }

    fun plan(
        device: DeviceProfile,
        shape: ModelShape,
        contextLimit: Int = 2048,
        modelContext: Int = 0,
    ): MemoryPlan {
        val budget = safeBudget(device)
        val reserve = systemReserve(device)
        val compute = computeBytes(shape.fileBytes)
        val moeLayout = shape.isMoE && shape.coldWeightBytes > 0L
        val declaredWeightBytes = shape.hotWeightBytes + shape.coldWeightBytes + shape.otherBytes
        val unaccounted = max(0L, shape.fileBytes - declaredWeightBytes)
        // Non-tensor bytes (GGUF header, tokenizer metadata, alignment) are not cold experts.
        // Count them with the hot/always-needed part so "cold weights" means expert tensors only.
        val hotTotal = if (moeLayout) {
            shape.hotWeightBytes + shape.otherBytes + unaccounted
        } else {
            shape.hotWeightBytes + shape.coldWeightBytes + shape.otherBytes + unaccounted
        }
        val coldTotal = if (moeLayout) shape.coldWeightBytes else 0L
        val hotPercent = if (shape.fileBytes > 0) hotTotal.toDouble() / shape.fileBytes.toDouble() else 1.0

        val requestedContext = contextLimit.coerceAtLeast(256)
        val contexts = buildContexts(requestedContext, modelContext)
        val warnings = mutableListOf<String>()

        var steady: Candidate? = null
        var tight: Candidate? = null
        outer@ for (ctx in contexts) {
            for (kvPrecision in KV_ORDER) {
                val candidate = evaluate(
                    ctx = ctx,
                    kvPrecision = kvPrecision,
                    shape = shape,
                    hotTotal = hotTotal,
                    coldTotal = coldTotal,
                    compute = compute,
                    budget = budget,
                ) ?: continue
                if (candidate.fit == FitLevel.SAFE || candidate.fit == FitLevel.STREAMING) {
                    steady = candidate
                    break@outer
                }
                if (tight == null) tight = candidate
            }
        }

        val chosen = steady ?: tight
        if (chosen == null) {
            val ctx = contexts.last()
            val kvPrecision = KvPrecision.Q4_0
            val kvPerToken = kvPerToken(shape, kvPrecision)
            val kvBytes = kvPerToken * ctx
            val anonymous = kvBytes + compute + APP_OVERHEAD_BYTES
            val reasons = mutableListOf<String>()
            if (!device.nativeAbiSupported) {
                reasons += "This app ships native inference code for arm64-v8a and x86_64 only. This device cannot run it."
            }
            if (device.lowMemory) {
                reasons += "Android currently reports low memory. Close other apps and refresh the device scan."
            }
            reasons += "Needs at least ${Formatters.bytes(anonymous)} for context, compute buffers and app overhead, " +
                "but the safe RAM budget is ${Formatters.bytes(budget)}. Close apps, choose a smaller context, " +
                "or use a smaller model."
            if (device.storageFreeBytes in 0 until shape.fileBytes) {
                reasons += "Free storage is ${Formatters.bytes(device.storageFreeBytes)}, less than the model size."
            }
            val threads = recommendedThreads(device, FitLevel.BLOCKED)
            return MemoryPlan(
                fit = FitLevel.BLOCKED,
                canLoad = false,
                safeBudgetBytes = budget,
                systemReserveBytes = reserve,
                appOverheadBytes = APP_OVERHEAD_BYTES,
                fileBytes = shape.fileBytes,
                hotBytes = hotTotal,
                coldBytes = coldTotal,
                hotPercent = hotPercent,
                kvPerTokenBytes = kvPerToken,
                kvBytes = kvBytes,
                kvPrecision = kvPrecision,
                computeBytes = compute,
                anonymousBytes = anonymous,
                coldResidentBytes = 0L,
                storageStreamedBytes = coldTotal,
                minimumRamBytes = hotTotal + anonymous,
                plannedRamBytes = hotTotal + anonymous,
                worstCaseRamBytes = shape.fileBytes + anonymous,
                contextSize = ctx,
                requestedContextSize = requestedContext,
                availableContext = contexts.first(),
                threads = threads,
                batchSize = BATCH_SIZE,
                ubatchSize = UBATCH_SIZE,
                useMmap = true,
                lazyMode = "on",
                warnings = warningsFor(device, shape, modelContext, requestedContext, FitLevel.BLOCKED, ctx, hotPercent, false, reasons),
                reasons = reasons,
                summary = reasons.first(),
            )
        }

        val threads = recommendedThreads(device, chosen.fit)
        val lazyMode = if (chosen.fit == FitLevel.TIGHT || (moeLayout && chosen.fit != FitLevel.SAFE)) "on" else "auto"
        val reasons = mutableListOf<String>()
        if (!device.nativeAbiSupported) {
            reasons += "This app ships native inference code for arm64-v8a and x86_64 only. This device cannot run it."
        }
        if (device.lowMemory) {
            reasons += "Android currently reports low memory. Close other apps and refresh the device scan before loading."
        }
        val planned = hotTotal + chosen.coldResident + chosen.anonymous
        val fit = if (device.lowMemory || !device.nativeAbiSupported) FitLevel.BLOCKED else chosen.fit
        val canLoad = fit != FitLevel.BLOCKED
        val summary = when (fit) {
            FitLevel.SAFE ->
                "All weights and context fit in the safe RAM budget. Planned RAM use ${Formatters.bytes(planned)} " +
                    "of ${Formatters.bytes(budget)}."
            FitLevel.STREAMING ->
                "${Formatters.percent(hotPercent)} always-used core stays hot. " +
                    "${Formatters.bytes(chosen.storageStreamed)} of cold weights stay in storage until needed. " +
                    "Planned RAM use ${Formatters.bytes(planned)} of ${Formatters.bytes(budget)}."
            FitLevel.TIGHT ->
                "Planned RAM use ${Formatters.bytes(planned)} is above the safe budget of ${Formatters.bytes(budget)}. " +
                    "Context and buffers fit (${Formatters.bytes(chosen.anonymous)}); weight pages will be reclaimed " +
                    "and read from storage as needed."
            FitLevel.BLOCKED -> reasons.firstOrNull() ?: "Not safe to load on this device right now."
        }
        return MemoryPlan(
            fit = fit,
            canLoad = canLoad,
            safeBudgetBytes = budget,
            systemReserveBytes = reserve,
            appOverheadBytes = APP_OVERHEAD_BYTES,
            fileBytes = shape.fileBytes,
            hotBytes = hotTotal,
            coldBytes = coldTotal,
            hotPercent = hotPercent,
            kvPerTokenBytes = chosen.kvPerTokenBytes,
            kvBytes = chosen.kvBytes,
            kvPrecision = chosen.kvPrecision,
            computeBytes = compute,
            anonymousBytes = chosen.anonymous,
            coldResidentBytes = chosen.coldResident,
            storageStreamedBytes = chosen.storageStreamed,
            minimumRamBytes = hotTotal + chosen.anonymous,
            plannedRamBytes = planned,
            worstCaseRamBytes = shape.fileBytes + chosen.anonymous,
            contextSize = chosen.context,
            requestedContextSize = requestedContext,
            availableContext = contexts.first(),
            threads = threads,
            batchSize = BATCH_SIZE,
            ubatchSize = UBATCH_SIZE,
            useMmap = true,
            lazyMode = lazyMode,
            warnings = warningsFor(
                device = device,
                shape = shape,
                modelContext = modelContext,
                requestedContext = requestedContext,
                fit = fit,
                chosenContext = chosen.context,
                hotPercent = hotPercent,
                kvQuantized = chosen.kvPrecision != KvPrecision.F16,
                extra = reasons,
            ),
            reasons = reasons,
            summary = summary,
        )
    }

    private fun warningsFor(
        device: DeviceProfile,
        shape: ModelShape,
        modelContext: Int,
        requestedContext: Int,
        fit: FitLevel,
        chosenContext: Int,
        hotPercent: Double,
        kvQuantized: Boolean,
        extra: List<String> = emptyList(),
    ): List<String> {
        val out = mutableListOf<String>()
        out += extra
        if (!shape.parsed) {
            out += "Preview only: the whole file is treated as used. The final plan is made after download."
        }
        if (!shape.kvFromMetadata) {
            out += "KV cache size is estimated from the file size. The final plan uses GGUF metadata."
        }
        if (shape.isMoE) {
            out += "Mixture-of-Experts layout: ${Formatters.percent(hotPercent)} is always-used core; " +
                "${Formatters.percent(1.0 - hotPercent)} is cold expert weights."
        } else {
            out += "Dense model: every weight is used for each token. Storage streaming cannot skip layers, " +
                "so speed depends on RAM and storage."
        }
        when (fit) {
            FitLevel.STREAMING -> {
                out += "Model is larger than safe RAM. Cold expert pages stay on storage and load on demand through memory mapping."
                out += storageStreamingWarning(device)
            }
            FitLevel.TIGHT -> {
                out += storageStreamingWarning(device)
                out += "Hot core plus context does not fit safe RAM. Even always-used weight pages will be read from " +
                    "storage. Tokens will likely be slow; close other apps or use a smaller quant."
                out += "The OS can reclaim file-backed weight pages, and anonymous memory fits. Do not open other apps " +
                    "while generating."
            }
            FitLevel.BLOCKED -> Unit
            FitLevel.SAFE -> Unit
        }
        if (kvQuantized) {
            out += "KV cache is quantized to fit RAM. Lower precision can reduce answer quality."
        }
        if (chosenContext < requestedContext) {
            out += "Context reduced from $requestedContext to $chosenContext tokens to fit the safe RAM budget."
        }
        if (modelContext in 1 until requestedContext) {
            out += "Model metadata limits context to $modelContext tokens."
        }
        if (fit != FitLevel.BLOCKED) {
            out += "The app stops generation if Android reports low memory. RAM plans are a snapshot; free RAM can change."
        }
        return out
    }

    private fun storageStreamingWarning(device: DeviceProfile): String {
        val bus = device.storageBus.lowercase()
        return when {
            device.storageKind == com.tierrun.app.model.StorageKind.REMOVABLE ->
                "Model storage is removable. Cold reads may be slower and can fail if the card is removed."
            bus.contains("emmc") || bus.contains("sd-class") ->
                "Storage looks like eMMC/SD-class. Cold expert reads will be slower; expect fewer tokens per second."
            bus.contains("ufs") || bus.contains("nvme") ->
                "Storage looks like UFS/NVMe-class. Cold expert reads can use faster flash."
            else -> "Android does not expose the storage bus. Cold-read speed is unknown until you measure it."
        }
    }

    private fun buildContexts(limit: Int, modelContext: Int): List<Int> {
        val capped = if (modelContext >= 256) min(limit, modelContext) else limit
        val out = mutableListOf(capped)
        if (capped > 512) {
            for (step in DEFAULT_CONTEXT_STEPS) {
                if (step < capped && step >= 512) out += step
            }
        }
        return out.distinct().sortedDescending()
    }

    private fun computeBytes(fileBytes: Long): Long {
        val scaled = fileBytes * 35L / 1000L
        return scaled.coerceIn(MIN_COMPUTE_BYTES, MAX_COMPUTE_BYTES)
    }

    private fun kvPerToken(shape: ModelShape, precision: KvPrecision): Long {
        return when (precision) {
            KvPrecision.F16 -> shape.kvPerTokenF16.coerceAtLeast(1L)
            KvPrecision.Q8_0 -> (shape.kvPerTokenF16 / 2L).coerceAtLeast(1L)
            // Q4_0 has block overhead: about 0.5625 bytes per value instead of 2.
            KvPrecision.Q4_0 -> (shape.kvPerTokenF16 * 9L / 32L).coerceAtLeast(1L)
        }
    }

    private fun recommendedThreads(device: DeviceProfile, fit: FitLevel): Int {
        val cores = device.cpuCount.coerceAtLeast(1)
        val preferred = if (device.bigCoreCount > 0) device.bigCoreCount else max(1, (cores + 1) / 2)
        var cap = when (fit) {
            FitLevel.SAFE -> 6
            FitLevel.STREAMING -> 4
            FitLevel.TIGHT -> 3
            FitLevel.BLOCKED -> 2
        }
        // Low-RAM phones usually have weaker cooling. Fewer threads limit heat and memory pressure.
        if (device.lowRamDevice) cap = min(cap, 3)
        return preferred.coerceIn(1, max(1, min(cores, cap)))
    }

    private data class Candidate(
        val context: Int,
        val kvPrecision: KvPrecision,
        val kvPerTokenBytes: Long,
        val kvBytes: Long,
        val anonymous: Long,
        val hotNeed: Long,
        val coldResident: Long,
        val storageStreamed: Long,
        val fit: FitLevel,
    )

    private fun evaluate(
        ctx: Int,
        kvPrecision: KvPrecision,
        shape: ModelShape,
        hotTotal: Long,
        coldTotal: Long,
        compute: Long,
        budget: Long,
    ): Candidate? {
        val perToken = kvPerToken(shape, kvPrecision)
        val kvBytes = perToken * ctx
        val anonymous = kvBytes + compute + APP_OVERHEAD_BYTES
        if (anonymous > budget) return null
        val hotNeed = hotTotal + anonymous
        val coldResident = if (hotNeed <= budget) min(coldTotal, budget - hotNeed) else 0L
        val fit = when {
            hotTotal + coldTotal + anonymous <= budget -> FitLevel.SAFE
            hotNeed <= budget -> FitLevel.STREAMING
            else -> FitLevel.TIGHT
        }
        return Candidate(
            context = ctx,
            kvPrecision = kvPrecision,
            kvPerTokenBytes = perToken,
            kvBytes = kvBytes,
            anonymous = anonymous,
            hotNeed = hotNeed,
            coldResident = coldResident,
            storageStreamed = coldTotal - coldResident,
            fit = fit,
        )
    }
}

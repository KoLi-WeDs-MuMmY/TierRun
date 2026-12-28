package com.tierrun.app.model

enum class StorageKind { INTERNAL_FLASH, REMOVABLE, UNKNOWN }

data class DeviceProfile(
    val totalRamBytes: Long,
    val availRamBytes: Long,
    val thresholdBytes: Long,
    val lowMemory: Boolean,
    val lowRamDevice: Boolean,
    val memoryClassMb: Int,
    val largeMemoryClassMb: Int,
    val javaMaxHeapBytes: Long,
    val cpuCount: Int,
    val bigCoreCount: Int,
    val abi: String,
    val soc: String,
    val deviceName: String,
    val androidRelease: String,
    val sdkInt: Int,
    val storageFreeBytes: Long,
    val storageTotalBytes: Long,
    val storageKind: StorageKind,
    val storageBus: String,
    val cpuFeatures: List<String>,
    val nativeAbiSupported: Boolean,
)

data class GgufTensorInfo(
    val name: String,
    val relativeOffset: Long,
    val sizeBytes: Long,
    val dimensions: List<Long>,
    val ggmlType: Int,
    val cold: Boolean,
)

data class GgufInfo(
    val fileSizeBytes: Long,
    val version: Int,
    val tensorCount: Int,
    val architecture: String,
    val modelName: String,
    val quant: String,
    val blockCount: Int,
    val embeddingLength: Int,
    val headCount: Int,
    val headCountKv: Int,
    val keyLength: Int,
    val valueLength: Int,
    val expertCount: Int,
    val expertUsedCount: Int,
    val contextLength: Int,
    val tensorBytes: Long,
    val hotTensorBytes: Long,
    val coldTensorBytes: Long,
    val otherBytes: Long,
    val hotTensorCount: Int,
    val coldTensorCount: Int,
) {
    val isMoE: Boolean get() = coldTensorCount > 0 || expertCount > 0
}

data class ModelRecord(
    val id: String,
    val displayName: String,
    val fileName: String,
    val path: String,
    val sizeBytes: Long,
    val repoId: String?,
    val sourceUrl: String,
    val quant: String,
    val architecture: String,
    val isMoE: Boolean,
    val blockCount: Int,
    val embeddingLength: Int,
    val headCount: Int,
    val headCountKv: Int,
    val keyLength: Int,
    val valueLength: Int,
    val expertCount: Int,
    val expertUsedCount: Int,
    val contextLength: Int,
    val tensorBytes: Long,
    val hotTensorBytes: Long,
    val coldTensorBytes: Long,
    val otherBytes: Long,
    val tensorCount: Int,
    val hotTensorCount: Int,
    val coldTensorCount: Int,
    val addedAt: Long,
)

/** The only model facts the memory planner needs. */
data class ModelShape(
    val fileBytes: Long,
    val hotWeightBytes: Long,
    val coldWeightBytes: Long,
    val otherBytes: Long,
    val kvPerTokenF16: Long,
    val kvFromMetadata: Boolean,
    val isMoE: Boolean,
    val parsed: Boolean,
)

enum class KvPrecision(val label: String, val divisor: Int) {
    F16("F16", 1),
    Q8_0("Q8_0", 2),
    Q4_0("Q4_0", 4),
}

enum class FitLevel(val label: String) {
    SAFE("Fits in safe RAM"),
    STREAMING("Streams from storage"),
    TIGHT("Tight: hot core also streams"),
    BLOCKED("Blocked for safety"),
}

data class MemoryPlan(
    val fit: FitLevel,
    val canLoad: Boolean,
    val safeBudgetBytes: Long,
    val systemReserveBytes: Long,
    val appOverheadBytes: Long,
    val fileBytes: Long,
    val hotBytes: Long,
    val coldBytes: Long,
    val hotPercent: Double,
    val kvPerTokenBytes: Long,
    val kvBytes: Long,
    val kvPrecision: KvPrecision,
    val computeBytes: Long,
    val anonymousBytes: Long,
    val coldResidentBytes: Long,
    val storageStreamedBytes: Long,
    val minimumRamBytes: Long,
    val plannedRamBytes: Long,
    val worstCaseRamBytes: Long,
    val contextSize: Int,
    val requestedContextSize: Int,
    val availableContext: Int,
    val threads: Int,
    val batchSize: Int,
    val ubatchSize: Int,
    val useMmap: Boolean,
    val lazyMode: String,
    val warnings: List<String>,
    val reasons: List<String>,
    val summary: String,
)

data class HfRepo(
    val id: String,
    val downloads: Long,
    val likes: Long,
    val gated: Boolean,
    val pipelineTag: String?,
)

data class HfFile(
    val path: String,
    val sizeBytes: Long,
    val downloadUrl: String,
    val quant: String,
)

enum class DownloadStatus { QUEUED, RUNNING, COMPLETED, FAILED, CANCELLED }

data class DownloadTask(
    val id: String,
    val url: String,
    val destPath: String,
    val fileName: String,
    val displayName: String,
    val repoId: String?,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val status: DownloadStatus,
    val error: String? = null,
    val bytesPerSecond: Long = 0L,
    val modelId: String? = null,
    val updatedAt: Long = 0L,
) {
    val fraction: Float
        get() = if (totalBytes > 0) (downloadedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
}

data class ChatTurn(
    val role: String,
    val content: String,
    val stats: String? = null,
    val isError: Boolean = false,
)

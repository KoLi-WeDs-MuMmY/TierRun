package com.tierrun.app.core

import com.tierrun.app.model.GgufInfo
import com.tierrun.app.model.GgufTensorInfo
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import kotlin.math.min

class GgufFormatException(message: String) : IOException(message)

/**
 * Reads a GGUF header, its metadata and its tensor directory without loading tensor data.
 * GGUF is little-endian. Only versions 2 and 3 are accepted here; version 1 is obsolete.
 */
object GgufParser {
    private const val MAGIC: Long = 0x46554747L // "GGUF"
    private const val MAX_KV_COUNT = 1_000_000L
    private const val MAX_TENSOR_COUNT = 2_000_000L
    private const val MAX_DIMS = 8

    private val WANTED_SUFFIXES = listOf(
        ".block_count",
        ".embedding_length",
        ".attention.head_count",
        ".attention.head_count_kv",
        ".attention.key_length",
        ".attention.value_length",
        ".context_length",
        ".expert_count",
        ".expert_used_count",
    )

    private val QUANT_RE = Regex(
        "(?i)(?:^|[-_.])((?:I?Q\\d(?:_[A-Z0-9]+)*|BF16|F16|FP16|F32|FP32|MXFP4(?:_MOE)?|TQ\\d_\\d))(?=[-_.]|$)",
    )

    fun quantFromFileName(fileName: String): String? {
        return QUANT_RE.findAll(fileName).lastOrNull()?.groupValues?.getOrNull(1)?.uppercase()
    }

    fun fileTypeLabel(fileType: Int): String? = when (fileType) {
        0 -> "F32"
        1 -> "F16"
        2 -> "Q4_0"
        3 -> "Q4_1"
        7 -> "Q8_0"
        8 -> "Q5_0"
        9 -> "Q5_1"
        10 -> "Q2_K"
        11 -> "Q3_K_S"
        12 -> "Q3_K_M"
        13 -> "Q3_K_L"
        14 -> "Q4_K_S"
        15 -> "Q4_K_M"
        16 -> "Q5_K_S"
        17 -> "Q5_K_M"
        18 -> "Q6_K"
        19 -> "IQ2_XXS"
        20 -> "IQ2_XS"
        21 -> "Q2_K_S"
        22 -> "IQ3_XS"
        23 -> "IQ3_XXS"
        24 -> "IQ1_S"
        25 -> "IQ4_NL"
        26 -> "IQ3_S"
        27 -> "IQ3_M"
        28 -> "IQ2_S"
        29 -> "IQ2_M"
        30 -> "IQ4_XS"
        31 -> "IQ1_M"
        32 -> "BF16"
        36 -> "TQ1_0"
        37 -> "TQ2_0"
        38 -> "MXFP4_MOE"
        else -> null
    }

    /** Expert weights are cold: a token uses only a few experts per layer. Shared experts stay hot. */
    fun isColdExpertTensor(name: String): Boolean {
        val n = name.lowercase()
        if (n.contains("shexp") || n.contains("shared")) return false
        return n.contains("_exps.") || n.contains("_exps_") || n.contains("_exp.") ||
            n.contains("_experts.") || n.contains("_expert.") ||
            n.contains(".experts.") || n.contains(".expert.") || n.contains("_experts_")
    }

    @Throws(IOException::class)
    fun parse(file: File): GgufInfo {
        if (!file.isFile) throw GgufFormatException("Model file does not exist.")
        if (file.length() < 24L) throw GgufFormatException("File is too small to be a GGUF model.")
        BufferedInputStream(FileInputStream(file), 1 shl 16).use { input ->
            val reader = LeReader(input)
            val magic = reader.u32()
            if (magic != MAGIC) throw GgufFormatException("Not a GGUF file (bad magic).")
            val version = reader.u32().toInt()
            if (version != 2 && version != 3) {
                throw GgufFormatException("Unsupported GGUF version $version. Only version 2 and 3 are supported.")
            }
            val tensorCount = reader.u64()
            val kvCount = reader.u64()
            if (kvCount < 0 || kvCount > MAX_KV_COUNT) throw GgufFormatException("Invalid GGUF metadata count.")
            if (tensorCount < 0 || tensorCount > MAX_TENSOR_COUNT) throw GgufFormatException("Invalid GGUF tensor count.")

            val metadata = HashMap<String, Meta>()
            for (i in 0 until kvCount) {
                val key = reader.string(1024) ?: throw GgufFormatException("Invalid metadata key.")
                val type = reader.u32().toInt()
                val capture = isWantedKey(key)
                val value = readValue(reader, type, capture, depth = 0)
                if (capture && value != null && metadata.size < 512) metadata[key] = value
            }

            val rawTensors = ArrayList<RawTensor>(tensorCount.toInt())
            for (i in 0 until tensorCount.toInt()) {
                val name = reader.string(1024) ?: throw GgufFormatException("Invalid tensor name.")
                val dimsCount = reader.u32().toInt()
                if (dimsCount !in 1..MAX_DIMS) throw GgufFormatException("Invalid tensor dimensions for $name.")
                val dims = LongArray(dimsCount) { reader.u64() }
                val type = reader.u32().toInt()
                val relativeOffset = reader.u64()
                if (relativeOffset < 0 || dims.any { it < 0 }) {
                    throw GgufFormatException("Invalid tensor layout for $name.")
                }
                rawTensors += RawTensor(name, relativeOffset, dims.toList(), type)
            }

            val architecture = metadata.text("general.architecture") ?: "unknown"
            val alignmentLong = metadata.number("general.alignment", architecture) ?: 32L
            val alignment = if (alignmentLong in 1..(1L shl 20) && (alignmentLong and (alignmentLong - 1L)) == 0L) {
                alignmentLong.toInt()
            } else {
                32
            }
            val headerEnd = reader.totalBytes
            val dataStart = align(headerEnd, alignment)
            val fileSize = file.length()
            if (dataStart > fileSize) throw GgufFormatException("GGUF data starts past the end of the file.")
            val dataSize = fileSize - dataStart

            rawTensors.sortBy { it.relativeOffset }
            val tensors = ArrayList<GgufTensorInfo>(rawTensors.size)
            var hotBytes = 0L
            var coldBytes = 0L
            var hotCount = 0
            var coldCount = 0
            for (index in rawTensors.indices) {
                val raw = rawTensors[index]
                val nextOffset = if (index + 1 < rawTensors.size) rawTensors[index + 1].relativeOffset else dataSize
                if (raw.relativeOffset > dataSize) throw GgufFormatException("Tensor ${raw.name} starts past the end of the file.")
                var size = nextOffset - raw.relativeOffset
                if (size < 0L) size = 0L
                val end = raw.relativeOffset + size
                if (end > dataSize) size = (dataSize - raw.relativeOffset).coerceAtLeast(0L)
                val cold = isColdExpertTensor(raw.name)
                if (cold) {
                    coldBytes += size
                    coldCount++
                } else {
                    hotBytes += size
                    hotCount++
                }
                tensors += GgufTensorInfo(raw.name, raw.relativeOffset, size, raw.dimensions, raw.type, cold)
            }

            val tensorBytes = hotBytes + coldBytes
            if (tensorBytes > fileSize) throw GgufFormatException("Tensor data is larger than the file.")
            val otherBytes = (fileSize - tensorBytes).coerceAtLeast(0L)

            val blockCount = metadata.number(".block_count", architecture)?.toInt()?.coerceAtLeast(0) ?: 0
            val embedding = metadata.number(".embedding_length", architecture)?.toInt()?.coerceAtLeast(0) ?: 0
            val headCount = metadata.number(".attention.head_count", architecture)?.toInt()?.coerceAtLeast(0) ?: 0
            val headCountKv = metadata.number(".attention.head_count_kv", architecture)?.toInt()?.coerceAtLeast(0)
                ?: headCount
            val keyLength = metadata.number(".attention.key_length", architecture)?.toInt()?.coerceAtLeast(0) ?: 0
            val valueLength = metadata.number(".attention.value_length", architecture)?.toInt()?.coerceAtLeast(0) ?: 0
            val expertCount = metadata.number(".expert_count", architecture)?.toInt()?.coerceAtLeast(0) ?: 0
            val expertUsed = metadata.number(".expert_used_count", architecture)?.toInt()?.coerceAtLeast(0) ?: 0
            val contextLength = metadata.number(".context_length", architecture)?.toLong()?.coerceIn(0L, Int.MAX_VALUE.toLong())
                ?.toInt() ?: 0
            val fileType = metadata.number("general.file_type", architecture)?.toInt()
            val quant = fileType?.let { fileTypeLabel(it) } ?: quantFromFileName(file.name) ?: "unknown"
            val modelName = metadata.text("general.name")
                ?: metadata.text("general.basename")
                ?: file.nameWithoutExtension
            val isMoE = coldCount > 0 || expertCount > 0
            if (isMoE && coldCount == 0) {
                // Metadata says MoE, but no expert tensor name was recognized. Treat all weights as hot
                // so the plan stays safe, and let the parser expose the layout counts.
                hotBytes = tensorBytes
                coldBytes = 0L
            }

            return GgufInfo(
                fileSizeBytes = fileSize,
                version = version,
                tensorCount = tensorCount.toInt(),
                architecture = architecture,
                modelName = modelName,
                quant = quant,
                blockCount = blockCount,
                embeddingLength = embedding,
                headCount = headCount,
                headCountKv = headCountKv,
                keyLength = keyLength,
                valueLength = valueLength,
                expertCount = expertCount,
                expertUsedCount = expertUsed,
                contextLength = contextLength,
                tensorBytes = tensorBytes,
                hotTensorBytes = hotBytes,
                coldTensorBytes = coldBytes,
                otherBytes = otherBytes,
                hotTensorCount = if (coldCount > 0) hotCount else tensors.size,
                coldTensorCount = coldCount,
            )
        }
    }

    private fun isWantedKey(key: String): Boolean {
        if (key == "general.architecture" || key == "general.name" || key == "general.basename" ||
            key == "general.file_type" || key == "general.alignment"
        ) return true
        return WANTED_SUFFIXES.any { key.endsWith(it) }
    }

    private fun align(value: Long, alignment: Int): Long {
        val mask = (alignment - 1).toLong()
        return (value + mask) and mask.inv()
    }

    private sealed interface Meta {
        data class Num(val value: Double, val raw: Long) : Meta
        data class Text(val value: String) : Meta
    }

    private fun Map<String, Meta>.entryFor(suffix: String, architecture: String): Meta? {
        return this["$architecture$suffix"] ?: this.entries.firstOrNull { it.key.endsWith(suffix) }?.value
    }

    private fun Map<String, Meta>.number(suffix: String, architecture: String): Long? {
        if (!suffix.startsWith(".")) return (this[suffix] as? Meta.Num)?.raw
        return (entryFor(suffix, architecture) as? Meta.Num)?.raw
    }

    private fun Map<String, Meta>.text(key: String): String? = (this[key] as? Meta.Text)?.value

    private fun readValue(reader: LeReader, type: Int, capture: Boolean, depth: Int): Meta? {
        if (depth > 8) throw GgufFormatException("Metadata arrays are nested too deeply.")
        return when (type) {
            0, 1, 2, 3, 4, 5, 10, 11 -> {
                val value = readInteger(reader, type)
                if (capture) Meta.Num(value.toDouble(), value) else null
            }
            6 -> {
                val value = Float.fromBits(reader.u32().toInt())
                if (capture) Meta.Num(value.toDouble(), value.toLong()) else null
            }
            7 -> {
                val value = reader.u8() != 0
                if (capture) Meta.Num(if (value) 1.0 else 0.0, if (value) 1L else 0L) else null
            }
            8 -> {
                if (capture) reader.string(4096)?.let { Meta.Text(it) } else {
                    reader.skipString()
                    null
                }
            }
            9 -> readArray(reader, capture, depth)
            else -> throw GgufFormatException("Unknown GGUF metadata value type $type.")
        }
    }

    private fun readArray(reader: LeReader, capture: Boolean, depth: Int): Meta? {
        val elementType = reader.u32().toInt()
        val count = reader.u64()
        if (count < 0 || count > 200_000_000L) throw GgufFormatException("Invalid GGUF array length.")
        val numeric = elementType in 0..7 || elementType == 10 || elementType == 11 || elementType == 12
        if (numeric) {
            if (capture) {
                // Only numeric arrays for KV-head keys are captured. Keep the largest value so the
                // KV cache estimate is conservative when layers have different head counts.
                var maxValue = Long.MIN_VALUE
                var maxDouble = Double.NEGATIVE_INFINITY
                val isFloat = elementType == 6 || elementType == 12
                val limit = min(count, 1_000_000L).toInt()
                for (i in 0 until limit) {
                    when (elementType) {
                        0, 1, 2, 3, 4, 5, 10, 11 -> {
                            val v = readInteger(reader, elementType)
                            if (v > maxValue) maxValue = v
                            if (v.toDouble() > maxDouble) maxDouble = v.toDouble()
                        }
                        6 -> {
                            val v = Float.fromBits(reader.u32().toInt()).toDouble()
                            if (v > maxDouble) maxDouble = v
                        }
                        7 -> {
                            val v = if (reader.u8() != 0) 1 else 0
                            if (v.toDouble() > maxDouble) maxDouble = v.toDouble()
                        }
                        12 -> {
                            val v = Double.fromBits(reader.u64())
                            if (v > maxDouble) maxDouble = v
                        }
                    }
                }
                if (count > limit) skipArrayTail(reader, elementType, count - limit)
                return if (isFloat) Meta.Num(maxDouble, maxDouble.toLong()) else Meta.Num(maxDouble, maxValue)
            }
            val size = fixedElementSize(elementType)
            if (size == null || count == 0L) {
                if (size != null) reader.skip(count * size) else skipArrayTail(reader, elementType, count)
            } else {
                reader.skip(count * size)
            }
            return null
        }
        if (elementType == 8) {
            for (i in 0 until count) reader.skipString()
            return null
        }
        if (elementType == 9) {
            for (i in 0 until count) {
                val nestedType = reader.u32().toInt()
                readValue(reader, nestedType, capture = false, depth = depth + 1)
            }
            return null
        }
        throw GgufFormatException("Unknown GGUF array element type $elementType.")
    }

    private fun skipArrayTail(reader: LeReader, elementType: Int, count: Long) {
        if (count <= 0) return
        val size = fixedElementSize(elementType)
        if (size != null) {
            reader.skip(count * size)
            return
        }
        if (elementType == 8) {
            for (i in 0 until count) reader.skipString()
            return
        }
        if (elementType == 9) {
            for (i in 0 until count) {
                val nestedType = reader.u32().toInt()
                readValue(reader, nestedType, capture = false, depth = 1)
            }
            return
        }
        throw GgufFormatException("Unknown GGUF array element type $elementType.")
    }

    private fun fixedElementSize(type: Int): Int? = when (type) {
        0, 1, 7 -> 1
        2, 3 -> 2
        4, 5, 6 -> 4
        10, 11, 12 -> 8
        else -> null
    }

    private fun readInteger(reader: LeReader, type: Int): Long = when (type) {
        0 -> reader.u8().toLong()
        1 -> reader.u8().toByte().toLong()
        2 -> reader.u16().toLong()
        3 -> reader.u16().toShort().toLong()
        4 -> reader.u32()
        5 -> reader.u32().toInt().toLong()
        10, 11 -> reader.u64()
        else -> throw GgufFormatException("Type $type is not an integer.")
    }

    private data class RawTensor(
        val name: String,
        val relativeOffset: Long,
        val dimensions: List<Long>,
        val type: Int,
    )

    private class LeReader(private val input: InputStream) : Closeable {
        private val buffer = ByteArray(1 shl 16)
        private var position = 0
        private var limit = 0
        var totalBytes: Long = 0L
            private set

        private fun fill() {
            if (position >= limit) {
                limit = input.read(buffer)
                position = 0
                if (limit <= 0) throw EOFException("Unexpected end of GGUF file.")
            }
        }

        fun u8(): Int {
            fill()
            totalBytes++
            return buffer[position++].toInt() and 0xFF
        }

        fun u16(): Int = u8() or (u8() shl 8)

        fun u32(): Long = u8().toLong() or (u8().toLong() shl 8) or (u8().toLong() shl 16) or (u8().toLong() shl 24)

        fun u64(): Long = u32() or (u32() shl 32)

        fun skip(count: Long) {
            if (count <= 0) return
            var remaining = count
            while (remaining > 0) {
                if (position >= limit) fill()
                val take = min(remaining, (limit - position).toLong()).toInt()
                position += take
                totalBytes += take
                remaining -= take
            }
        }

        fun bytes(count: Int): ByteArray {
            val out = ByteArray(count)
            var offset = 0
            while (offset < count) {
                if (position >= limit) fill()
                val take = min(count - offset, limit - position)
                System.arraycopy(buffer, position, out, offset, take)
                position += take
                offset += take
                totalBytes += take
            }
            return out
        }

        fun string(maxKeep: Int): String? {
            val length = u64()
            if (length < 0 || length > 512L * 1024L * 1024L) throw GgufFormatException("Invalid string length in GGUF.")
            if (length > maxKeep) {
                skip(length)
                return null
            }
            return String(bytes(length.toInt()), Charsets.UTF_8)
        }

        fun skipString() {
            val length = u64()
            if (length < 0 || length > 512L * 1024L * 1024L) throw GgufFormatException("Invalid string length in GGUF.")
            skip(length)
        }

        override fun close() {
            input.close()
        }
    }
}

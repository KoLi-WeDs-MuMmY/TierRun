package com.tierrun.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream

class GgufParserTest {

    private class LeWriter {
        private val bytes = ByteArrayOutputStream()
        fun u8(v: Int) { bytes.write(v and 0xFF) }
        fun u32(v: Long) {
            repeat(4) { shift -> u8(((v shr (8 * shift)) and 0xFF).toInt()) }
        }
        fun u64(v: Long) {
            repeat(8) { shift -> u8(((v shr (8 * shift)) and 0xFF).toInt()) }
        }
        fun string(s: String) {
            val b = s.toByteArray(Charsets.UTF_8)
            u64(b.size.toLong())
            bytes.write(b)
        }
        fun size(): Int = bytes.size()
        fun toByteArray(): ByteArray = bytes.toByteArray()
    }

    private fun writeMetadataString(w: LeWriter, key: String, value: String) {
        w.string(key)
        w.u32(8)
        w.string(value)
    }

    private fun writeMetadataUInt32(w: LeWriter, key: String, value: Long) {
        w.string(key)
        w.u32(4)
        w.u32(value)
    }

    private fun writeSynthetic(file: File, kvHeadsAsArray: Boolean = false) {
        val w = LeWriter()
        w.u32(0x46554747L)
        w.u32(3)
        w.u64(7)
        w.u64(14)

        writeMetadataString(w, "general.architecture", "testmoe")
        writeMetadataUInt32(w, "testmoe.block_count", 4)
        writeMetadataUInt32(w, "testmoe.embedding_length", 512)
        writeMetadataUInt32(w, "testmoe.attention.head_count", 8)
        if (kvHeadsAsArray) {
            w.string("testmoe.attention.head_count_kv")
            w.u32(9)
            w.u32(4)
            w.u64(2)
            w.u32(2)
            w.u32(8)
        } else {
            writeMetadataUInt32(w, "testmoe.attention.head_count_kv", 2)
        }
        writeMetadataUInt32(w, "testmoe.attention.key_length", 64)
        writeMetadataUInt32(w, "testmoe.attention.value_length", 64)
        writeMetadataUInt32(w, "testmoe.context_length", 32768)
        writeMetadataUInt32(w, "testmoe.expert_count", 8)
        writeMetadataUInt32(w, "testmoe.expert_used_count", 2)
        writeMetadataUInt32(w, "general.file_type", 15)
        writeMetadataUInt32(w, "general.alignment", 32)
        writeMetadataString(w, "general.name", "Synthetic MoE")

        // A skip-only string array, like a tokenizer vocabulary.
        w.string("tokenizer.ggml.tokens")
        w.u32(9)
        w.u32(8)
        w.u64(40)
        for (i in 0 until 40) w.string("token$i")

        data class T(val name: String, val offset: Long, val dims: List<Long>, val type: Int, val bytes: Long)
        val tensors = listOf(
            T("token_embd.weight", 0, listOf(512, 32), 1, 64),
            T("blk.0.attn_q.weight", 64, listOf(512, 32), 1, 128),
            T("blk.0.ffn_gate_inp.weight", 192, listOf(8, 512), 1, 64),
            T("blk.0.ffn_gate_exps.weight", 256, listOf(512, 8, 4), 1, 384),
            T("blk.0.ffn_down_exps.weight", 640, listOf(512, 8, 4), 1, 384),
            T("blk.0.ffn_gate_shexp.weight", 1024, listOf(512, 32), 1, 128),
            T("output.weight", 1152, listOf(512, 32), 1, 64),
        )
        for (t in tensors) {
            w.string(t.name)
            w.u32(t.dims.size.toLong())
            t.dims.forEach { w.u64(it) }
            w.u32(t.type.toLong())
            w.u64(t.offset)
        }
        val data = w.toByteArray()
        val padding = (32 - (data.size % 32)) % 32
        FileOutputStream(file).use { out ->
            out.write(data)
            out.write(ByteArray(padding))
            out.write(ByteArray(1216))
        }
    }

    @Test
    fun parsesGgufMetadataTensorsAndHotColdSplit() {
        val file = File.createTempFile("tierrun-synthetic", ".gguf")
        try {
            writeSynthetic(file)
            val info = GgufParser.parse(file)

            assertEquals(3, info.version)
            assertEquals(7, info.tensorCount)
            assertEquals("testmoe", info.architecture)
            assertEquals("Synthetic MoE", info.modelName)
            assertEquals("Q4_K_M", info.quant)
            assertEquals(4, info.blockCount)
            assertEquals(512, info.embeddingLength)
            assertEquals(8, info.headCount)
            assertEquals(2, info.headCountKv)
            assertEquals(64, info.keyLength)
            assertEquals(32768, info.contextLength)
            assertEquals(8, info.expertCount)
            assertEquals(2, info.expertUsedCount)
            assertTrue(info.isMoE)

            assertEquals(1216L, info.tensorBytes)
            assertEquals(448L, info.hotTensorBytes)
            assertEquals(768L, info.coldTensorBytes)
            // otherBytes is header/metadata/alignment padding, not tensor data.
            assertEquals(file.length() - info.tensorBytes, info.otherBytes)
            assertTrue(info.otherBytes > 0L)
            assertEquals(file.length(), info.tensorBytes + info.otherBytes)
            assertEquals(5, info.hotTensorCount)
            assertEquals(2, info.coldTensorCount)
        } finally {
            file.delete()
        }
    }

    @Test
    fun numericKvHeadArrayUsesTheLargestValue() {
        val file = File.createTempFile("tierrun-synthetic-array", ".gguf")
        try {
            writeSynthetic(file, kvHeadsAsArray = true)
            val info = GgufParser.parse(file)
            assertEquals(8, info.headCountKv)
        } finally {
            file.delete()
        }
    }

    @Test
    fun rejectsNonGgufAndShortFiles() {
        val bad = File.createTempFile("tierrun-bad", ".gguf")
        val short = File.createTempFile("tierrun-short", ".gguf")
        try {
            bad.writeBytes("not a gguf file at all, just some text to be long enough".toByteArray())
            short.writeBytes(byteArrayOf(1, 2, 3))
            try {
                GgufParser.parse(bad)
                fail("Expected GgufFormatException for bad magic")
            } catch (e: GgufFormatException) {
                assertTrue(e.message!!.contains("bad magic"))
            }
            try {
                GgufParser.parse(short)
                fail("Expected GgufFormatException for short file")
            } catch (e: GgufFormatException) {
                assertTrue(e.message!!.contains("too small"))
            }
        } finally {
            bad.delete()
            short.delete()
        }
    }

    @Test
    fun classifiesOnlyExpertWeightsAsCold() {
        assertTrue(GgufParser.isColdExpertTensor("blk.3.ffn_gate_exps.weight"))
        assertTrue(GgufParser.isColdExpertTensor("blk.3.ffn_up_exps.weight"))
        assertTrue(GgufParser.isColdExpertTensor("blk.3.ffn_down_exps.weight"))
        assertTrue(GgufParser.isColdExpertTensor("blk.3.ffn_gate_expert.weight"))
        assertFalse(GgufParser.isColdExpertTensor("blk.3.ffn_gate_inp.weight"))
        assertFalse(GgufParser.isColdExpertTensor("blk.3.ffn_gate_shexp.weight"))
        assertFalse(GgufParser.isColdExpertTensor("blk.0.attn_q.weight"))
        assertFalse(GgufParser.isColdExpertTensor("blk.0.attn_kv_a_mqa.weight"))
        assertFalse(GgufParser.isColdExpertTensor("token_embd.weight"))
        assertFalse(GgufParser.isColdExpertTensor("output.weight"))
    }

    @Test
    fun detectsQuantizationLabelsFromFileNames() {
        assertEquals("Q4_K_M", GgufParser.quantFromFileName("qwen2.5-0.5b-instruct-q4_k_m.gguf"))
        assertEquals("IQ4_XS", GgufParser.quantFromFileName("model-IQ4_XS.gguf"))
        assertEquals("FP16", GgufParser.quantFromFileName("model-fp16.gguf"))
        assertEquals("Q8_0", GgufParser.quantFromFileName("foo-Q8_0-00001-of-00002.gguf"))
        assertNull(GgufParser.quantFromFileName("plain-model.gguf"))
    }
}

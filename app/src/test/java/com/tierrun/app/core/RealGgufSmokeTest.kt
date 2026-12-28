package com.tierrun.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Optional local smoke test against a real GGUF file. Set TIERRUN_REAL_GGUF to a downloaded file.
 * The normal unit-test run does not need a model and this test does nothing without the variable.
 */
class RealGgufSmokeTest {
    @Test
    fun parsesRealGgufWhenProvided() {
        val path = System.getenv("TIERRUN_REAL_GGUF") ?: return
        val file = File(path)
        assertTrue("TIERRUN_REAL_GGUF does not point to a file: $path", file.isFile)
        val info = GgufParser.parse(file)
        println(
            "REAL_GGUF name=${info.modelName} arch=${info.architecture} quant=${info.quant} " +
                "tensors=${info.tensorCount} hot=${info.hotTensorBytes} cold=${info.coldTensorBytes} " +
                "other=${info.otherBytes} layers=${info.blockCount} kvHeads=${info.headCountKv} " +
                "keyLen=${info.keyLength} ctx=${info.contextLength} moe=${info.isMoE}",
        )
        assertTrue(info.tensorCount > 0)
        assertTrue(info.tensorBytes > 0L)
        assertEquals(file.length(), info.tensorBytes + info.otherBytes)
        assertEquals(info.tensorBytes, info.hotTensorBytes + info.coldTensorBytes)
        assertTrue(info.blockCount > 0)
        assertTrue(info.embeddingLength > 0)
        assertTrue(info.quant != "unknown")
    }
}

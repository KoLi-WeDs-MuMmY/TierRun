package com.tierrun.app.core

import com.tierrun.app.model.DeviceProfile
import com.tierrun.app.model.FitLevel
import com.tierrun.app.model.KvPrecision
import com.tierrun.app.model.ModelShape
import com.tierrun.app.model.StorageKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryPlannerTest {
    private val mib = 1024L * 1024L

    private fun device(
        totalMiB: Long = 8192,
        availMiB: Long = 4608,
        thresholdMiB: Long = 300,
        lowMemory: Boolean = false,
        lowRam: Boolean = false,
        cores: Int = 8,
        bigCores: Int = 4,
        abiSupported: Boolean = true,
    ): DeviceProfile = DeviceProfile(
        totalRamBytes = totalMiB * mib,
        availRamBytes = availMiB * mib,
        thresholdBytes = thresholdMiB * mib,
        lowMemory = lowMemory,
        lowRamDevice = lowRam,
        memoryClassMb = 256,
        largeMemoryClassMb = 512,
        javaMaxHeapBytes = 512L * mib,
        cpuCount = cores,
        bigCoreCount = bigCores,
        abi = if (abiSupported) "arm64-v8a" else "armeabi-v7a",
        soc = "Test SoC",
        deviceName = "Test Phone",
        androidRelease = "15",
        sdkInt = 35,
        storageFreeBytes = 50_000L * mib,
        storageTotalBytes = 128_000L * mib,
        storageKind = StorageKind.INTERNAL_FLASH,
        storageBus = "test",
        cpuFeatures = listOf("asimd", "dotprod"),
        nativeAbiSupported = abiSupported,
    )

    private fun moe(
        fileMiB: Long = 4096,
        hotPercent: Double = 0.20,
        kvPerTokenF16: Long = 16L * 1024L,
    ): ModelShape {
        val hot = (fileMiB * mib * hotPercent).toLong()
        return ModelShape(
            fileBytes = fileMiB * mib,
            hotWeightBytes = hot,
            coldWeightBytes = fileMiB * mib - hot,
            otherBytes = 0L,
            kvPerTokenF16 = kvPerTokenF16,
            kvFromMetadata = true,
            isMoE = true,
            parsed = true,
        )
    }

    @Test
    fun moeModelStreamsColdExpertsWhenItIsLargerThanSafeRam() {
        val plan = MemoryPlanner.plan(device(), moe(), contextLimit = 2048, modelContext = 32768)

        assertEquals(FitLevel.STREAMING, plan.fit)
        assertTrue(plan.canLoad)
        assertEquals(2048, plan.contextSize)
        assertEquals(KvPrecision.F16, plan.kvPrecision)
        assertEquals(4, plan.threads)
        assertEquals("on", plan.lazyMode)
        assertTrue(plan.useMmap)
        assertEquals(0.20, plan.hotPercent, 0.001)
        assertTrue(plan.plannedRamBytes <= plan.safeBudgetBytes)
        assertTrue(plan.coldResidentBytes > 0L)
        assertTrue(plan.storageStreamedBytes > 0L)
        assertTrue(plan.coldResidentBytes + plan.storageStreamedBytes == plan.coldBytes)
        assertTrue(plan.summary.contains("always-used core"))
        assertTrue(plan.warnings.any { it.contains("Mixture-of-Experts") })
        assertTrue(plan.warnings.any { it.contains("Cold expert pages") })
        assertTrue(plan.worstCaseRamBytes >= plan.fileBytes)
        assertTrue(plan.anonymousBytes == plan.kvBytes + plan.computeBytes + plan.appOverheadBytes)
    }

    @Test
    fun moeModelThatFitsIsSafeAndKeepsAllColdWeightsCached() {
        val plan = MemoryPlanner.plan(device(availMiB = 6144), moe(fileMiB = 1024), contextLimit = 2048)

        assertEquals(FitLevel.SAFE, plan.fit)
        assertTrue(plan.canLoad)
        assertEquals(0L, plan.storageStreamedBytes)
        assertEquals(plan.coldBytes, plan.coldResidentBytes)
        assertEquals("auto", plan.lazyMode)
        assertTrue(plan.plannedRamBytes <= plan.safeBudgetBytes)
    }

    @Test
    fun denseModelLargerThanRamIsTightButStillLoadableThroughMmap() {
        val shape = ModelShape(
            fileBytes = 3072L * mib,
            hotWeightBytes = 3072L * mib,
            coldWeightBytes = 0L,
            otherBytes = 0L,
            kvPerTokenF16 = 64L * 1024L,
            kvFromMetadata = true,
            isMoE = false,
            parsed = true,
        )
        val plan = MemoryPlanner.plan(device(totalMiB = 6144, availMiB = 2560), shape, contextLimit = 2048)

        assertEquals(FitLevel.TIGHT, plan.fit)
        assertTrue(plan.canLoad)
        assertEquals(0L, plan.coldBytes)
        assertEquals(plan.hotBytes + plan.anonymousBytes, plan.plannedRamBytes)
        assertEquals(plan.hotBytes + plan.anonymousBytes, plan.minimumRamBytes)
        assertTrue(plan.plannedRamBytes > plan.safeBudgetBytes)
        assertTrue(plan.anonymousBytes <= plan.safeBudgetBytes)
        assertTrue(plan.warnings.any { it.contains("Dense model") })
        assertTrue(plan.warnings.any { it.contains("Hot core plus context") })
    }

    @Test
    fun blockedWhenContextAndBuffersCannotFit() {
        val shape = ModelShape(
            fileBytes = 2048L * mib,
            hotWeightBytes = 512L * mib,
            coldWeightBytes = 1536L * mib,
            otherBytes = 0L,
            kvPerTokenF16 = 128L * 1024L,
            kvFromMetadata = true,
            isMoE = true,
            parsed = true,
        )
        val plan = MemoryPlanner.plan(device(totalMiB = 3072, availMiB = 500, thresholdMiB = 200), shape, contextLimit = 2048)

        assertEquals(FitLevel.BLOCKED, plan.fit)
        assertFalse(plan.canLoad)
        assertTrue(plan.anonymousBytes > plan.safeBudgetBytes)
        assertTrue(plan.reasons.first().contains("Needs at least"))
        assertEquals(512, plan.contextSize)
        assertEquals(KvPrecision.Q4_0, plan.kvPrecision)
    }

    @Test
    fun lowMemoryFlagBlocksEvenAModelThatWouldOtherwiseFit() {
        val plan = MemoryPlanner.plan(device(availMiB = 6144, lowMemory = true), moe(fileMiB = 1024), contextLimit = 2048)

        assertEquals(FitLevel.BLOCKED, plan.fit)
        assertFalse(plan.canLoad)
        assertTrue(plan.reasons.any { it.contains("low memory", ignoreCase = true) })
    }

    @Test
    fun plannerReducesContextAndQuantizesKvBeforeGivingUp() {
        // 4 GiB phone, 1229 MiB free: safe budget is about 820 MiB after the 409 MiB reserve.
        // At 2048 tokens even Q4_0 KV does not leave room for the 614 MiB hot core, so the
        // planner drops to 1024 tokens and Q4_0, which fits as a streaming plan.
        val plan = MemoryPlanner.plan(
            device(totalMiB = 4096, availMiB = 1229, thresholdMiB = 200),
            moe(fileMiB = 1536, hotPercent = 0.40, kvPerTokenF16 = 128L * 1024L),
            contextLimit = 2048,
        )

        assertEquals(FitLevel.STREAMING, plan.fit)
        assertTrue(plan.canLoad)
        assertEquals(2048, plan.requestedContextSize)
        assertEquals(1024, plan.contextSize)
        assertEquals(KvPrecision.Q4_0, plan.kvPrecision)
        assertTrue(plan.warnings.any { it.contains("Context reduced") })
        assertTrue(plan.warnings.any { it.contains("KV cache is quantized") })
        assertTrue(plan.plannedRamBytes <= plan.safeBudgetBytes)
        assertTrue(plan.hotBytes + plan.anonymousBytes <= plan.safeBudgetBytes)
    }

    @Test
    fun lowRamDeviceGetsAnExtraReserveAndCappedThreads() {
        val normal = MemoryPlanner.systemReserve(device(totalMiB = 4096, availMiB = 2048, lowRam = false))
        val lowRam = MemoryPlanner.systemReserve(device(totalMiB = 4096, availMiB = 2048, lowRam = true))
        assertEquals(128L * mib, lowRam - normal)

        val plan = MemoryPlanner.plan(
            device(totalMiB = 4096, availMiB = 2048, lowRam = true, bigCores = 8),
            moe(fileMiB = 1500, kvPerTokenF16 = 128L * 1024L),
            contextLimit = 512,
        )
        assertTrue(plan.threads <= 3)
    }

    @Test
    fun unsupportedAbiIsBlocked() {
        val plan = MemoryPlanner.plan(device(abiSupported = false, availMiB = 6144), moe(fileMiB = 1024), contextLimit = 2048)
        assertEquals(FitLevel.BLOCKED, plan.fit)
        assertFalse(plan.canLoad)
        assertTrue(plan.reasons.any { it.contains("arm64-v8a") })
    }

    @Test
    fun quickEstimateIsConservativeAndMarkedAsPreview() {
        val plan = MemoryPlanner.quickEstimate(device(), 4096L * mib, 2048)
        assertFalse(plan.canLoad && plan.fit == FitLevel.SAFE && plan.fileBytes > plan.safeBudgetBytes)
        assertTrue(plan.warnings.any { it.contains("Preview only") })
        assertTrue(plan.warnings.any { it.contains("estimated from the file size") })
        assertTrue(plan.hotPercent == 1.0)
    }

    @Test
    fun kvCacheFallsBackToFileSizeWhenMetadataIsMissing() {
        val fromMeta = MemoryPlanner.estimateKvPerTokenF16(
            blockCount = 24,
            headCountKv = 2,
            keyLength = 128,
            valueLength = 128,
            embeddingLength = 896,
            headCount = 14,
            fileBytes = 491_000_000L,
        )
        assertEquals(24576L, fromMeta)

        val derivedHeadDim = MemoryPlanner.estimateKvPerTokenF16(
            blockCount = 24,
            headCountKv = 2,
            keyLength = 0,
            valueLength = 0,
            embeddingLength = 896,
            headCount = 14,
            fileBytes = 491_000_000L,
        )
        assertEquals(12288L, derivedHeadDim)

        val fallback = MemoryPlanner.estimateKvPerTokenF16(0, 0, 0, 0, 0, 0, 491_000_000L)
        assertTrue(fallback in 4096L..(256L * 1024L))
        assertEquals(4096L, MemoryPlanner.estimateKvPerTokenF16(0, 0, 0, 0, 0, 0, 0L))
    }
}

package com.tierrun.app.core

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import com.tierrun.app.model.DeviceProfile
import com.tierrun.app.model.StorageKind
import java.io.File

data class MemorySnapshot(
    val totalRamBytes: Long,
    val availRamBytes: Long,
    val thresholdBytes: Long,
    val lowMemory: Boolean,
)

/** Reads the device facts TierRun needs. Every value comes from a public Android API or a best-effort sysfs read. */
object DeviceProfiler {
    fun scan(context: Context): DeviceProfile {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        val runtime = Runtime.getRuntime()
        val cores = runtime.availableProcessors().coerceAtLeast(1)
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: Build.CPU_ABI
        val supported = Build.SUPPORTED_ABIS.any { it == "arm64-v8a" || it == "x86_64" }
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.takeIf { it.isNotBlank() && it != Build.UNKNOWN } ?: Build.HARDWARE
        } else {
            Build.HARDWARE
        }
        val storageDir = modelDirectory(context)
        storageDir.mkdirs()
        val stat = runCatching { StatFs(storageDir.absolutePath) }.getOrNull()
        val storageKind = storageKind(context, storageDir)
        return DeviceProfile(
            totalRamBytes = info.totalMem,
            availRamBytes = info.availMem,
            thresholdBytes = info.threshold,
            lowMemory = info.lowMemory,
            lowRamDevice = am.isLowRamDevice,
            memoryClassMb = am.memoryClass,
            largeMemoryClassMb = am.largeMemoryClass,
            javaMaxHeapBytes = runtime.maxMemory(),
            cpuCount = cores,
            bigCoreCount = detectBigCoreCount(cores),
            abi = abi,
            soc = soc,
            deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            androidRelease = Build.VERSION.RELEASE ?: "?",
            sdkInt = Build.VERSION.SDK_INT,
            storageFreeBytes = stat?.availableBytes ?: -1L,
            storageTotalBytes = stat?.totalBytes ?: -1L,
            storageKind = storageKind,
            storageBus = detectStorageBus(),
            nativeAbiSupported = supported,
            cpuFeatures = readCpuFeatures(),
        )
    }

    fun refreshMemory(context: Context, profile: DeviceProfile): DeviceProfile {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        val runtime = Runtime.getRuntime()
        return profile.copy(
            totalRamBytes = info.totalMem,
            availRamBytes = info.availMem,
            thresholdBytes = info.threshold,
            lowMemory = info.lowMemory,
            lowRamDevice = am.isLowRamDevice,
            memoryClassMb = am.memoryClass,
            largeMemoryClassMb = am.largeMemoryClass,
            javaMaxHeapBytes = runtime.maxMemory(),
        )
    }

    fun memorySnapshot(context: Context): MemorySnapshot {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return MemorySnapshot(info.totalMem, info.availMem, info.threshold, info.lowMemory)
    }

    /** App-specific external storage needs no permission and gives llama.cpp a real file path to mmap. */
    fun modelDirectory(context: Context): File {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        return File(base, "models")
    }

    private fun storageKind(context: Context, dir: File): StorageKind {
        return runCatching {
            val sm = context.getSystemService(Context.STORAGE_SERVICE) as StorageManager
            val volume = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // StorageVolume.getDirectory() exists only from Android 11 (API 30).
                sm.storageVolumes.firstOrNull { v ->
                    val d = v.directory
                    d != null && dir.absolutePath.startsWith(d.absolutePath)
                }
            } else {
                // App-specific external storage is on the primary volume on Android 9 and 10.
                sm.storageVolumes.firstOrNull { it.isPrimary }
            } ?: return StorageKind.INTERNAL_FLASH
            if (volume.isRemovable) StorageKind.REMOVABLE else StorageKind.INTERNAL_FLASH
        }.getOrDefault(StorageKind.UNKNOWN)
    }

    private fun detectBigCoreCount(cores: Int): Int {
        val freqs = (0 until cores).mapNotNull { cpu ->
            runCatching {
                File("/sys/devices/system/cpu/cpu$cpu/cpufreq/cpuinfo_max_freq").readText().trim().toLongOrNull()
            }.getOrNull()
        }.filter { it > 0L }
        if (freqs.size >= 2) {
            val max = freqs.max()
            val min = freqs.min()
            if (max > min) {
                val threshold = min + ((max - min) * 7L / 10L)
                return freqs.count { it >= threshold }.coerceAtLeast(1)
            }
        }
        return ((cores + 1) / 2).coerceAtLeast(1)
    }

    /** Best effort only. Android has no public API that names the storage bus. */
    private fun detectStorageBus(): String {
        val names = runCatching { File("/sys/block").list()?.toList() ?: emptyList() }.getOrDefault(emptyList())
        return when {
            names.any { it.startsWith("nvme") } -> "NVMe-class (sysfs guess)"
            names.any { it.startsWith("mmcblk") } -> "eMMC / SD-class (sysfs guess)"
            names.any { it.startsWith("sd") || it.startsWith("vd") } -> "UFS / SCSI-class (sysfs guess)"
            else -> "Not exposed by Android"
        }
    }

    private fun readCpuFeatures(): List<String> {
        val wanted = listOf(
            "asimd", "asimddp", "fp", "fp16", "sve", "sve2", "i8mm", "dotprod",
            "bf16", "sme", "sme2", "aes", "pmull", "crc32", "sha1", "sha2",
        )
        val text = runCatching {
            File("/proc/cpuinfo").inputStream().bufferedReader().use { reader ->
                val sb = StringBuilder()
                val buf = CharArray(8192)
                var total = 0
                while (total < 65536) {
                    val n = reader.read(buf)
                    if (n <= 0) break
                    sb.append(buf, 0, n)
                    total += n
                }
                sb.toString()
            }
        }.getOrDefault("")
        val present = HashSet<String>()
        for (line in text.lineSequence()) {
            if (line.startsWith("Features") || line.startsWith("flags")) {
                line.substringAfter(':').trim().split(Regex("\\s+")).forEach { present += it.lowercase() }
            }
        }
        return wanted.filter { it in present }
    }
}

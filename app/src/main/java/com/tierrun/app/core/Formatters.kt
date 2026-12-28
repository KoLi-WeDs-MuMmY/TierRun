package com.tierrun.app.core

import java.util.Locale

object Formatters {
    private const val KIB = 1024.0
    private const val MIB = KIB * 1024.0
    private const val GIB = MIB * 1024.0
    private const val TIB = GIB * 1024.0

    fun bytes(value: Long): String {
        if (value < 0) return "unknown"
        val v = value.toDouble()
        return when {
            v >= TIB -> String.format(Locale.US, "%.2f TB", v / TIB)
            v >= GIB -> String.format(Locale.US, "%.2f GB", v / GIB)
            v >= MIB -> String.format(Locale.US, "%.1f MB", v / MIB)
            v >= KIB -> String.format(Locale.US, "%.1f KB", v / KIB)
            else -> "$value B"
        }
    }

    fun perSecond(value: Long): String = bytes(value) + "/s"

    fun count(value: Long): String {
        return when {
            value >= 1_000_000 -> String.format(Locale.US, "%.1fM", value / 1_000_000.0)
            value >= 1_000 -> String.format(Locale.US, "%.1fK", value / 1_000.0)
            else -> value.toString()
        }
    }

    fun duration(seconds: Long): String {
        if (seconds < 0) return "?"
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return when {
            h > 0 -> String.format(Locale.US, "%dh %02dm", h, m)
            m > 0 -> String.format(Locale.US, "%dm %02ds", m, s)
            else -> "${s}s"
        }
    }

    fun percent(ratio: Double): String = String.format(Locale.US, "%.0f%%", ratio * 100.0)

    fun speed(tokensPerSecond: Double): String = String.format(Locale.US, "%.1f tok/s", tokensPerSecond)

    fun speedShort(bytesPerSecond: Long): String = bytes(bytesPerSecond) + "/s"
}

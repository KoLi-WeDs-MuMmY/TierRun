package com.tierrun.app.core

import android.app.ActivityManager
import android.content.Context

/**
 * Best-effort helper that asks Android to kill background processes of other apps before a model
 * load. Recent Android versions limit this call, so the result is a count of accepted requests,
 * not a promise that RAM was freed.
 */
object AppTrimmer {
    fun trimOtherApps(context: Context): Int {
        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val running = am.runningAppProcesses ?: return 0
            val others = running
                .map { it.processName.substringBefore(':') }
                .filter { it.isNotBlank() && it != context.packageName && it.contains('.') }
                .distinct()
            var count = 0
            for (pkg in others) {
                runCatching { am.killBackgroundProcesses(pkg) }.onSuccess { count++ }
            }
            count
        }.getOrDefault(0)
    }
}

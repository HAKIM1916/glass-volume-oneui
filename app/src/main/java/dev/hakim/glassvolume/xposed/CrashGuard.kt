package dev.hakim.glassvolume.xposed

import dev.hakim.glassvolume.BuildConfig
import java.io.File

/**
 * Temp-root friendly Crash Guard.
 *
 * Tracks rapid SystemUI hook faults in device-encrypted storage so that if
 * 3 crashes occur within 60 seconds for the same module version, the module
 * gracefully falls back to Samsung's stock volume panel without risking a
 * SystemUI crash loop. Crashes from older version codes are ignored so an
 * upgrade immediately re-enables the fixed version.
 */
object CrashGuard {
    const val CRASH_FILE_PATH =
        "/data/user_de/0/com.android.systemui/files/glass_volume_crashes"
    private const val MAX_CRASHES = 3
    private const val WINDOW_MS = 60_000L

    fun isTripped(): Boolean {
        return readRecentTimestamps().size >= MAX_CRASHES
    }

    fun getCrashCount(): Int {
        return readRecentTimestamps().size
    }

    fun recordCrash() {
        runCatching {
            val file = File(CRASH_FILE_PATH)
            file.parentFile?.mkdirs()
            val now = System.currentTimeMillis()
            val recent = readRecentTimestamps().toMutableList()
            recent.add(now)
            file.writeText(recent.joinToString("\n") { "$it|${BuildConfig.VERSION_CODE}" })
        }
    }

    fun reset() {
        runCatching {
            val file = File(CRASH_FILE_PATH)
            if (file.exists()) file.delete()
        }
    }

    private fun readRecentTimestamps(): List<Long> {
        return runCatching {
            val file = File(CRASH_FILE_PATH)
            if (!file.exists()) return emptyList()
            val now = System.currentTimeMillis()
            val currentVersion = BuildConfig.VERSION_CODE.toString()
            file.readLines()
                .mapNotNull { line ->
                    val parts = line.trim().split("|")
                    // Ignore legacy entries without versionCode or entries from other versions.
                    if (parts.size != 2 || parts[1] != currentVersion) return@mapNotNull null
                    parts[0].toLongOrNull()
                }
                .filter { now - it in 0..WINDOW_MS }
        }.getOrDefault(emptyList())
    }
}

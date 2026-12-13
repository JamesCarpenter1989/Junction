package com.james.junction

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Builds a plain-text report after the emulator stopped unexpectedly, so it can be pasted to Claude. */
object CrashReport {
    fun file(c: Context) = File(c.filesDir, "last_crash.txt")

    /** False when Android says the app was closed normally (e.g. swiped away); true if it crashed or we can't tell. */
    fun wasCrash(c: Context): Boolean {
        if (Build.VERSION.SDK_INT < 30) return true
        val info = runCatching {
            c.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(c.packageName, 0, 1).firstOrNull()
        }.getOrNull() ?: return true
        return info.reason in setOf(
            ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE,
            ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
        )
    }

    fun collect(c: Context, core: String, live: Boolean = false): String {
        val sb = StringBuilder()
        sb.appendLine(if (live) "Junction log (game running)" else "Junction crash report")
        sb.appendLine("Build: ${runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName }.getOrNull()} (${BuildConfigCompat.versionCode(c)})")
        sb.appendLine("Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        sb.appendLine("Emulator: $core · scale ${Prefs.swanScale} · pgxp ${Prefs.pgxp} · software ${Prefs.swanSoftware}")
        sb.appendLine("BIOS: ${Store.biosLabel(c)}")
        sb.appendLine()
        if (!live) runCatching { exitInfo(c, sb) }.onFailure { sb.appendLine("Exit info unavailable: ${it.message}") }
        sb.appendLine()
        sb.appendLine("--- log ---")
        runCatching { if (live) liveLog(sb) else logcat(sb) }.onFailure { sb.appendLine("Log unavailable: ${it.message}") }
        val text = sb.toString().take(60000)
        runCatching { file(c).writeText(text) }
        return text
    }

    private fun exitInfo(c: Context, sb: StringBuilder) {
        if (Build.VERSION.SDK_INT < 30) return
        val am = c.getSystemService(ActivityManager::class.java)
        val info = am.getHistoricalProcessExitReasons(c.packageName, 0, 1).firstOrNull() ?: return
        val reason = when (info.reason) {
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
            ApplicationExitInfo.REASON_CRASH -> "app crash"
            ApplicationExitInfo.REASON_ANR -> "not responding"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "low memory"
            ApplicationExitInfo.REASON_SIGNALED -> "signal ${info.status}"
            ApplicationExitInfo.REASON_EXIT_SELF -> "exited"
            else -> "reason ${info.reason}"
        }
        val time = SimpleDateFormat("d MMM HH:mm:ss", Locale.UK).format(Date(info.timestamp))
        sb.appendLine("Exit: $reason at $time · ${info.description ?: ""}")
        val trace = runCatching { info.traceInputStream?.use { it.readBytes() } }.getOrNull() ?: return
        // Native traces are binary on newer Android: keep the readable parts (library and function names).
        val strings = Regex("[\\x20-\\x7E]{6,}").findAll(String(trace, Charsets.ISO_8859_1))
            .map { it.value }
            .filter { it.contains(".so") || it.contains("Abort") || it.contains("abort") || it.contains("signal") || it.contains("SIG") || it.contains("fault") || it.contains("::") }
            .distinct().take(80).toList()
        sb.appendLine("--- trace ---")
        strings.forEach { sb.appendLine(it) }
    }

    /** This session only, emulator lines and errors, kept short so it pastes whole. */
    private fun liveLog(sb: StringBuilder) {
        val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "time", "--pid=${android.os.Process.myPid()}", "-t", "3000"))
        val lines = p.inputStream.bufferedReader().readLines()
        p.destroy()
        val keep = lines.filter { l ->
            (l.contains("Libretro Core") || l.contains("libretrodroid") || l.contains(" E/") || l.contains(" W/Libretro")) &&
                !l.contains("GL Extensions") && !l.contains("ImeTracker")
        }
        val first = keep.take(40)
        val last = keep.drop(40).takeLast(60)
        (first + (if (keep.size > 100) listOf("…") else emptyList()) + last).forEach { sb.appendLine(it.take(220)) }
    }

    private fun logcat(sb: StringBuilder) {
        val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "time", "-t", "1500"))
        val lines = p.inputStream.bufferedReader().readLines()
        p.destroy()
        val crash = lines.filter { it.contains(" F/") }.map { it.take(300) }
        if (crash.isNotEmpty()) {
            sb.appendLine("--- crash lines ---")
            crash.takeLast(90).forEach { sb.appendLine(it) }
            sb.appendLine("--- recent ---")
        }
        val keep = lines.filter { l -> !l.contains(" F/") && run {
            val lower = l.lowercase()
            lower.contains("libretro") || lower.contains("swan") || lower.contains("pcsx") ||
                lower.contains("junction") || lower.contains("bios") || lower.contains(" e/") ||
                lower.contains("crash")
        } }
        keep.takeLast(120).forEach { sb.appendLine(it.take(300)) }
    }
}

private object BuildConfigCompat {
    fun versionCode(c: Context): Long = runCatching {
        val pi = c.packageManager.getPackageInfo(c.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
    }.getOrDefault(0)
}

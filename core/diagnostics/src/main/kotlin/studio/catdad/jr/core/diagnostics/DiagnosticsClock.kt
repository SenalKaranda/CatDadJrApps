package studio.catdad.jr.core.diagnostics

import android.content.Context
import android.os.SystemClock
import android.provider.Settings

/**
 * The clocks of the log and the crash-loop detector. Injectable, so tests can change the time, set the wall clock back
 * or "reboot" ([CrashLoopDetector] measures a crash's age on the elapsed clock within one boot, on the wall clock across
 * boots).
 */
interface DiagnosticsClock {

    /** The wall clock (`System.currentTimeMillis()`): the time of a log entry. Anyone with Settings can change it. */
    fun wallMillis(): Long

    /** Milliseconds since boot, deep sleep included (`SystemClock.elapsedRealtime()`). Nobody can set it. */
    fun elapsedMillis(): Long

    /** `Settings.Global.BOOT_COUNT` (readable without a permission), or [UNKNOWN_BOOT] when there is none. */
    fun bootCount(): Int

    companion object {
        /** No boot count: the device does not report one, or it was not a count. */
        const val UNKNOWN_BOOT: Int = -1

        /**
         * The device's clocks. The boot count is read once, here: it cannot change while the process runs, and the
         * crash handler must not make a binder call while the app crashes.
         */
        fun system(context: Context): DiagnosticsClock = SystemDiagnosticsClock(readBootCount(context))
    }
}

private class SystemDiagnosticsClock(private val boot: Int) : DiagnosticsClock {
    override fun wallMillis(): Long = System.currentTimeMillis()

    override fun elapsedMillis(): Long = SystemClock.elapsedRealtime()

    override fun bootCount(): Int = boot
}

private fun readBootCount(context: Context): Int = try {
    Settings.Global.getInt(context.applicationContext.contentResolver, Settings.Global.BOOT_COUNT)
        .takeIf { it >= 0 } ?: DiagnosticsClock.UNKNOWN_BOOT
} catch (e: Settings.SettingNotFoundException) {
    DiagnosticsClock.UNKNOWN_BOOT
} catch (e: SecurityException) {
    DiagnosticsClock.UNKNOWN_BOOT // not expected: Settings.Global is readable by apps
}

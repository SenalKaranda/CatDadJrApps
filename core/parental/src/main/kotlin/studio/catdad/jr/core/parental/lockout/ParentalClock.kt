package studio.catdad.jr.core.parental.lockout

import android.content.ContentResolver
import android.content.Context
import android.os.SystemClock
import android.provider.Settings

/**
 * The three clocks of the lockout (00-shared-platform §6.4). Injectable, so tests can change the time, set the wall
 * clock back or "reboot".
 */
interface ParentalClock {

    /** Milliseconds since boot, deep sleep included (`SystemClock.elapsedRealtime()`). Nobody can set it. */
    fun elapsedRealtime(): Long

    /** The wall clock (`System.currentTimeMillis()`). Anyone with access to Settings can change it. */
    fun wallTime(): Long

    /**
     * `Settings.Global.BOOT_COUNT` (readable without a permission), or null when the device does not report it. Never
     * negative: the lockout code drops a negative value anyway ([validBootCount]).
     */
    fun bootCount(): Int?

    companion object {
        /** The device's clocks. */
        fun system(context: Context): ParentalClock = SystemParentalClock(context.applicationContext.contentResolver)
    }
}

/**
 * [raw] when it can be a boot count, else null ("unknown": the elapsed clock decides, [LockoutTime]). A device counts
 * boots from 1, but anyone with adb can write any number into `Settings.Global`; a negative one never reaches
 * `parental.pb`, whose reader takes it for damage (WP-C02 review H1: once that erased the PIN; now it locks out).
 */
internal fun validBootCount(raw: Int?): Int? = raw?.takeIf { it >= 0 }

private class SystemParentalClock(private val resolver: ContentResolver) : ParentalClock {

    override fun elapsedRealtime(): Long = SystemClock.elapsedRealtime()

    override fun wallTime(): Long = System.currentTimeMillis()

    override fun bootCount(): Int? = try {
        validBootCount(Settings.Global.getInt(resolver, Settings.Global.BOOT_COUNT))
    } catch (e: Settings.SettingNotFoundException) {
        null
    } catch (e: SecurityException) {
        null // not expected (Settings.Global is readable by apps); null falls back to the elapsed clock
    }
}

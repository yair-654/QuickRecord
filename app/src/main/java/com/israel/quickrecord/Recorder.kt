package com.israel.quickrecord

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.app.KeyguardManager
import android.os.BatteryManager

/** Start, stop and checks, used by the tile, the button, the app and the notification. */
object Recorder {

    const val SOURCE_TILE = "tile"
    const val SOURCE_BUTTON = "button"
    const val SOURCE_APP = "app"
    const val SOURCE_NOTIFICATION = "notification"
    const val SOURCE_POWER = "power"

    fun hasCamera(context: Context) =
        context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    fun hasMic(context: Context) =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Why a recording can't start now, in plain words; null when it can. */
    fun precheck(context: Context): String? {
        val cam = hasCamera(context)
        val mic = hasMic(context) && Prefs.sound
        if (!cam && !mic) {
            return if (!hasCamera(context) && !hasMic(context))
                english(R.string.pre_no_permission)
            else english(R.string.pre_nothing)
        }
        if (!battery(context).start) {
            return english(R.string.pre_battery, batteryPercent(context), Prefs.batteryStopPercent)
        }
        val free = Sizes.freeBytes()
        val minFree = Prefs.minFreeMb * 1_000_000L
        if (free in 0 until minFree) {
            return english(R.string.pre_storage, Sizes.bytes(free), Sizes.bytes(minFree))
        }
        return null
    }

    fun batteryPercent(context: Context): Int =
        context.getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 0

    fun battery(context: Context): BatteryRule.Decision = BatteryRule.decide(
        batteryPercent(context),
        context.getSystemService(BatteryManager::class.java)?.isCharging == true,
        Prefs.batteryStopPercent, Prefs.startOnLowBattery,
    )

    /** From a place that may be in the background but is allowed to open a screen (button, tile path). */
    fun toggle(context: Context, source: String) {
        when (RecorderState.statusNow) {
            RecStatus.IDLE -> startViaScreen(context, source)
            RecStatus.RECORDING, RecStatus.PAUSED ->
                if (stopNeedsUnlock(context)) openRecordWindow(context, source) // asks to unlock, then stops
                else stop(context, source)
            else -> {} // starting or closing the file: ignore the extra press
        }
    }

    /** "Unlock to stop" is on and the phone is locked right now. */
    fun stopNeedsUnlock(context: Context): Boolean =
        Prefs.unlockToStop && context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true

    /**
     * Opens the invisible lock-screen window, which starts the recording.
     * Android only gives camera access to an app that is on screen at the
     * moment the recording begins.
     */
    fun startViaScreen(context: Context, source: String) {
        val problem = precheck(context)
        if (problem != null) {
            ErrorLog.problem(problem)
            Haptics.failed(context)
            return
        }
        openRecordWindow(context, source)
    }

    private fun openRecordWindow(context: Context, source: String) {
        try {
            context.startActivity(
                Intent(context, RecordActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    .putExtra(RecordService.EXTRA_SOURCE, source)
            )
        } catch (e: Exception) {
            ErrorLog.problem(english(R.string.log_window_failed, e.message), e)
            Haptics.failed(context)
        }
    }

    /**
     * From a window of the app that is on screen right now. Checks first: the
     * service must not be started if it would only stop again, because Android
     * ends an app that does that. Returns true if the recording was started.
     */
    fun startFromWindow(context: Context, source: String): Boolean {
        val problem = precheck(context)
        if (problem != null) {
            ErrorLog.problem(problem)
            Haptics.failed(context)
            return false
        }
        return try {
            RecordService.start(context, source)
            true
        } catch (e: Exception) {
            ErrorLog.problem(english(R.string.log_start_failed, e.message), e)
            Haptics.failed(context)
            false
        }
    }

    fun stop(context: Context, source: String) =
        RecordService.send(context, RecordService.ACTION_STOP, source)
}

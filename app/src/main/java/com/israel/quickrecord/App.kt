package com.israel.quickrecord

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import java.util.concurrent.Executors

class App : Application() {

    override fun onCreate() {
        super.onCreate()
        instance = this
        processStartWallMs = System.currentTimeMillis() -
            (SystemClock.uptimeMillis() - Process.getStartUptimeMillis())
        Prefs.init(this)
        AppState.init(this)
        ErrorLog.init(this)
        createChannels()

        // A recording that was cut off by a crash or a forced stop leaves its
        // last piece "pending" (hidden). Finish those off in the background.
        recover(triesLeft = 20)
    }

    /** Right after the phone starts, its storage isn't ready yet: then try again a little later. */
    private fun recover(triesLeft: Int) {
        background.execute {
            if (Library.storageReady(this)) {
                try {
                    Library.recoverInterrupted(this)
                    Library.autoDelete(this)
                } catch (e: Exception) {
                    ErrorLog.problem(english(R.string.log_recovery_failed, e.message), e)
                }
            } else if (triesLeft > 0) {
                Handler(Looper.getMainLooper()).postDelayed({ recover(triesLeft - 1) }, 30_000)
            } else {
                ErrorLog.problem(english(R.string.log_no_storage))
            }
        }
    }

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_RECORDING,
            getString(R.string.notif_channel_recording),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_recording_desc)
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        nm.createNotificationChannel(channel)
        // 2.0.2 test builds had a "start" channel; it's no longer used.
        try { nm.deleteNotificationChannel("start") } catch (_: Exception) {}
    }

    companion object {
        lateinit var instance: App
            private set

        /** Roughly when this process started, to tell old pending files from new ones. */
        var processStartWallMs = 0L
            private set

        const val CHANNEL_RECORDING = "recording"

        /** One shared thread for slow work started from the screens. */
        val background = Executors.newSingleThreadExecutor()
    }
}

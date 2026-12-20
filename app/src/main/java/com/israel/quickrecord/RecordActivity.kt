package com.israel.quickrecord

import android.app.Activity
import android.app.KeyguardManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager

/**
 * An invisible window that appears for a moment over the lock screen (or
 * over whatever app is open). Android only lets an app start using the
 * camera while one of its windows is on screen, so the tile and the button
 * open this, it starts the recording, and it closes again. The phone stays
 * locked the whole time.
 */
class RecordActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val source = intent?.getStringExtra(RecordService.EXTRA_SOURCE) ?: Recorder.SOURCE_TILE
        if (source == Recorder.SOURCE_POWER) ErrorLog.notice(english(R.string.log_double_press))
        val canStop = source == Recorder.SOURCE_POWER || source == Recorder.SOURCE_BUTTON

        when (RecorderState.statusNow) {
            RecStatus.IDLE -> if (!Recorder.startFromWindow(this, source)) {
                finish()
                return
            }
            RecStatus.RECORDING, RecStatus.PAUSED -> if (canStop) {
                // A second double-press (or the volume gesture) stops.
                if (Recorder.stopNeedsUnlock(this)) {
                    stopAfterUnlock = source // asked in onWindowFocusChanged, once this window is on screen
                } else {
                    Recorder.stop(this, source)
                    finish()
                }
                return
            }
            else -> if (canStop) { // still starting or closing the file: ignore
                finish()
                return
            }
        }
        // Stay just long enough for Android to see the app on screen when the
        // recording service starts using the camera.
        main.postDelayed({ if (!isFinishing) finish() }, LINGER_MS)
    }

    // ---- "Unlock to stop" ----

    private val main = Handler(Looper.getMainLooper())
    private var stopAfterUnlock: String? = null
    private var unlockTries = 0

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Not earlier: while this window is still moving in front of the lock
        // screen, Android shows the PIN screen and takes it away again.
        if (hasFocus && stopAfterUnlock != null && unlockTries == 0) {
            main.postDelayed({ askToUnlock() }, SETTLE_MS)
            main.postDelayed({ finish() }, UNLOCK_WAIT_MS) // never stay in front of the lock screen for long
        }
    }

    private fun askToUnlock() {
        val source = stopAfterUnlock ?: return
        if (isFinishing) return
        val km = getSystemService(KeyguardManager::class.java)
        if (km == null) {
            finish()
            return
        }
        unlockTries++
        val askedAt = SystemClock.uptimeMillis()
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() {
                if (RecorderState.isActive) Recorder.stop(this@RecordActivity, source)
                finish()
            }

            override fun onDismissCancelled() = notUnlocked()
            override fun onDismissError() = notUnlocked()

            private fun notUnlocked() {
                // Nobody presses Back this fast: Android took the PIN screen away itself.
                val byItself = SystemClock.uptimeMillis() - askedAt < SETTLE_MS * 2
                if (byItself && unlockTries < 3) main.postDelayed({ askToUnlock() }, SETTLE_MS) else finish()
            }
        })
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private companion object {
        const val LINGER_MS = 600L
        const val SETTLE_MS = 500L
        const val UNLOCK_WAIT_MS = 45_000L
    }
}

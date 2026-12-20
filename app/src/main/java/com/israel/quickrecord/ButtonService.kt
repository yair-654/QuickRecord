package com.israel.quickrecord

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** What the button screen shows: is the shortcut on, and what was just pressed. */
object ButtonState {
    var connected by mutableStateOf(false)
        internal set
    /** While the test screen is open, a gesture is only reported, not acted on. */
    var testMode by mutableStateOf(false)
    var testPresses by mutableIntStateOf(0)
        internal set
    var testDetections by mutableIntStateOf(0)
        internal set
    var lastPress by mutableStateOf("")
        internal set

    fun resetTest() {
        testPresses = 0
        testDetections = 0
        lastPress = ""
    }

    fun isEnabledInSettings(context: Context): Boolean {
        val list = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = ComponentName(context, ButtonService::class.java)
        return list.split(':').any { ComponentName.unflattenFromString(it) == me }
    }
}

/**
 * The volume button shortcut.
 *
 * Screen on (including the lock screen): Android shows this accessibility
 * service every volume key press. It never blocks a press, so the volume
 * still changes as usual; when the gesture is recognised, the volume is put
 * back to where it was before the gesture began.
 *
 * Screen off: not here. Android hides volume presses from apps on a dark
 * screen; double-press power (WalletService) starts recording then.
 */
class ButtonService : AccessibilityService() {

    companion object {
        const val UP = 1
        const val DOWN = -1
    }

    private lateinit var detector: Gesture
    private var receiverRegistered = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // The button test only runs while its screen is in front: never with the screen off.
            if (intent.action == Intent.ACTION_SCREEN_OFF) ButtonState.testMode = false
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        detector = Gesture(this) { onGesture() }
        ButtonState.connected = true
        if (!receiverRegistered) {
            val f = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            registerReceiver(screenReceiver, f, Context.RECEIVER_EXPORTED)
            receiverRegistered = true
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val dir = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> UP
            KeyEvent.KEYCODE_VOLUME_DOWN -> DOWN
            else -> return false
        }
        if (!isScreenOn()) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            detector.press(dir)
        }
        return false // never swallow the press: volume keeps working normally
    }

    override fun onUnbind(intent: Intent?): Boolean {
        shutdown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    private fun shutdown() {
        ButtonState.connected = false
        if (receiverRegistered) {
            try { unregisterReceiver(screenReceiver) } catch (_: Exception) {}
            receiverRegistered = false
        }
    }

    private fun isScreenOn() = getSystemService(PowerManager::class.java)?.isInteractive != false

    private fun onGesture() {
        if (ButtonState.testMode) {
            ButtonState.testDetections++
            Haptics.tick(this)
            return
        }
        Recorder.toggle(this, Recorder.SOURCE_BUTTON)
    }
}

/**
 * Feeds volume presses to [GestureDetector], and puts the volume back to
 * where it was once the gesture is recognised.
 */
class Gesture(private val context: Context, private val onTrigger: () -> Unit) {

    private companion object {
        val STREAMS = intArrayOf(
            AudioManager.STREAM_MUSIC, AudioManager.STREAM_RING, AudioManager.STREAM_NOTIFICATION,
            AudioManager.STREAM_VOICE_CALL, AudioManager.STREAM_ALARM, AudioManager.STREAM_ACCESSIBILITY,
        )
    }

    private val main = Handler(Looper.getMainLooper())
    private val detector = GestureDetector(onFirstPress = { saveVolumes() })
    private var savedVolumes: IntArray? = null
    private var savedRinger = -1

    fun press(dir: Int) {
        if (ButtonState.testMode) {
            ButtonState.testPresses++
            ButtonState.lastPress = if (dir > 0) tr(R.string.volume_up) else tr(R.string.volume_down)
        }
        val gesture = Prefs.gesture
        when (detector.press(dir, SystemClock.uptimeMillis(), gesture)) {
            GestureDetector.Result.TRIGGERED -> {
                main.postDelayed({ restoreVolumes() }, 350)
                if (ButtonState.testMode && gesture == "confirm") ButtonState.lastPress = tr(R.string.confirmed)
                onTrigger()
            }
            GestureDetector.Result.ARMED -> {
                Haptics.armed(context)
                if (ButtonState.testMode) ButtonState.lastPress = tr(R.string.armed)
            }
            GestureDetector.Result.NONE -> {}
        }
    }

    private fun saveVolumes() {
        val am = context.getSystemService(AudioManager::class.java) ?: return
        savedVolumes = IntArray(STREAMS.size) { i -> try { am.getStreamVolume(STREAMS[i]) } catch (_: Exception) { -1 } }
        savedRinger = try { am.ringerMode } catch (_: Exception) { -1 }
    }

    /** Puts every volume back to where it was before the gesture. */
    private fun restoreVolumes() {
        val saved = savedVolumes ?: return
        savedVolumes = null
        val am = context.getSystemService(AudioManager::class.java) ?: return
        for (i in STREAMS.indices) {
            if (saved[i] < 0) continue
            try {
                if (am.getStreamVolume(STREAMS[i]) != saved[i]) am.setStreamVolume(STREAMS[i], saved[i], 0)
            } catch (_: Exception) {
            }
        }
        try {
            if (savedRinger >= 0 && am.ringerMode != savedRinger) am.ringerMode = savedRinger
        } catch (_: Exception) {
        }
    }
}

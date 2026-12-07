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
        @Volatile private var instance: ButtonService? = null

        const val UP = 1
        const val DOWN = -1
    }

    private val main = Handler(Looper.getMainLooper())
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
        instance = this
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
        if (instance === this) instance = null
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
 * Recognises the chosen gesture from a stream of volume presses.
 * Presses belong together when each comes within [GAP_MS] of the last.
 */
class Gesture(private val context: Context, private val onTrigger: () -> Unit) {

    private companion object {
        const val GAP_MS = 600L
        const val BOTH_GAP_MS = 400L
        const val COOLDOWN_MS = 1500L
        /** "Double tap, then confirm": the confirm press must come after the buzz… */
        const val CONFIRM_MIN_MS = 250L
        /** …and before this, or the double tap is forgotten. */
        const val CONFIRM_MAX_MS = 2000L
        val STREAMS = intArrayOf(
            AudioManager.STREAM_MUSIC, AudioManager.STREAM_RING, AudioManager.STREAM_NOTIFICATION,
            AudioManager.STREAM_VOICE_CALL, AudioManager.STREAM_ALARM, AudioManager.STREAM_ACCESSIBILITY,
        )
    }

    private val main = Handler(Looper.getMainLooper())
    private val presses = ArrayDeque<Pair<Int, Long>>()
    private var cooldownUntil = 0L
    private var savedVolumes: IntArray? = null
    private var savedRinger = -1
    /** Double tap + confirm: the button of the double tap, while waiting for the confirm press. */
    private var armedDir = 0
    private var armedAt = 0L

    fun press(dir: Int) {
        val now = SystemClock.uptimeMillis()
        if (ButtonState.testMode) {
            ButtonState.testPresses++
            ButtonState.lastPress = if (dir > 0) "Volume Up" else "Volume Down"
        }
        if (now < cooldownUntil) return
        if (Prefs.gesture == "confirm") {
            confirmPress(dir, now)
            return
        }
        armedDir = 0
        if (presses.isNotEmpty() && now - presses.last().second > GAP_MS) presses.clear()
        if (presses.isEmpty()) saveVolumes()
        presses.addLast(dir to now)
        while (presses.size > 4) presses.removeFirst()

        if (matches(Prefs.gesture)) {
            presses.clear()
            cooldownUntil = now + COOLDOWN_MS
            main.postDelayed({ restoreVolumes() }, 350)
            onTrigger()
        }
    }

    /**
     * Double tap, then confirm: two quick presses of one button arm it (one
     * short buzz), then one more press of the same button, after the buzz and
     * within 2 seconds, triggers. Anything else forgets the double tap.
     */
    private fun confirmPress(dir: Int, now: Long) {
        if (armedDir != 0) {
            val waited = now - armedAt
            if (dir == armedDir && waited in CONFIRM_MIN_MS..CONFIRM_MAX_MS) {
                armedDir = 0
                presses.clear()
                cooldownUntil = now + COOLDOWN_MS
                main.postDelayed({ restoreVolumes() }, 350)
                if (ButtonState.testMode) ButtonState.lastPress = "Confirmed"
                onTrigger()
                return
            }
            // Wrong button, too quick or too late: start over with this press.
            armedDir = 0
            presses.clear()
        }
        if (presses.isNotEmpty() && now - presses.last().second > GAP_MS) presses.clear()
        if (presses.isEmpty()) saveVolumes()
        presses.addLast(dir to now)
        while (presses.size > 4) presses.removeFirst()
        if (presses.size >= 2 && presses.takeLast(2).all { it.first == dir }) {
            presses.clear()
            armedDir = dir
            armedAt = now
            Haptics.armed(context)
            if (ButtonState.testMode) ButtonState.lastPress = "Double tap noticed: press once more to confirm"
        }
    }

    private fun matches(g: String): Boolean {
        fun last(n: Int, dir: Int) = presses.size >= n && presses.takeLast(n).all { it.first == dir }
        return when (g) {
            "down2" -> last(2, ButtonService.DOWN)
            "up2" -> last(2, ButtonService.UP)
            "up3" -> last(3, ButtonService.UP)
            "either3" -> last(3, ButtonService.UP) || last(3, ButtonService.DOWN)
            "alt3" -> presses.size >= 3 && presses.takeLast(3).let { (a, b, c) ->
                a.first != b.first && b.first != c.first
            }
            "both" -> presses.size >= 2 && presses.takeLast(2).let { (a, b) ->
                a.first != b.first && b.second - a.second <= BOTH_GAP_MS
            }
            else -> last(3, ButtonService.DOWN)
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

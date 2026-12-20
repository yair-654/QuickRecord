package com.israel.quickrecord

import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import java.util.Locale

/** A text in the app's language. Used everywhere, screens included: Android restarts them when the language changes. */
fun tr(@StringRes id: Int, vararg args: Any?): String =
    if (args.isEmpty()) App.instance.getString(id) else App.instance.getString(id, *args)

/** A text for the log, which is in English whatever the app's language is, so anyone can help with it. */
fun english(@StringRes id: Int, vararg args: Any?): String = Msg(id, *args).english()

/** "1 recording", "3 recordings". */
fun trCount(@PluralsRes id: Int, n: Int): String = App.instance.resources.getQuantityString(id, n, n)

/**
 * A text that is needed twice: in the app's language for the user, and in
 * English for evidence records and exports, which must read the same for
 * everyone whatever the phone's language is.
 */
class Msg private constructor(private val raw: String?, private val id: Int, private val args: List<Any?>) {
    constructor(@StringRes id: Int, vararg args: Any?) : this(null, id, args.toList())

    fun local(): String = raw ?: tr(id, *args.map { if (it is Msg) it.local() else it }.toTypedArray())

    fun english(): String = raw ?: args.map {
        // Sizes may carry the invisible marks that Hebrew needs: not in a record.
        if (it is Msg) it.english() else if (it is String) it.replace(Regex("[\u2066\u2069]"), "") else it
    }.toTypedArray().let {
        if (it.isEmpty()) english.getString(id) else english.getString(id, *it)
    }

    companion object {
        fun englishCount(@PluralsRes id: Int, n: Int): String = english.getQuantityString(id, n, n)

        /** A name or other text that is the same in every language. */
        fun raw(text: String) = Msg(text, 0, emptyList())

        private val english: Resources by lazy {
            val c = Configuration(App.instance.resources.configuration).apply { setLocale(Locale.ENGLISH) }
            App.instance.createConfigurationContext(c).resources
        }

        /** Texts that end up in evidence records and are shown again in the app. */
        private val STORED = intArrayOf(
            R.string.why_tile, R.string.why_volume, R.string.why_power, R.string.why_notification, R.string.why_app,
            R.string.why_stopped, R.string.why_android, R.string.why_max_size, R.string.why_max_time, R.string.why_recorder_error,
            R.string.why_storage, R.string.why_battery, R.string.why_auto_stop, R.string.why_no_sound_alone,
            R.string.why_interrupted, R.string.why_failed, R.string.why_camera_stopped,
            R.string.cam_no_start, R.string.cam_none, R.string.cam_no_setting, R.string.cam_in_use, R.string.cam_taken,
            R.string.cam_off, R.string.cam_error, R.string.cam_not_allowed, R.string.cam_not_opened, R.string.cam_tried_all,
            R.string.mode_both, R.string.mode_video, R.string.mode_sound, R.string.facing_front, R.string.facing_back,
            R.string.status_complete, R.string.status_interrupted, R.string.status_failed, R.string.status_recording,
        )
        private val placeholder = Regex("%\\d+\\$\\w")

        private val patterns: List<Pair<Int, Regex>> by lazy {
            STORED.map { id ->
                val parts = english.getString(id).split(placeholder).map { Regex.escape(it.replace("%%", "%")) }
                id to Regex(parts.joinToString("(.+?)"), RegexOption.DOT_MATCHES_ALL)
            }
        }

        /** An English text from an evidence record, in the app's language if it's one of ours. */
        fun fromRecord(text: String): String {
            for ((id, pattern) in patterns) {
                val m = pattern.matchEntire(text) ?: continue
                return tr(id, *m.groupValues.drop(1).map { fromRecord(it) }.toTypedArray())
            }
            return text
        }
    }
}

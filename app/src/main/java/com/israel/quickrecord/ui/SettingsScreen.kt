package com.israel.quickrecord.ui

import android.Manifest
import android.app.LocaleManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.LocaleList
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.israel.quickrecord.english
import com.israel.quickrecord.trCount
import com.israel.quickrecord.tr
import com.israel.quickrecord.AppState
import com.israel.quickrecord.BatteryRule
import com.israel.quickrecord.ButtonState
import com.israel.quickrecord.ErrorLog
import com.israel.quickrecord.Library
import com.israel.quickrecord.Prefs
import com.israel.quickrecord.R
import com.israel.quickrecord.Sizes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Where "Report a problem" goes. */
private const val ISSUES_URL = "https://github.com/yair-654/quickrecord/issues"

/** GitHub sends this address on to the newest release. */
private const val LATEST_RELEASE_URL = "https://github.com/yair-654/quickrecord/releases/latest"

/** Which choice dialog is open. */
private enum class Pick { CAMERA, RES, FPS, QUALITY, CODEC, PIECE, AUTOSTOP, MINFREE, BATTERY, OLD, LANGUAGE }

@Composable
fun SettingsScreen(pad: PaddingValues, openButton: () -> Unit, openLog: () -> Unit, openPower: () -> Unit) {
    val ctx = LocalContext.current
    Prefs.version // redraw on every change
    var pick by remember { mutableStateOf<Pick?>(null) }
    var editFolder by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    var confirmOld by remember { mutableStateOf<Int?>(null) }
    val locPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}

    Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Gap(24)
        Text(tr(R.string.tab_settings), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(horizontal = 8.dp))

        SectionTitle(tr(R.string.sec_shortcuts))
        Panel {
            NavRow(
                R.drawable.ic_lock, tr(R.string.double_press),
                if (PowerSetup.walletIsQuickRecord(ctx)) tr(R.string.power_on) else tr(R.string.power_off),
                onClick = openPower,
            )
            val on = ButtonState.connected || ButtonState.isEnabledInSettings(ctx)
            NavRow(
                R.drawable.ic_volume, tr(R.string.vb_optional),
                if (on) tr(R.string.vb_state_on, gestureLabel(Prefs.gesture)) else tr(R.string.vb_state_off),
                onClick = openButton,
            )
        }

        SectionTitle(tr(R.string.d_video))
        Panel {
            NavRow(R.drawable.ic_flip, tr(R.string.camera), if (Prefs.camera == "front") tr(R.string.front_selfie) else tr(R.string.back_camera)) { pick = Pick.CAMERA }
            NavRow(R.drawable.ic_videocam, tr(R.string.resolution), resLabel(Prefs.resolution)) { pick = Pick.RES }
            NavRow(R.drawable.ic_timer, tr(R.string.frame_rate), tr(R.string.n_fps, Prefs.fps)) { pick = Pick.FPS }
            NavRow(R.drawable.ic_shield, tr(R.string.quality), qualityLabel(Prefs.quality) + tr(R.string.per_minute, Sizes.bytes(Prefs.bytesPerMinute()))) { pick = Pick.QUALITY }
            NavRow(R.drawable.ic_library, tr(R.string.video_format), if (Prefs.codec == "hevc") tr(R.string.hevc_short) else tr(R.string.h264_short)) { pick = Pick.CODEC }
            SwitchRow(R.drawable.ic_videocam, tr(R.string.stabilization), tr(R.string.stabilization_d), Prefs.stabilization, { Prefs.stabilization = it })
            SwitchRow(R.drawable.ic_torch, tr(R.string.light_start), tr(R.string.light_start_d), Prefs.torchAtStart, { Prefs.torchAtStart = it })
        }

        SectionTitle(tr(R.string.sec_sound))
        Panel {
            SwitchRow(
                R.drawable.ic_mic, tr(R.string.rec_sound),
                if (Prefs.sound) tr(R.string.rec_sound_on)
                else tr(R.string.rec_sound_off),
                Prefs.sound, { Prefs.sound = it },
            )
        }

        SectionTitle(tr(R.string.sec_saving))
        Panel {
            NavRow(R.drawable.ic_list, tr(R.string.piece_length), pieceLabel(Prefs.pieceMinutes)) { pick = Pick.PIECE }
            NavRow(R.drawable.ic_folder, tr(R.string.folder), tr(R.string.folder_value, Prefs.folder, Prefs.folder)) { editFolder = true }
            NavRow(R.drawable.ic_delete, tr(R.string.delete_old), if (Prefs.autoDeleteDays == 0) tr(R.string.never) else tr(R.string.after_days, Prefs.autoDeleteDays)) { pick = Pick.OLD }
        }

        SectionTitle(tr(R.string.sec_safety))
        Panel {
            NavRow(R.drawable.ic_timer, tr(R.string.auto_stop), if (Prefs.autoStopMinutes == 0) tr(R.string.never) else tr(R.string.after_x, durLabel(Prefs.autoStopMinutes))) { pick = Pick.AUTOSTOP }
            NavRow(R.drawable.ic_storage, tr(R.string.keep_free), tr(R.string.keep_free_v, Sizes.bytes(Prefs.minFreeMb * 1_000_000L))) { pick = Pick.MINFREE }
            NavRow(R.drawable.ic_battery, tr(R.string.low_battery), if (Prefs.batteryStopPercent == 0) tr(R.string.battery_never) else tr(R.string.stops_at, Prefs.batteryStopPercent)) { pick = Pick.BATTERY }
            if (Prefs.batteryStopPercent > 0) SwitchRow(R.drawable.ic_record, tr(R.string.start_anyway),
                tr(R.string.start_anyway_d, Prefs.batteryStopPercent, BatteryRule.LAST_PERCENT),
                Prefs.startOnLowBattery, { Prefs.startOnLowBattery = it })
        }

        SectionTitle(tr(R.string.sec_privacy))
        Panel {
            SwitchRow(R.drawable.ic_location, tr(R.string.save_location),
                tr(R.string.save_location_d),
                Prefs.location, {
                    Prefs.location = it
                    if (it && !ctx.granted(Manifest.permission.ACCESS_FINE_LOCATION) && !ctx.granted(Manifest.permission.ACCESS_COARSE_LOCATION)) {
                        locPerm.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    }
                })
            SwitchRow(R.drawable.ic_lock, tr(R.string.unlock_stop),
                tr(R.string.unlock_stop_d),
                Prefs.unlockToStop, { Prefs.unlockToStop = it })
            SwitchRow(R.drawable.ic_discreet, tr(R.string.discreet),
                tr(R.string.discreet_d),
                Prefs.discreet, { Prefs.discreet = it })
            SwitchRow(R.drawable.ic_vibration, tr(R.string.vibrate),
                tr(R.string.vibrate_d),
                Prefs.vibration, { Prefs.vibration = it })
        }

        SectionTitle(tr(R.string.sec_help))
        Panel {
            NavRow(R.drawable.ic_language, tr(R.string.language), languageLabel(currentLanguage(ctx))) { pick = Pick.LANGUAGE }
            NavRow(R.drawable.ic_warning, tr(R.string.log), if (ErrorLog.entries.isEmpty()) tr(R.string.log_nothing) else tr(R.string.n_entries, ErrorLog.entries.size), onClick = openLog)
            NavRow(R.drawable.ic_bug, tr(R.string.report), tr(R.string.report_d)) {
                openPage(ctx, ISSUES_URL)
            }
            NavRow(R.drawable.ic_download, tr(R.string.updates), tr(R.string.updates_d, appVersion(ctx))) {
                openPage(ctx, LATEST_RELEASE_URL)
            }
            NavRow(R.drawable.ic_reset, tr(R.string.reset), tr(R.string.reset_d)) { confirmReset = true }
        }

        Gap(16)
        AboutBlock()
        MadeInIsrael()
    }

    when (pick) {
        Pick.CAMERA -> ChoiceDialog(
            tr(R.string.camera), tr(R.string.cam_q),
            listOf(Choice("back", tr(R.string.back_camera), tr(R.string.cam_back_d)), Choice("front", tr(R.string.front_camera), tr(R.string.cam_front_d))),
            Prefs.camera, "back", { Prefs.camera = it; pick = null }, { pick = null })
        Pick.RES -> ChoiceDialog(
            tr(R.string.resolution), tr(R.string.res_q),
            listOf(
                Choice(720, "720p (HD)", tr(R.string.res_720_d)),
                Choice(1080, "1080p (Full HD)", tr(R.string.res_1080_d)),
                Choice(2160, "2160p (4K)", tr(R.string.res_4k_d)),
            ), Prefs.resolution, 1080, { Prefs.resolution = it; pick = null }, { pick = null })
        Pick.FPS -> ChoiceDialog(
            tr(R.string.frame_rate), tr(R.string.fps_q),
            listOf(Choice(30, "30 fps", tr(R.string.fps_30_d)), Choice(60, "60 fps", tr(R.string.fps_60_d))),
            Prefs.fps, 30, { Prefs.fps = it; pick = null }, { pick = null })
        Pick.QUALITY -> ChoiceDialog(
            tr(R.string.quality), tr(R.string.q_q),
            listOf(
                Choice("saver", tr(R.string.q_saver), tr(R.string.q_saver_d)),
                Choice("standard", tr(R.string.q_standard), tr(R.string.q_standard_d)),
                Choice("high", tr(R.string.q_high), tr(R.string.q_high_d)),
            ), Prefs.quality, "standard", { Prefs.quality = it; pick = null }, { pick = null })
        Pick.CODEC -> ChoiceDialog(
            tr(R.string.video_format), tr(R.string.codec_q),
            listOf(
                Choice("h264", "H.264", tr(R.string.codec_h264_d)),
                Choice("hevc", "HEVC (H.265)", tr(R.string.codec_hevc_d)),
            ), Prefs.codec, "h264", { Prefs.codec = it; pick = null }, { pick = null })
        Pick.PIECE -> ChoiceDialog(
            tr(R.string.piece_length),
            tr(R.string.piece_q),
            listOf(
                Choice(2, tr(R.string.p_2), tr(R.string.p_2_d)),
                Choice(5, tr(R.string.p_5), tr(R.string.p_5_d)),
                Choice(10, tr(R.string.p_10)),
                Choice(15, tr(R.string.p_15)),
                Choice(30, tr(R.string.p_30)),
                Choice(0, tr(R.string.p_0), tr(R.string.p_0_d)),
            ), Prefs.pieceMinutes, 5, { Prefs.pieceMinutes = it; pick = null }, { pick = null })
        Pick.AUTOSTOP -> ChoiceDialog(
            tr(R.string.auto_stop), tr(R.string.auto_stop_q),
            listOf(Choice(0, tr(R.string.never)), Choice(15, tr(R.string.a_15)), Choice(30, tr(R.string.a_30)), Choice(60, tr(R.string.a_60)), Choice(120, tr(R.string.a_120)), Choice(240, tr(R.string.a_240))),
            Prefs.autoStopMinutes, 0, { Prefs.autoStopMinutes = it; pick = null }, { pick = null })
        Pick.MINFREE -> ChoiceDialog(
            tr(R.string.keep_free), tr(R.string.keep_free_q),
            listOf(Choice(500, "500 MB"), Choice(1000, "1 GB"), Choice(2000, "2 GB"), Choice(5000, "5 GB")),
            Prefs.minFreeMb, 1000, { Prefs.minFreeMb = it; pick = null }, { pick = null })
        Pick.BATTERY -> ChoiceDialog(
            tr(R.string.low_battery), tr(R.string.battery_q),
            listOf(Choice(0, tr(R.string.never), tr(R.string.battery_never_d)), Choice(3, "3%"), Choice(5, "5%"), Choice(10, "10%"), Choice(15, "15%")),
            Prefs.batteryStopPercent, 5, { Prefs.batteryStopPercent = it; pick = null }, { pick = null })
        Pick.OLD -> ChoiceDialog(
            tr(R.string.delete_old), tr(R.string.old_q),
            listOf(Choice(0, tr(R.string.never)), Choice(7, tr(R.string.o_7)), Choice(30, tr(R.string.o_30)), Choice(90, tr(R.string.o_90)), Choice(180, tr(R.string.o_180)), Choice(365, tr(R.string.o_365))),
            Prefs.autoDeleteDays, 0, {
                pick = null
                if (it == 0) Prefs.autoDeleteDays = 0 else if (it != Prefs.autoDeleteDays) confirmOld = it
            }, { pick = null })
        Pick.LANGUAGE -> ChoiceDialog(
            tr(R.string.language), tr(R.string.language_d),
            listOf(Choice("", languageLabel("")), Choice("en", languageLabel("en")), Choice("he", languageLabel("he"))),
            currentLanguage(ctx), "", { pick = null; setLanguage(ctx, it) }, { pick = null })
        null -> {}
    }

    confirmOld?.let { days ->
        val old by produceState<List<Library.Session>?>(null, days) {
            value = withContext(Dispatchers.IO) { Library.oldRecordings(ctx, days) }
        }
        val found = old
        if (found != null) ConfirmDialog(
            tr(R.string.old_confirm),
            if (found.isEmpty()) tr(R.string.old_none, days)
            else tr(R.string.old_some, trCount(R.plurals.recordings, found.size), Sizes.bytes(found.sumOf { it.totalBytes }), days),
            tr(R.string.turn_on),
            onConfirm = {
                // The first check comes a day from now, so there is time to change one's mind.
                AppState.autoDeleteChecked(System.currentTimeMillis(), skipped = false)
                Prefs.autoDeleteDays = days
            },
            onDismiss = { confirmOld = null },
            destructive = true,
        )
    }

    if (editFolder) {
        var text by remember { mutableStateOf(Prefs.folder) }
        AlertDialog(
            onDismissRequest = { editFolder = false },
            title = { Text(tr(R.string.folder)) },
            text = {
                Column {
                    Text(
                        tr(R.string.folder_d),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Gap()
                    OutlinedTextField(value = text, onValueChange = { text = it.take(60) }, singleLine = true, label = { Text(tr(R.string.folder_name)) })
                }
            },
            confirmButton = { TextButton(onClick = { Prefs.folder = text; editFolder = false }) { Text(tr(R.string.save)) } },
            dismissButton = {
                TextButton(onClick = { Prefs.folder = Prefs.DEFAULT_FOLDER; editFolder = false }) { Text(tr(R.string.use_default)) }
            },
        )
    }

    if (confirmReset) {
        ConfirmDialog(
            tr(R.string.reset_q),
            tr(R.string.reset_q_d),
            tr(R.string.reset_do),
            onConfirm = {
                Prefs.resetAll()
            },
            onDismiss = { confirmReset = false },
            destructive = true,
        )
    }
}

@Composable
private fun AboutBlock() {
    val ctx = LocalContext.current
    val version = remember { appVersion(ctx) }
    Panel(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text("QuickRecord $version", style = MaterialTheme.typography.titleSmall)
            Text(
                tr(R.string.about),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** "" = follow the phone, "en" or "he". Android remembers it, also under App info › Language. */
private fun currentLanguage(ctx: Context): String =
    when (ctx.getSystemService(LocaleManager::class.java)?.applicationLocales?.takeIf { !it.isEmpty }?.get(0)?.language) {
        null -> ""
        "he", "iw" -> "he"
        else -> "en"
    }

private fun setLanguage(ctx: Context, tag: String) {
    ctx.getSystemService(LocaleManager::class.java)?.applicationLocales = LocaleList.forLanguageTags(tag)
}

private fun languageLabel(tag: String) = when (tag) {
    "he" -> "עברית"
    "en" -> "English"
    else -> tr(R.string.language_phone)
}

fun appVersion(ctx: Context): String =
    try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" } catch (_: Exception) { "" }

/** Opens a web page in the user's browser. The app itself never goes online. */
private fun openPage(ctx: Context, url: String) {
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        ErrorLog.notice(english(R.string.no_browser, url))
    }
}

fun gestureLabel(g: String) = when (g) {
    "down2" -> tr(R.string.gl_down2)
    "up3" -> tr(R.string.gl_up3)
    "up2" -> tr(R.string.gl_up2)
    "either3" -> tr(R.string.gl_either3)
    "alt3" -> tr(R.string.gl_alt3)
    "confirm" -> tr(R.string.g_confirm)
    "both" -> tr(R.string.gl_both)
    else -> tr(R.string.gl_down3)
}

private fun resLabel(h: Int) = when (h) {
    720 -> "720p (HD)"
    2160 -> "2160p (4K)"
    else -> "1080p (Full HD)"
}

private fun qualityLabel(q: String) = when (q) {
    "saver" -> tr(R.string.q_saver)
    "high" -> tr(R.string.q_high)
    else -> tr(R.string.q_standard)
}

private fun pieceLabel(m: Int) = if (m == 0) tr(R.string.one_file_v) else tr(R.string.new_file_every, m)

private fun durLabel(m: Int) = if (m % 60 == 0) tr(R.string.n_hours, m / 60) else tr(R.string.n_min, m)

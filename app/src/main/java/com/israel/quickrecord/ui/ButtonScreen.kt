@file:OptIn(ExperimentalMaterial3Api::class)

package com.israel.quickrecord.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.israel.quickrecord.tr
import com.israel.quickrecord.ButtonService
import com.israel.quickrecord.ButtonState
import com.israel.quickrecord.Prefs
import com.israel.quickrecord.R

@Composable
fun ButtonScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    UiTick.resumed
    Prefs.version
    val enabled = ButtonState.connected || ButtonState.isEnabledInSettings(ctx)

    // While this screen is open and in front, the gesture is only shown,
    // never acted on. (MainActivity.onPause switches this off as well.)
    LaunchedEffect(UiTick.resumed) { ButtonState.testMode = true }
    DisposableEffect(Unit) {
        ButtonState.resetTest()
        onDispose { ButtonState.testMode = false }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr(R.string.volume_buttons)) },
                navigationIcon = { IconButton(onClick = onBack) { Ico(R.drawable.ic_back, tint = MaterialTheme.colorScheme.onSurface) } },
            )
        }
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Text(
                tr(R.string.vb_intro),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            )
            Panel(color = MaterialTheme.colorScheme.secondaryContainer) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(tr(R.string.vb_before), style = MaterialTheme.typography.titleSmall)
                    Gap(6)
                    Text(tr(R.string.vb_b1), style = MaterialTheme.typography.bodyMedium)
                    Text(tr(R.string.vb_b2), style = MaterialTheme.typography.bodyMedium)
                    Text(tr(R.string.vb_b3), style = MaterialTheme.typography.bodyMedium)
                }
            }

            // ---- Step 1: turn it on ----
            SectionTitle(tr(R.string.vb_s1))
            Panel(color = if (enabled) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.secondaryContainer) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(if (enabled) R.drawable.ic_check else R.drawable.ic_accessibility, if (enabled) OkGreen else MaterialTheme.colorScheme.primary)
                        RowGap(12)
                        Text(
                            if (enabled) tr(R.string.vb_on) else tr(R.string.vb_need_ok),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    if (!enabled) {
                        Gap(8)
                        Text(
                            tr(R.string.vb_why),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Gap(8)
                        Text(
                            tr(R.string.vb_how),
                            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                        )
                        Gap(8)
                        Button(onClick = { openAccessibility(ctx) }) { Text(tr(R.string.vb_open)) }
                        Gap(12)
                        Text(
                            tr(R.string.vb_restricted),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = { openAppInfo(ctx) }) { Text(tr(R.string.vb_app_info)) }
                    }
                }
            }

            // ---- Step 2: gesture ----
            SectionTitle(tr(R.string.vb_s2))
            Panel {
                for ((value, label, detail) in listOf(
                    Triple("down3", tr(R.string.g_down3), tr(R.string.g_down3_d)),
                    Triple("down2", tr(R.string.g_down2), tr(R.string.g_down2_d)),
                    Triple("up3", tr(R.string.g_up3), tr(R.string.g_up3_d)),
                    Triple("alt3", tr(R.string.g_alt3), tr(R.string.g_alt3_d)),
                    Triple("confirm", tr(R.string.g_confirm), tr(R.string.g_confirm_d)),
                    Triple("either3", tr(R.string.g_either3), tr(R.string.g_either3_d)),
                    Triple("up2", tr(R.string.g_up2), tr(R.string.g_up2_d)),
                    Triple("both", tr(R.string.g_both), tr(R.string.g_both_d)),
                )) {
                    Row(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                            .selectable(selected = Prefs.gesture == value, role = Role.RadioButton) { Prefs.gesture = value }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        RadioButton(selected = Prefs.gesture == value, onClick = null, modifier = Modifier.padding(end = 12.dp))
                        Column {
                            Text(label, style = MaterialTheme.typography.bodyLarge)
                            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Text(
                    tr(R.string.g_quick),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            // ---- Step 4: test ----
            SectionTitle(tr(R.string.s3_try))
            Panel {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(
                        tr(R.string.vb_test),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Gap(12)
                    val detected = ButtonState.testDetections
                    val color by animateColorAsState(if (detected > 0) OkGreen else MaterialTheme.colorScheme.outline, label = "t")
                    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Column {
                            Text("${ButtonState.testPresses}", style = MaterialTheme.typography.headlineMedium)
                            Text(tr(R.string.presses), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Column {
                            Text("$detected", style = MaterialTheme.typography.headlineMedium, color = color)
                            Text(tr(R.string.gestures_noticed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (ButtonState.lastPress.isNotEmpty()) {
                        Gap(6)
                        Text(tr(R.string.last_press, ButtonState.lastPress), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (!enabled) {
                        Gap(6)
                        Text(tr(R.string.vb_first), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    Gap(6)
                }
            }
            Gap(32)
        }
    }
}

private fun openAccessibility(ctx: Context) {
    val me = ComponentName(ctx, ButtonService::class.java).flattenToString()
    try {
        ctx.startActivity(
            // Opens QuickRecord's own page in Accessibility settings. Android
            // doesn't publish a name for this request, so it is written out.
            Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
                .putExtra(Intent.EXTRA_COMPONENT_NAME, me)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (_: Exception) {
        try {
            ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
        }
    }
}

private fun openAppInfo(ctx: Context) {
    try {
        ctx.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (_: Exception) {
    }
}


@file:OptIn(ExperimentalMaterial3Api::class)

package com.israel.quickrecord.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.israel.quickrecord.tr
import com.israel.quickrecord.ErrorLog
import com.israel.quickrecord.R
import com.israel.quickrecord.Times

@Composable
fun LogScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr(R.string.log)) },
                navigationIcon = { IconButton(onClick = onBack) { Ico(R.drawable.ic_back, tint = MaterialTheme.colorScheme.onSurface) } },
                actions = {
                    if (ErrorLog.entries.isNotEmpty()) {
                        TextButton(onClick = { copyLog(ctx) }) { Text(tr(R.string.copy)) }
                        TextButton(onClick = { confirm = true }) { Text(tr(R.string.clear)) }
                    }
                },
            )
        }
    ) { pad ->
        if (ErrorLog.entries.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Ico(R.drawable.ic_check, size = 48, tint = OkGreen)
                    Gap()
                    Text(tr(R.string.log_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(pad),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    Text(
                        tr(R.string.log_intro),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
                items(ErrorLog.entries) { e ->
                    Panel(color = if (e.isProblem) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f) else MaterialTheme.colorScheme.surfaceContainer) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.Top) {
                            Ico(if (e.isProblem) R.drawable.ic_warning else R.drawable.ic_info, size = 20,
                                tint = if (e.isProblem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                            RowGap(12)
                            Column {
                                Text(Times.nice(e.timeMs), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(e.message, style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr), modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            }
        }
    }
    if (confirm) {
        ConfirmDialog(tr(R.string.log_clear_q), tr(R.string.log_clear_d), tr(R.string.clear), onConfirm = { ErrorLog.clear() }, onDismiss = { confirm = false })
    }
}

/** Puts the log on the clipboard, ready to paste into a problem report. */
private fun copyLog(ctx: Context) {
    val text = buildString {
        appendLine("QuickRecord ${appVersion(ctx)} · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (${Build.DISPLAY})")
        for (e in ErrorLog.entries) appendLine("${Times.local(e.timeMs)} ${if (e.isProblem) "PROBLEM" else "note"}: ${e.message}")
    }
    ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("QuickRecord log", text))
}

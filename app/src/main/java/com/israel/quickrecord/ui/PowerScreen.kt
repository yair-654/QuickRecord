@file:OptIn(ExperimentalMaterial3Api::class)

package com.israel.quickrecord.ui

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.israel.quickrecord.english
import com.israel.quickrecord.tr
import com.israel.quickrecord.ErrorLog
import com.israel.quickrecord.R

/** Double-press power works through Android's "wallet" setting. */
object PowerSetup {
    fun walletIsQuickRecord(ctx: Context): Boolean = try {
        ctx.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_WALLET) == true
    } catch (_: Exception) {
        false
    }

    fun walletRoleIntent(ctx: Context): Intent? = try {
        val rm = ctx.getSystemService(RoleManager::class.java)
        if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_WALLET)) rm.createRequestRoleIntent(RoleManager.ROLE_WALLET) else null
    } catch (_: Exception) {
        null
    }
}

@Composable
fun PowerScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    UiTick.resumed
    var refresh by remember { mutableIntStateOf(0) }
    refresh
    val isWallet = PowerSetup.walletIsQuickRecord(ctx)
    val askRole = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh++ }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr(R.string.double_press)) },
                navigationIcon = { IconButton(onClick = onBack) { Ico(R.drawable.ic_back, tint = MaterialTheme.colorScheme.onSurface) } },
            )
        }
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Text(
                tr(R.string.pw_intro),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            )

            SectionTitle(tr(R.string.pw_s1))
            Panel {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(if (isWallet) R.drawable.ic_check else R.drawable.ic_warning, if (isWallet) OkGreen else WarnAmber)
                    RowGap(12)
                    Column(Modifier.weight(1f)) {
                        Text(if (isWallet) tr(R.string.done) else tr(R.string.not_yet), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            tr(R.string.pw_s1_d),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (!isWallet) {
                        RowGap(8)
                        Button(onClick = {
                            val i = PowerSetup.walletRoleIntent(ctx)
                            try {
                                if (i != null) askRole.launch(i) else ctx.startActivity(Intent(Settings.ACTION_NFC_PAYMENT_SETTINGS))
                            } catch (e: Exception) {
                                ErrorLog.problem(english(R.string.pw_failed, e.message), e)
                                openSettingsApp(ctx)
                            }
                        }) { Text(tr(R.string.set)) }
                    }
                }
            }

            SectionTitle(tr(R.string.pw_s2))
            Panel {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(
                        tr(R.string.pw_s2_d),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Gap(8)
                    OutlinedButton(onClick = { openSettingsApp(ctx) }) { Text(tr(R.string.open_settings)) }
                }
            }

            SectionTitle(tr(R.string.s3_try))
            Panel {
                Text(
                    tr(R.string.pw_s3_d),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }

            SectionTitle(tr(R.string.good_to_know))
            Panel {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(tr(R.string.pw_k1), style = MaterialTheme.typography.bodyMedium)
                    Text(tr(R.string.pw_k2), style = MaterialTheme.typography.bodyMedium)
                    Text(tr(R.string.pw_k3), style = MaterialTheme.typography.bodyMedium)
                    Text(tr(R.string.pw_k4), style = MaterialTheme.typography.bodyMedium)
                }
            }
            Gap(32)
        }
    }
}

private fun openSettingsApp(ctx: Context) {
    try {
        ctx.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
    }
}

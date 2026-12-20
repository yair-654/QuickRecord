package com.israel.quickrecord.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.annotation.StringRes
import com.israel.quickrecord.App
import com.israel.quickrecord.ButtonState
import com.israel.quickrecord.Library
import com.israel.quickrecord.R
import com.israel.quickrecord.tr

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { QuickRecordTheme { AppRoot() } }
    }

    override fun onResume() {
        super.onResume()
        UiTick.resumed++
        App.background.execute { Library.autoDelete(applicationContext) }
    }

    override fun onPause() {
        // The button test must never stay on once the app isn't in front.
        ButtonState.testMode = false
        super.onPause()
    }
}

/** Changes each time the app comes back to the front, so screens re-check permissions and files. */
object UiTick {
    var resumed by mutableIntStateOf(0)
}

enum class Tab(@param:StringRes val label: Int, val icon: Int) {
    HOME(R.string.tab_record, R.drawable.ic_record),
    RECORDINGS(R.string.tab_recordings, R.drawable.ic_library),
    SETTINGS(R.string.tab_settings, R.drawable.ic_settings),
}

enum class SubScreen { NONE, BUTTON, LOG, POWER }

@Composable
fun AppRoot() {
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var sub by rememberSaveable { mutableStateOf(SubScreen.NONE) }

    BackHandler(enabled = sub != SubScreen.NONE) { sub = SubScreen.NONE }
    BackHandler(enabled = sub == SubScreen.NONE && tab != Tab.HOME) { tab = Tab.HOME }

    when (sub) {
        SubScreen.BUTTON -> ButtonScreen(onBack = { sub = SubScreen.NONE })
        SubScreen.LOG -> LogScreen(onBack = { sub = SubScreen.NONE })
        SubScreen.POWER -> PowerScreen(onBack = { sub = SubScreen.NONE })
        SubScreen.NONE -> Scaffold(
            bottomBar = {
                NavigationBar {
                    for (t in Tab.entries) {
                        NavigationBarItem(
                            selected = tab == t,
                            onClick = { tab = t },
                            icon = { Icon(painterResource(t.icon), contentDescription = null) },
                            label = { Text(tr(t.label)) },
                        )
                    }
                }
            }
        ) { pad: PaddingValues ->
            when (tab) {
                Tab.HOME -> HomeScreen(
                    pad,
                    openPower = { sub = SubScreen.POWER },
                    openLog = { sub = SubScreen.LOG },
                    openRecordings = { tab = Tab.RECORDINGS },
                )
                Tab.RECORDINGS -> RecordingsScreen(pad)
                Tab.SETTINGS -> SettingsScreen(
                    pad,
                    openButton = { sub = SubScreen.BUTTON },
                    openLog = { sub = SubScreen.LOG },
                    openPower = { sub = SubScreen.POWER },
                )
            }
        }
    }
}

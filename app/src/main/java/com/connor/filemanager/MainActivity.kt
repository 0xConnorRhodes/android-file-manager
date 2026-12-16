package com.connor.filemanager

import android.content.Context
import android.media.AudioManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.core.view.WindowCompat
import com.connor.filemanager.data.ConnectionsRepo
import com.connor.filemanager.data.KeystoreCipher
import com.connor.filemanager.data.PanelLocationsRepo
import com.connor.filemanager.data.SortPrefsRepo
import com.connor.filemanager.data.Telemetry
import com.connor.filemanager.ops.TransferEngine
import com.connor.filemanager.ui.FileManagerTheme
import com.connor.filemanager.ui.FilesApp
import com.connor.filemanager.fs.FsRegistry

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Diagnostics gate is read once here; the drawer's toggle flips it
        // live and persists the value.
        Telemetry.init(applicationContext)
        // Debug builds only: flag main-thread disk IO in logcat
        // (StrictMode); the cold-start rule bans main-thread disk IO on
        // startup paths, and the assertions key on these log lines.
        if (BuildConfig.DEBUG) {
            android.os.StrictMode.setThreadPolicy(
                android.os.StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build()
            )
            android.os.StrictMode.setVmPolicy(
                android.os.StrictMode.VmPolicy.Builder().detectAll().penaltyLog().build()
            )
        }
        setContent {
            // Status bar icons must contrast with the app's top bar, which
            // follows the system theme (dark surface in night mode). Without
            // this the clock drew dark-on-dark in dark mode. The theme XML
            // sets the initial value via values/-night; this keeps it correct
            // across live uiMode changes (manifest configChanges includes
            // uiMode, so there is no recreation to re-read the theme).
            val darkTheme = isSystemInDarkTheme()
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView)
                    .isAppearanceLightStatusBars = !darkTheme
            }
            FileManagerTheme {
                val scope = rememberCoroutineScope()
                val repo = remember { ConnectionsRepo(applicationContext, KeystoreCipher()) }
                val panelLocations = remember { PanelLocationsRepo(applicationContext) }
                val sortPrefs = remember { SortPrefsRepo(applicationContext) }
                val registry = remember { FsRegistry(repo, scope) }
                val engine = remember { TransferEngine(scope) }
                val audio = remember {
                    applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                }
                val vm = remember {
                    AppViewModel(
                        registry, repo, engine, panelLocations, sortPrefs, audio,
                        storageAccess = { StorageAccess.hasAccess(applicationContext) },
                    )
                }
                FilesApp(vm = vm)
            }
        }
    }
}

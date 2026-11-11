package com.connor.filemanager

import android.content.Context
import android.media.AudioManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.connor.filemanager.data.ConnectionsRepo
import com.connor.filemanager.data.KeystoreCipher
import com.connor.filemanager.data.PanelLocationsRepo
import com.connor.filemanager.data.SortPrefsRepo
import com.connor.filemanager.ops.TransferEngine
import com.connor.filemanager.ui.FileManagerTheme
import com.connor.filemanager.ui.FilesApp
import com.connor.filemanager.fs.FsRegistry

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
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
                val vm = remember { AppViewModel(registry, repo, engine, panelLocations, sortPrefs, audio) }
                FilesApp(vm = vm)
            }
        }
    }
}

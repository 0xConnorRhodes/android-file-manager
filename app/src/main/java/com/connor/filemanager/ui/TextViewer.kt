package com.connor.filemanager.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.connor.filemanager.VIEWER_MAX_BYTES
import com.connor.filemanager.decodeText
import com.connor.filemanager.fs.FsEntry
import com.connor.filemanager.fs.FsRegistry
import com.connor.filemanager.humanSize
import com.connor.filemanager.readTextHead
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Full-screen in-app viewer for text files (the exception that keeps text
 *  out of external apps). Reads over Fs, so remote files work too. Long files
 *  are capped at VIEWER_MAX_BYTES with a note; binary-looking files decode
 *  via the UTF-8→Latin-1 fallback and still render. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextViewerDialog(
    entry: FsEntry,
    registry: FsRegistry,
    connId: String,
    onDismiss: () -> Unit,
) {
    var text by remember(entry.path) { mutableStateOf<String?>(null) }
    var truncated by remember(entry.path) { mutableStateOf(false) }
    var error by remember(entry.path) { mutableStateOf<String?>(null) }

    LaunchedEffect(entry.path) {
        try {
            withContext(Dispatchers.IO) {
                val fs = registry.get(connId)
                val (bytes, more) = fs.openRead(entry).use { readTextHead(it, VIEWER_MAX_BYTES) }
                text = decodeText(bytes)
                truncated = more
            }
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.statusBarsPadding().navigationBarsPadding()) {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Filled.ArrowBack, "Close viewer")
                        }
                    },
                    title = {
                        Column {
                            Text(entry.name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                            Text(
                                humanSize(entry.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                )
                when {
                    error != null -> Box(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Can't read \"${entry.name}\": $error")
                    }
                    text == null -> Box(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) { CircularProgressIndicator() }
                    else -> Column {
                        SelectionContainer(Modifier.weight(1f)) {
                            Text(
                                text!!,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState())
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                        if (truncated) {
                            Text(
                                "Showing the first ${humanSize(VIEWER_MAX_BYTES.toLong())}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

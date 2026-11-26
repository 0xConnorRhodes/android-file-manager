package com.connor.filemanager.ui

import android.content.pm.ResolveInfo
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.connor.filemanager.OpenAsType
import com.connor.filemanager.OPEN_AS_TYPES
import com.connor.filemanager.fs.FsEntry
import com.connor.filemanager.handlerViewIntent
import com.connor.filemanager.launchHandler
import com.connor.filemanager.viewFileIntent
import com.connor.filemanager.allViewHandlers
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** The reference manager's open-with sheet, translated to Compose: "Open with" header,
 *  the handlers that resolve the file's intent (tap one to open with that
 *  exact app), then an "Open as…" section (the reference dialog, inline) whose
 *  choices re-type the intent and re-resolve the list, matching the
 *  reference's loader restart. Empty list shows the "no activity found" message. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenWithSheet(
    entry: FsEntry,
    file: File,
    mime: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var chosenType by remember { mutableStateOf<OpenAsType?>(null) }
    val activeMime = chosenType?.mime ?: mime
    val handlers = remember(activeMime) {
        runCatching { allViewHandlers(context, activeMime) }
            .getOrDefault(emptyList())
    }

    // skipPartiallyExpanded: a default sheet state parks at the
    // half-height anchor and cuts this fixed content off mid-list (the
    // last Open-as rows never entered the tree at that anchor, which is
    // what the first version of the fix missed). The sheet must open at
    // its full content height.
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        // No scrolling anywhere in this sheet: it sizes to its content.
        // The handler list is the one scrolling part and it is already
        // capped (heightIn 280.dp below), so header + capped list + the
        // six fixed Open-as rows fit the sheet at once and the last
        // Open-as row ("Any") is fully on screen without a scroll. The
        // old whole-column verticalScroll trapped those rows below the
        // fold: 05-open-external had to scroll just to reach "Document".
        Column(
            Modifier.navigationBarsPadding(),
        ) {
            Text(
                "Open with",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            Text(
                entry.name,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
            if (handlers.isEmpty()) {
                Text(
                    "No app can open this file type",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            } else {
                LazyColumn(Modifier.heightIn(max = 280.dp)) {
                    items(handlers, key = { it.activityInfo.packageName + "/" + it.activityInfo.name }) { ri ->
                        HandlerRow(ri, activeMime, file) { onDismiss() }
                    }
                }
            }
            HorizontalDivider(Modifier.padding(top = 8.dp))
            Text(
                "Open as…",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            OPEN_AS_TYPES.forEach { type ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { chosenType = type }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(type.label, Modifier.weight(1f))
                    Text(
                        type.mime,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(8.dp))
                    if (chosenType == type) {
                        Icon(
                            Icons.Filled.CheckCircle, "Selected type",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HandlerRow(ri: ResolveInfo, mime: String, file: File, onOpened: () -> Unit) {
    val context = LocalContext.current
    val label = remember(ri) {
        runCatching { ri.loadLabel(context.packageManager).toString() }.getOrDefault("")
    }
    val icon by produceState<android.graphics.drawable.Drawable?>(initialValue = null, ri) {
        value = withContext(Dispatchers.IO) {
            runCatching { ri.loadIcon(context.packageManager) }.getOrNull()
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable {
                val component = android.content.ComponentName(
                    ri.activityInfo.packageName, ri.activityInfo.name,
                )
                if (launchHandler(context, file, mime, component)) onOpened()
            }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val theIcon = icon
        if (theIcon != null) {
            androidx.compose.foundation.Image(
                theIcon.toBitmap().asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.size(28.dp),
            )
        } else {
            Icon(Icons.Filled.Android, null, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(label.ifEmpty { ri.activityInfo.packageName }, Modifier.weight(1f), maxLines = 1)
        Icon(
            Icons.Filled.ChevronRight, null,
            tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(18.dp),
        )
    }
}

package com.connor.filemanager.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material3.*
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.connor.filemanager.AppViewModel
import com.connor.filemanager.Clipboard
import com.connor.filemanager.fs.SortField
import com.connor.filemanager.fs.SortOptions

/** Main toolbar: title + "13 folders, 1 file" subtitle.
 *  [onPaneTap] (two-pane only) makes the bar's non-button background focus
 *  the pane on the tapped half: left half → pane 0, right half → pane 1.
 *  The title belongs to its half's zone; the real controls (menu, refresh,
 *  overflow) are children and consume their taps first. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun FilesTopBar(
    title: String,
    subtitle: String,
    sort: SortOptions,
    onSort: (SortOptions) -> Unit,
    onMenu: () -> Unit,
    onSelectAll: () -> Unit,
    onRefresh: () -> Unit,
    onNewFolder: () -> Unit,
    onNewFile: () -> Unit,
    onNewConnection: () -> Unit,
    onPaneTap: ((Int) -> Unit)? = null,
) {
    var menuOpen by remember { mutableStateOf(false) }
    TopAppBar(
        modifier = if (onPaneTap != null) {
            Modifier.pointerInput(onPaneTap) {
                detectTapGestures { offset ->
                    onPaneTap(if (offset.x < size.width / 2f) 0 else 1)
                }
            }
        } else {
            Modifier
        },
        navigationIcon = {
            IconButton(onClick = onMenu) { Icon(Icons.Filled.Menu, "Open drawer") }
        },
        title = {
            Column {
                Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        },
        actions = {
            IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, "Refresh") }
            IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.MoreVert, "More options") }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                // Sort block, straight from the approved mock: header, radio
                // fields, then direction + folders-first toggles.
                Text(
                    "SORT BY",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp).padding(top = 8.dp),
                )
                SortField.entries.forEach { field ->
                    DropdownMenuItem(
                        text = { Text(fieldLabel(field)) },
                        leadingIcon = { RadioDot(selected = sort.field == field) },
                        onClick = {
                            menuOpen = false
                            onSort(sort.copy(field = field))
                        },
                    )
                }
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text(directionLabel(sort)) },
                    trailingIcon = {
                        if (sort.descending) Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary)
                    },
                    onClick = {
                        menuOpen = false
                        onSort(sort.copy(descending = !sort.descending))
                    },
                )
                DropdownMenuItem(
                    text = { Text("Folders first") },
                    trailingIcon = {
                        if (sort.foldersFirst) Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary)
                    },
                    onClick = {
                        menuOpen = false
                        onSort(sort.copy(foldersFirst = !sort.foldersFirst))
                    },
                )
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text("Select all") },
                    onClick = { menuOpen = false; onSelectAll() },
                )
                DropdownMenuItem(
                    text = { Text("New folder") },
                    leadingIcon = { Icon(Icons.Filled.CreateNewFolder, null) },
                    onClick = { menuOpen = false; onNewFolder() },
                )
                DropdownMenuItem(
                    text = { Text("New file") },
                    leadingIcon = { Icon(Icons.Filled.Description, null) },
                    onClick = { menuOpen = false; onNewFile() },
                )
                DropdownMenuItem(
                    text = { Text("New connection") },
                    leadingIcon = { Icon(Icons.Filled.Cloud, null) },
                    onClick = { menuOpen = false; onNewConnection() },
                )
            }
        },
    )
}

private fun fieldLabel(field: SortField): String = when (field) {
    SortField.NAME -> "Name"
    SortField.MODIFIED -> "Date modified"
    SortField.CREATED -> "Date created"
    SortField.SIZE -> "Size"
}

/** Label for the direction toggle; shown checked means descending. */
private fun directionLabel(sort: SortOptions): String = when {
    sort.field == SortField.NAME -> if (sort.descending) "Z–A" else "A–Z"
    sort.field == SortField.SIZE -> if (sort.descending) "Largest first" else "Smallest first"
    else -> if (sort.descending) "Newest first" else "Oldest first"
}

/** Material radio circle for the sort-field picker (RadioButtonChecked isn't in
 *  the core icon set; drawing it keeps the dependency footprint unchanged). */
@Composable
private fun RadioDot(selected: Boolean) {
    Box(
        modifier = Modifier
            .size(18.dp)
            .border(
                width = 2.dp,
                color = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                shape = CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Box(
                Modifier
                    .size(8.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape)
            )
        }
    }
}
/** The selection toolbar: X | N item(s) selected | select all | invert. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SelectionTopBar(
    count: Int,
    onClose: () -> Unit,
    onSelectAll: () -> Unit,
    onInvert: () -> Unit,
) {
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Clear selection") }
        },
        title = { Text("$count item(s) selected", style = MaterialTheme.typography.titleMedium) },
        actions = {
            IconButton(onClick = onSelectAll) { Icon(Icons.Filled.SelectAll, "Select all") }
            IconButton(onClick = onInvert) {
                Icon(Icons.Filled.SelectAll, "Invert selection") // same glyph; label disambiguates
            }
        },
    )
}

/** The bottom action bar: cut, copy, share, delete, rename, plus
 *  "Open with" for a single selected regular file (the reference sheet
 *  entry point: pick the app manually, or Open as… another type). Share
 *  only appears when the selection holds something shareable (a local
 *  file); rename stays single-selection only. Actions share the width by
 *  weight, six labeled buttons overflow a 1080px phone bar (labels clip
 *  mid-word, e2e screenshot caught it), so a crowded bar on a narrow
 *  screen flips the whole row icon-only with contentDescriptions; wide
 *  (unfolded fold) screens keep labels. The dump matches either way. */
/** Bottom inset of the system navigation / gesture bar, read in the
 *  caller's composition scope. Scaffold consumes WindowInsets for its
 *  bottomBar slot, so a bar reading navigationBarsPadding() inside that
 *  slot gets zero and sits flush on the gesture bar (Connor's Pixel 9
 *  Pro Fold report, 2026-12-01). Callers outside the Scaffold (FilesApp,
 *  the wizard) read this first and pass the value in; bars take the max
 *  of the passed value and their own read, so a non-Scaffold caller
 *  still works. */
@Composable
fun navigationBarBottomInset(): Dp {
    val density = LocalDensity.current
    return with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
}

@Composable
fun SelectionBottomBar(
    bottomInset: Dp = 0.dp,
    single: Boolean,
    canShare: Boolean,
    canOpenWith: Boolean,
    onShare: () -> Unit,
    onOpenWith: () -> Unit,
    onCut: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
    onRename: () -> Unit,
) {
    val narrow = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 600
    val actions = 2 + (if (canShare) 1 else 0) + (if (canOpenWith) 1 else 0) +
        1 + (if (single) 1 else 0)
    val iconOnly = narrow && actions >= 6
    // Background (Surface) fills the full bar height including the
    // bottom padding below, so it still extends to the screen edge;
    // only the tappable Row content is raised by inset + 8.dp.
    val bottomPad = maxOf(bottomInset, navigationBarBottomInset()) + 8.dp
    Surface(shadowElevation = 8.dp) {
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp, bottom = bottomPad),
        ) {
            BarAction(Icons.Filled.ContentCut, "Cut", onCut, Modifier.weight(1f), iconOnly = iconOnly)
            BarAction(Icons.Filled.ContentCopy, "Copy", onCopy, Modifier.weight(1f), iconOnly = iconOnly)
            if (canShare) BarAction(Icons.Filled.Share, "Share", onShare, Modifier.weight(1f), iconOnly = iconOnly)
            if (canOpenWith) BarAction(
                Icons.Filled.OpenInNew, "Open with", onOpenWith, Modifier.weight(1f),
                iconOnly = iconOnly,
            )
            BarAction(Icons.Filled.Delete, "Delete", onDelete, Modifier.weight(1f), iconOnly = iconOnly)
            if (single) BarAction(Icons.Filled.DriveFileRenameOutline, "Rename", onRename, Modifier.weight(1f), iconOnly = iconOnly)
        }
    }
}

@Composable
private fun BarAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconOnly: Boolean = false,
) {
    TextButton(
        onClick = onClick,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 4.dp),
    ) {
        if (iconOnly) {
            Icon(icon, label)
        } else {
            Icon(icon, null)
            Spacer(Modifier.width(6.dp))
            Text(label, maxLines = 1)
        }
    }
}

/** FAB speed dial: new folder / new file / new connection. */
@Composable
fun FabSpeedDial(
    onNewFolder: () -> Unit,
    onNewFile: () -> Unit,
    onNewConnection: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Column(horizontalAlignment = Alignment.End) {
        AnimatedVisibility(open) {
            Column(horizontalAlignment = Alignment.End) {
                FabMenuItem("New folder", Icons.Filled.CreateNewFolder, onNewFolder)
                FabMenuItem("New file", Icons.Filled.Description, onNewFile)
                FabMenuItem("New connection", Icons.Filled.Cloud, onNewConnection)
                Spacer(Modifier.height(8.dp))
            }
        }
        // 56dp FAB with 28dp total edge margin: Scaffold pads 16dp, this adds 12dp so the
        // button clears the cover-display punch hole on the Pixel 9 Pro Fold in landscape.
        FloatingActionButton(
            onClick = { open = !open },
            modifier = Modifier.padding(12.dp),
            containerColor = MaterialTheme.colorScheme.secondary,
            contentColor = MaterialTheme.colorScheme.onSecondary,
        ) {
            Icon(
                Icons.Filled.Add,
                "Add",
                modifier = Modifier.rotate(if (open) 45f else 0f),
            )
        }
    }
}

@Composable
private fun FabMenuItem(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        shadowElevation = 4.dp,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.padding(vertical = 4.dp),
    ) {
        Row(
            Modifier.clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** "1 in clipboard (move)" dismiss chip shown above the paste FAB. */
@Composable
fun ClipboardChip(clip: Clipboard, onClear: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (clip.move) Icons.Filled.ContentCut else Icons.Filled.ContentCopy,
                null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                "${clip.entries.size} in clipboard",
                style = MaterialTheme.typography.labelMedium,
            )
            IconButton(onClick = onClear, modifier = Modifier.size(24.dp)) {
                Icon(Icons.Filled.Close, "Clear clipboard", modifier = Modifier.size(14.dp))
            }
        }
    }
}

/** Bottom card for the running operation with progress + cancel.
 *  [bottomPadding] is the raised-bottom amount (nav inset + 8.dp) from
 *  the caller when this card is the bottommost surface; 0 when another
 *  bar (mini player / selection bar) sits below it. */
@Composable
fun OpsOverlay(vm: AppViewModel, bottomPadding: Dp = 0.dp) {
    val ops by vm.engine.ops.collectAsState()
    val running = ops.lastOrNull { it.running }
    val finished = ops.lastOrNull { !it.running }

    Column {
        AnimatedVisibility(running != null) {
            if (running != null) {
                Surface(shadowElevation = 8.dp) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 10.dp, bottom = 10.dp + if (finished != null && !finished.success) 0.dp else bottomPadding),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(running.label, style = MaterialTheme.typography.labelLarge)
                            Text(
                                running.phase + if (running.itemsTotal > 0) " (${running.itemsDone}/${running.itemsTotal})" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(6.dp))
                            val progress = if (running.itemsTotal > 0)
                                running.itemsDone.toFloat() / running.itemsTotal else null
                            if (progress != null) {
                                LinearProgressIndicator(
                                    progress = { progress },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                            }
                        }
                        TextButton(onClick = { vm.engine.cancel(running.id) }) { Text("Cancel") }
                    }
                }
            }
        }
        AnimatedVisibility(finished != null && !finished.success) {
            if (finished != null && !finished.success) {
                Surface(shadowElevation = 8.dp) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 10.dp, bottom = 10.dp + bottomPadding),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${finished.label} failed: ${finished.error}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { vm.engine.dismiss(finished.id) }) { Text("Dismiss") }
                    }
                }
            }
        }
    }
}

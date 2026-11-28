package com.connor.filemanager.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.connor.filemanager.AppViewModel
import com.connor.filemanager.OpenRoute
import com.connor.filemanager.PanelState
import com.connor.filemanager.cacheRemoteEntry
import com.connor.filemanager.fs.FsEntry
import com.connor.filemanager.fs.Location
import com.connor.filemanager.humanDate
import com.connor.filemanager.humanSize
import com.connor.filemanager.ApkIcon
import com.connor.filemanager.installApk
import com.connor.filemanager.iconFor
import com.connor.filemanager.launchExternal
import com.connor.filemanager.mimeForFile
import com.connor.filemanager.openRoute
import com.connor.filemanager.play.isAudioFileName
import com.connor.filemanager.stageForOpen
import kotlinx.coroutines.launch

/** One file panel: breadcrumbs + list (or loading/error/empty states).
 *  [showFocusedBar] turns on the filled active-pane bar (Option A), used
 *  only in the two-pane layout, where the inactive pane exists to contrast
 *  with; the pager's visible pane is always the active one, so its bar
 *  stays surfaceVariant. */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun PanelView(vm: AppViewModel, index: Int, modifier: Modifier, focused: Boolean,
              showFocusedBar: Boolean = false) {
    val ui by vm.ui.collectAsState()
    val panel = ui.panels[index]

    Column(modifier) {
        Breadcrumbs(vm, index, panel, focused, showFocusedBar)
        PullToRefreshBox(
            isRefreshing = panel.refreshing,
            // minIndicatorMs guarantees the refreshing-true state survives one
            // frame; otherwise the arrow sticks permanently (see AppViewModel).
            onRefresh = { vm.refresh(index, showLoading = false, minIndicatorMs = 400) },
        ) {
            when {
                panel.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                // verticalScroll lets the pull gesture work on error/empty
                // screens too, where there'd otherwise be nothing scrollable.
                panel.error != null -> Box(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Filled.Warning, null, tint = MaterialTheme.colorScheme.error)
                        Text(panel.error ?: "Error", style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = { vm.refresh(index) }) { Text("Retry") }
                    }
                }
                panel.entries.isEmpty() -> Box(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Filled.Folder, null,
                            tint = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.size(96.dp),
                        )
                        Text(
                            "No content here",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                }
                else -> EntryList(vm, index, panel)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Breadcrumbs(vm: AppViewModel, index: Int, panel: PanelState, focused: Boolean,
                        fillBar: Boolean) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    // Option A (Connor's pick): in the two-pane layout the ACTIVE pane's bar
    // fills with primaryContainer and its content draws in onPrimaryContainer
    // tones; the inactive pane keeps surfaceVariant. The current crumb reads
    // by weight + tone there, the old primary tone would clash on the fill.
    val filled = focused && fillBar
    val connName = vm.connectionName(panel.location.connId)
    val crumbs = buildList {
        // The connection crumb targets the connection's canonical home (an
        // absolute path for SFTP, "/" for local), not the legacy blank
        // encoding, which rendered a bare SRV-E2E-only breadcrumb bar.
        add(connName to vm.homeTarget(panel.location.connId))
        val path = panel.location.path.trim('/')
        // Absolute locations build crumb targets from "/" so taps navigate
        // to real absolute paths (SFTP parents above home); legacy
        // home-relative paths keep joining from "".
        var acc = if (panel.location.path.startsWith("/")) "/" else ""
        if (panel.location.path.isNotEmpty() && panel.location.path != "/") {
            for (seg in path.split('/').filter { it.isNotEmpty() }) {
                acc = Location.joinPath(acc, seg)
                add(seg to acc)
            }
        }
    }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(crumbs.size) {
        if (crumbs.isNotEmpty()) listState.scrollToItem(crumbs.size - 1)
    }
    Surface(
        color = if (filled) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.lazy.LazyRow(
                state = listState,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
            ) {
                itemsIndexed(crumbs) { crumbIndex, crumb ->
                    val isLast = crumbIndex == crumbs.lastIndex
                    // Segment crumbs own the current state when present; the
                    // connection crumb is current only at a connection root.
                    val isCurrent = crumb.second == panel.location.path &&
                        (crumb.first != connName || crumbs.size == 1) ||
                        (crumb.second.isEmpty() && (panel.location.path.isEmpty() || panel.location.path == "/"))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // The last crumb is the current folder: a long press
                        // copies its path (combinedClickable keeps the long
                        // press from also firing the click, so no navigation
                        // happens). Other crumbs keep the plain button.
                        val crumbContent: @Composable () -> Unit = {
                            Text(
                                crumb.first.uppercase(),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = when {
                                    filled -> if (isCurrent) FontWeight.Bold else FontWeight.Normal
                                    isCurrent || focused -> FontWeight.Bold
                                    else -> FontWeight.Normal
                                },
                                color = when {
                                    filled && isCurrent -> MaterialTheme.colorScheme.onPrimaryContainer
                                    filled -> MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f)
                                    isCurrent -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (isLast) {
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(20.dp))
                                    .combinedClickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = LocalIndication.current,
                                        onClick = { vm.navigate(index, panel.location.copy(path = crumb.second)) },
                                        onLongClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                            clipboard?.setPrimaryClip(
                                                ClipData.newPlainText("folder path", Location.copyTextFor(panel.location)),
                                            )
                                        },
                                    )
                                    .padding(horizontal = 8.dp, vertical = 10.dp),
                            ) { crumbContent() }
                        } else {
                            TextButton(
                                onClick = { vm.navigate(index, panel.location.copy(path = crumb.second)) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            ) { crumbContent() }
                        }
                        if (!isLast) {
                            Icon(
                                Icons.Filled.ChevronRight, null,
                                tint = if (filled) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.6f)
                                else MaterialTheme.colorScheme.outline,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
            // Pinned up-one-level button. Hidden at "/" (the real server
            // root) and at legacy-blank home locations, where the back
            // gesture already does nothing; above home it keeps walking
            // the home's parents up to "/".
            if (panel.location.path.isNotEmpty() && panel.location.path != "/") {
                VerticalDivider(
                    Modifier.height(24.dp),
                    color = if (filled) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.4f)
                    else MaterialTheme.colorScheme.outline,
                )
                IconButton(onClick = { vm.up(index) }, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Filled.ArrowUpward, "Up one level",
                        tint = if (filled) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryList(vm: AppViewModel, index: Int, panel: PanelState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LazyColumn(Modifier.fillMaxSize()) {
        items(panel.entries, key = { it.path }) { entry ->
            val selected = entry.path in panel.selection
            val isLocalApk = !entry.dir &&
                entry.name.endsWith(".apk", ignoreCase = true) &&
                panel.location.connId == Location.LOCAL_ID
            EntryRow(
                entry = entry,
                selected = selected,
                showApkIcon = isLocalApk,
                onClick = {
                    vm.setActive(index)
                    if (panel.selecting) {
                        vm.toggleSelect(index, entry.path)
                    } else if (entry.dir) {
                        vm.navigate(index, panel.location.copy(path = entry.path))
                    } else {
                        // Routing: audio and text stay in-app;
                        // everything else opens externally with the file's
                        // real MIME type (system default handler; the
                        // Open-with sheet appears only when none exists).
                        when (openRoute(entry, panel.location.connId)) {
                            OpenRoute.APK_INSTALL ->
                                installApk(context, entry)?.let { vm.snackbar(it) }
                            OpenRoute.PLAYER -> if (panel.location.connId == Location.LOCAL_ID) {
                                vm.player.play(entry)
                            } else {
                                scope.launch {
                                    // Remote audio: stage a cache copy, play it
                                    // in-app like a local file (the exception holds).
                                    val cached = cacheRemoteEntry(
                                        context, vm.registry, panel.location.connId, entry,
                                    )
                                    if (cached == null) vm.snackbar("Can't download \"${entry.name}\"")
                                    else vm.player.play(cached)
                                }
                            }
                            OpenRoute.TEXT_VIEWER -> vm.showTextViewer(index, entry)
                            OpenRoute.EXTERNAL -> scope.launch {
                                val staged = stageForOpen(
                                    context, vm.registry, panel.location.connId, entry,
                                )
                                if (staged == null) {
                                    vm.snackbar("Can't download \"${entry.name}\"")
                                } else {
                                    val mime = mimeForFile(entry.name)
                                    when (launchExternal(context, staged, mime)) {
                                        com.connor.filemanager.LaunchResult.NO_HANDLER ->
                                            vm.showOpenWith(entry, staged, mime)
                                        com.connor.filemanager.LaunchResult.ERROR ->
                                            vm.snackbar("Can't open \"${entry.name}\"")
                                        com.connor.filemanager.LaunchResult.LAUNCHED -> {}
                                    }
                                }
                            }
                        }
                    }
                },
                onLongClick = {
                    vm.setActive(index)
                    vm.toggleSelect(index, entry.path)
                },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryRow(
    entry: FsEntry,
    selected: Boolean,
    showApkIcon: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surface
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(if (entry.dir) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary),
            contentAlignment = Alignment.Center,
        ) {
            if (showApkIcon) {
                ApkIcon(entry, Modifier.size(44.dp))
            } else {
                Icon(
                    iconFor(entry),
                    null,
                    tint = if (entry.dir) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.onSecondary,
                )
            }
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                entry.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                when {
                    !entry.dir -> humanSize(entry.size)
                    entry.childCount == null -> "Directory"
                    entry.childCount == 0 -> "Empty"
                    else -> "${entry.childCount} item(s)"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            humanDate(entry.mtimeMs),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (selected) {
            Icon(
                Icons.Filled.CheckCircle, null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

@Composable
fun PagerDots(count: Int, selected: Int, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(count) { i ->
            Box(
                Modifier
                    .size(if (i == selected) 10.dp else 8.dp)
                    .clip(CircleShape)
                    .background(
                        if (i == selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outline
                    )
            )
        }
    }
}

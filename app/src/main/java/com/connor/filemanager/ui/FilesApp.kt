package com.connor.filemanager.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.connor.filemanager.mimeForFile
import com.connor.filemanager.shareEntries
import com.connor.filemanager.shareableEntries
import com.connor.filemanager.stageForOpen
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.connor.filemanager.AppViewModel
import com.connor.filemanager.DialogState
import com.connor.filemanager.fs.Location
import com.connor.filemanager.humanSize
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private val WIDE_BREAKPOINT = 700.dp

@Composable
fun FilesApp(vm: AppViewModel) {
    val ui by vm.ui.collectAsState()
    val snackbarHost = remember { SnackbarHostState() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val storageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { vm.setStorageGranted() }

    val legacyStorageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { vm.setStorageGranted() }

    // Ask for storage access once when missing. All Files Access is a
    // system settings screen on API 30+; older versions have no such
    // screen and grant the legacy runtime permissions instead.
    LaunchedEffect(ui.storagePermissionMissing) {
        if (ui.storagePermissionMissing) {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:${context.packageName}"),
                )
                runCatching { storageLauncher.launch(intent) }
            } else {
                legacyStorageLauncher.launch(com.connor.filemanager.StorageAccess.legacyPermissions)
            }
        }
    }

    // Snackbar text from view model.
    LaunchedEffect(Unit) {
        vm.ui.collectLatest { state ->
            state.snackbar?.let {
                snackbarHost.showSnackbar(it, withDismissAction = true)
                vm.snackbarShown()
            }
        }
    }

    // Refresh both panels whenever the app returns to the foreground (app
    // switch, home screen, lock screen, etc.) so folder contents are never
    // stale. The first ON_RESUME is skipped: the view model already lists
    // both panels at startup.
    // Playback is in-app only: ON_STOP (home screen, app switch, screen off)
    // pauses the mini player. ON_PAUSE is intentionally not used, in-app
    // dialogs and the share sheet must not interrupt playback.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        var started = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    if (started) vm.refreshAll()
                    started = true
                }
                Lifecycle.Event.ON_STOP -> vm.player.pause()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val active = ui.activePanel
    val panel = ui.panels[active]
    val drawerState = rememberDrawerState(androidx.compose.material3.DrawerValue.Closed)
    val playerUi by vm.player.state.collectAsState()
    var playerSheetOpen by remember { mutableStateOf(false) }

    // Back: close wizard/drawer, else navigate the active panel up; exit only at a root.
    val backConsumed = ui.wizardOpen || drawerState.isOpen ||
        panel.location.path.isNotEmpty() && panel.location.path != "/"
    androidx.activity.compose.BackHandler(enabled = backConsumed) {
        when {
            ui.wizardOpen -> vm.closeWizard()
            drawerState.isOpen -> scope.launch { drawerState.close() }
            else -> vm.up(active)
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            AppDrawer(
                ui = ui,
                localFree = ui.localFree,
                localTotal = ui.localTotal,
                onOpenLocal = { vm.openLocal(); scope.launch { drawerState.close() } },
                onOpenConnection = { vm.openConnection(it); scope.launch { drawerState.close() } },
                onAddConnection = { vm.openWizard(); scope.launch { drawerState.close() } },
                onDeleteConnection = { vm.deleteConnection(it) },
                onClose = { scope.launch { drawerState.close() } },
            )
        },
    ) {
    // Hoisted around the Scaffold so the top bar and the content branch on
    // the same width (full window; equals the padded width on gesture nav).
    BoxWithConstraints {
        val wide = maxWidth >= WIDE_BREAKPOINT
        // Read the nav-bar inset HERE, outside the Scaffold: Scaffold
        // consumes it for its bottomBar slot, so reading it inside the
        // selection bar returned zero and the bar sat flush on the
        // gesture bar. Passed into every bottommost surface below.
        val navBottomInset = navigationBarBottomInset()
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHost) },
            topBar = {
                if (panel.selecting) {
                    SelectionTopBar(
                        count = panel.selection.size,
                        onClose = { vm.clearSelection(active) },
                        onSelectAll = { vm.selectAll(active) },
                        onInvert = { vm.invertSelection(active) },
                    )
                } else {
                    FilesTopBar(
                        title = folderTitle(vm, panel),
                        subtitle = countsSubtitle(panel),
                        sort = ui.sort,
                        onSort = { vm.setSort(it) },
                        onMenu = { scope.launch { drawerState.open() } },
                        onSelectAll = { vm.selectAll(active) },
                        onRefresh = { vm.refresh(active) },
                        onNewFolder = { vm.createFolder(active) },
                        onNewFile = { vm.createFile(active) },
                        onNewConnection = { vm.openWizard() },
                        // Two-pane only: bar background taps focus the pane on
                        // that side. Single-pane has no inactive pane to focus.
                        onPaneTap = if (wide) vm::setActive else null,
                    )
                }
            },
        floatingActionButton = {
            if (!panel.selecting) {
                val clip = ui.clipboard
                if (clip != null) {
                    Column(horizontalAlignment = Alignment.End) {
                        ClipboardChip(clip, onClear = { vm.clearClipboard() })
                        Spacer(Modifier.height(8.dp))
                        ExtendedFloatingActionButton(
                            onClick = { vm.paste(active) },
                            modifier = Modifier.semantics { contentDescription = "Paste" },
                            icon = { Icon(Icons.Filled.ContentPaste, null) },
                            text = { Text(if (clip.move) "Paste (move)" else "Paste") },
                        )
                    }
                } else {
                    FabSpeedDial(
                        onNewFolder = { vm.createFolder(active) },
                        onNewFile = { vm.createFile(active) },
                        onNewConnection = { vm.openWizard() },
                    )
                }
            }
        },
        bottomBar = {
            Column {
                if (panel.selecting) {
                    // Selection keeps the player visible, stacked above the
                    // action bar (Connor's pick over hiding it).
                    playerUi?.let { p ->
                        PlayerBar(
                            player = p,
                            onTogglePause = { vm.player.togglePause() },
                            onClose = { vm.player.stop(); playerSheetOpen = false },
                            onExpand = { playerSheetOpen = true },
                        )
                    }
                    SelectionBottomBar(
                        bottomInset = navBottomInset,
                        single = ui.panels[active].selection.size == 1,
                        canShare = shareableEntries(panel.location.connId, vm.selectedEntries(active)).isNotEmpty(),
                        canOpenWith = vm.selectedEntries(active).singleOrNull()?.let { !it.dir } == true,
                        onShare = { shareEntries(context, panel.location.connId, vm.selectedEntries(active)) },
                        onOpenWith = {
                            val entry = vm.selectedEntries(active).firstOrNull() ?: return@SelectionBottomBar
                            scope.launch {
                                val staged = stageForOpen(context, vm.registry, panel.location.connId, entry)
                                if (staged == null) {
                                    vm.snackbar("Can't download \"${entry.name}\"")
                                } else {
                                    vm.showOpenWith(entry, staged, mimeForFile(entry.name))
                                }
                            }
                        },
                        onCut = { vm.cut(active) },
                        onCopy = { vm.copy(active) },
                        onDelete = { vm.confirmDelete(active) },
                        onRename = { vm.rename(active, vm.selectedEntries(active).firstOrNull() ?: return@SelectionBottomBar) },
                    )
                } else {
                    OpsOverlay(vm, bottomPadding = if (playerUi == null) navBottomInset + 8.dp else 0.dp)
                    playerUi?.let { p ->
                        PlayerBar(
                            player = p,
                            onTogglePause = { vm.player.togglePause() },
                            onClose = { vm.player.stop(); playerSheetOpen = false },
                            onExpand = { playerSheetOpen = true },
                            bottomPadding = navBottomInset + 8.dp,
                        )
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding)) {
            if (wide) {
                Row {
                    // Two-pane: the active pane's breadcrumb bar fills
                    // (Option A indicator); the pager below never passes
                    // showFocusedBar, so the folded bar is unchanged.
                    PanelView(vm, 0, Modifier.weight(1f), focused = active == 0, showFocusedBar = true)
                    VerticalDivider()
                    PanelView(vm, 1, Modifier.weight(1f), focused = active == 1, showFocusedBar = true)
                }
            } else {
                val pagerState = rememberPagerState(initialPage = 0) { 2 }
                LaunchedEffect(ui.activePanel) {
                    if (pagerState.currentPage != ui.activePanel) pagerState.scrollToPage(ui.activePanel)
                }
                LaunchedEffect(pagerState.currentPage) { vm.setActive(pagerState.currentPage) }
                Column {
                    HorizontalPager(state = pagerState, modifier = Modifier.weight(1f)) { page ->
                        PanelView(vm, page, Modifier.fillMaxSize(), focused = active == page)
                    }
                    PagerDots(
                        count = 2,
                        selected = pagerState.currentPage,
                        modifier = Modifier.align(Alignment.CenterHorizontally).padding(8.dp),
                    )
                }
            }
        }
        }
    }
    }

    when (val d = ui.dialog) {
        is DialogState.NewFolder -> NameDialog(
            title = "New folder", initial = "New folder", confirm = "Create",
            onDismiss = { vm.dismissDialog() },
            onConfirm = { vm.applyCreate(d.panel, it, folder = true) },
        )
        is DialogState.NewFile -> NameDialog(
            title = "New file", initial = "new.txt", confirm = "Create",
            onDismiss = { vm.dismissDialog() },
            onConfirm = { vm.applyCreate(d.panel, it, folder = false) },
        )
        is DialogState.Rename -> NameDialog(
            title = "Rename", initial = d.entry.name, confirm = "Rename",
            onDismiss = { vm.dismissDialog() },
            onConfirm = { vm.applyRename(d.panel, d.entry, it) },
        )
        is DialogState.ConfirmDelete -> ConfirmDialog(
            title = "Delete ${ui.panels[d.panel].selection.size} item(s)?",
            message = "Deleted items cannot be recovered.",
            onDismiss = { vm.dismissDialog() },
            onConfirm = { vm.deleteSelected(d.panel) },
        )
        is DialogState.TextViewer -> TextViewerDialog(
            entry = d.entry,
            registry = vm.registry,
            connId = ui.panels[d.panel].location.connId,
            onDismiss = { vm.dismissDialog() },
        )
        is DialogState.OpenWith -> OpenWithSheet(
            entry = d.entry,
            file = d.file,
            mime = d.mime,
            onDismiss = { vm.dismissDialog() },
        )
        null -> {}
    }

    if (ui.wizardOpen) {
        ConnectionWizard(
            onClose = { vm.closeWizard() },
            onSaveAndOpen = { conn, hostKey -> vm.saveAndOpen(conn, hostKey) },
        )
    }

    if (playerSheetOpen && playerUi != null) {
        val p = playerUi!!
        val entry = ui.panels.firstNotNullOfOrNull { panel ->
            panel.entries.firstOrNull { it.path == p.path }
        }
        PlayerSheet(
            player = p,
            pathFolder = Location.parentOf(p.path).ifEmpty { "/" },
            sizeLabel = entry?.let { humanSize(it.size) } ?: "",
            ext = p.name.substringAfterLast('.', ""),
            onDismiss = { playerSheetOpen = false },
            onSeek = { vm.player.seekTo(it) },
            onTogglePause = { vm.player.togglePause() },
        )
    }
}

@Composable
private fun folderTitle(vm: AppViewModel, panel: com.connor.filemanager.PanelState): String =
    if (panel.location.path.isEmpty() || panel.location.path == "/") vm.connectionName(panel.location.connId)
    else Location.nameOf(panel.location.path)

@Composable
private fun countsSubtitle(panel: com.connor.filemanager.PanelState): String {
    val folders = panel.entries.count { it.dir }
    val files = panel.entries.count { !it.dir }
    return when {
        panel.loading -> "Loading…"
        panel.error != null -> panel.error ?: ""
        folders == 0 && files == 0 -> "Empty"
        else -> buildString {
            append(if (folders == 1) "1 folder" else "$folders folders")
            if (files > 0) append(", ${if (files == 1) "1 file" else "$files files"}")
        }
    }
}

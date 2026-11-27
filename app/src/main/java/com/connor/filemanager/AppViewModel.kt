package com.connor.filemanager

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.media.AudioManager
import com.connor.filemanager.data.ConnectionsRepo
import com.connor.filemanager.data.PanelLocationsRepo
import com.connor.filemanager.data.SortPrefsRepo
import com.connor.filemanager.data.StoredConnection
import com.connor.filemanager.data.restoredLocations
import com.connor.filemanager.fs.FsEntry
import com.connor.filemanager.fs.FsRegistry
import com.connor.filemanager.fs.Location
import com.connor.filemanager.fs.SortOptions
import com.connor.filemanager.fs.sortedForDisplay
import com.connor.filemanager.ops.TransferEngine
import com.connor.filemanager.play.AndroidAudioFocus
import com.connor.filemanager.play.AndroidMediaEngine
import com.connor.filemanager.play.PlayerController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.IOException

data class PanelState(
    val location: Location,
    val entries: List<FsEntry> = emptyList(),
    val loading: Boolean = false,
    // True while a silent refresh (pull-to-refresh / on-resume) is in flight;
    // unlike `loading` it keeps the current list visible.
    val refreshing: Boolean = false,
    val error: String? = null,
    val selection: Set<String> = emptySet(),
) {
    val selecting: Boolean get() = selection.isNotEmpty()
}

data class Clipboard(
    val sourceConnId: String,
    val entries: List<FsEntry>,
    val move: Boolean,
)

data class UiState(
    val panels: List<PanelState> = listOf(
        PanelState(Location(Location.LOCAL_ID, "/")),
        PanelState(Location(Location.LOCAL_ID, "/")),
    ),
    val activePanel: Int = 0,
    val clipboard: Clipboard? = null,
    val drawerOpen: Boolean = false,
    val connections: List<StoredConnection> = emptyList(),
    val localFree: Long? = null,
    val localTotal: Long? = null,
    val snackbar: String? = null,
    val dialog: DialogState? = null,
    val wizardOpen: Boolean = false,
    val storagePermissionMissing: Boolean = false,
    val sort: SortOptions = SortOptions(),
)

sealed class DialogState {
    data class NewFolder(val panel: Int) : DialogState()
    data class NewFile(val panel: Int) : DialogState()
    data class Rename(val panel: Int, val entry: FsEntry) : DialogState()
    data class ConfirmDelete(val panel: Int) : DialogState()

    /** In-app viewer for a text file (local or remote, read over Fs). */
    data class TextViewer(val panel: Int, val entry: FsEntry) : DialogState()

    /** The "Open with" sheet. [file] is the staged local copy
     *  (remote entries are cached first); [mime] is the file's own type. */
    data class OpenWith(val entry: FsEntry, val file: java.io.File, val mime: String) : DialogState()
}

class AppViewModel(
    val registry: FsRegistry,
    val connections: ConnectionsRepo,
    val engine: TransferEngine,
    private val panelLocations: PanelLocationsRepo,
    private val sortPrefs: SortPrefsRepo,
    audio: AudioManager? = null,
) : ViewModel() {

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui

    /** In-app audio playback (mini player). Focus is optional so tests can
     *  construct the VM without an AudioManager. */
    val player = PlayerController(
        scope = viewModelScope,
        engine = AndroidMediaEngine(),
        focus = audio?.let { AndroidAudioFocus(it) },
        onError = { message -> snackbar(message) },
    )

    init {
        viewModelScope.launch {
            connections.connections().collect { conns ->
                conns.forEach { registry.ensureRegistered(it.id) }
                _ui.value = _ui.value.copy(connections = conns)
            }
        }
        viewModelScope.launch {
            // StatFs syscalls off the main thread (cold-start gardening):
            // this coroutine resumes on Main, and freeSpace/totalSpace
            // statvfs the filesystem synchronously.
            val (free, total) = withContext(Dispatchers.IO) {
                registry.local.freeSpace() to registry.local.totalSpace()
            }
            _ui.value = _ui.value.copy(localFree = free, localTotal = total)
        }
        viewModelScope.launch {
            // Restore each pane's last folder across app restarts. Locations
            // pointing at since-deleted connections fall back to local root.
            // Legacy blank SFTP paths (saved before locations were absolute)
            // canonicalize to the connection's home so Up works above it.
            val saved = runCatching { panelLocations.load() }.getOrDefault(emptyList())
            val connIds = connections.current().map { it.id }.toSet()
            val sort = runCatching { sortPrefs.load() }.getOrDefault(SortOptions())
            val restored = restoredLocations(saved, connIds).map { loc ->
                if (loc.connId == Location.LOCAL_ID || loc.path.isNotEmpty()) loc
                else runCatching { startLocation(loc.connId) }.getOrDefault(loc)
            }
            _ui.value = _ui.value.copy(
                panels = restored.map { PanelState(it) },
                sort = sort,
            )
            refresh(0)
            refresh(1)
        }
        checkStoragePermission()
    }

    fun checkStoragePermission() {
        val granted = android.os.Environment.isExternalStorageManager()
        _ui.value = _ui.value.copy(storagePermissionMissing = !granted)
    }

    fun setStorageGranted() {
        checkStoragePermission()
        refresh(0); refresh(1)
    }

    // ---- panel navigation ----

    /** Absolute location to open a connection at. SFTP opens in the server's
     *  home, canonicalized to an absolute path once per connection so Up and
     *  the breadcrumbs can walk above the home up to "/"; local stays at the
     *  storage root. Falls back to the legacy blank home path when the home
     *  can't be resolved, SftpFs still translates blank, so the panel shows
     *  the list error exactly as before. */
    private suspend fun startLocation(connId: String): Location = when (connId) {
        Location.LOCAL_ID -> Location(connId, "/")
        else -> try {
            registry.ensureRegistered(connId)
            val folder = registry.get(connId).startFolder()
            homeByConn[connId] = folder
            Location(connId, folder)
        } catch (e: Exception) {
            Location(connId, "")
        }
    }

    /** Canonical absolute home per connection, for crumb targets: the
     *  connection-name crumb navigates HERE (not to the legacy blank path,
     *  which renders as a bare SRV-E2E-only breadcrumb with the connection
     *  name as title). "" = home unresolved (server unreachable), same
     *  rendering as before the absolutization. */
    private val homeByConn = mutableMapOf<String, String>()

    fun homeTarget(connId: String): String = when (connId) {
        Location.LOCAL_ID -> "/"
        else -> homeByConn[connId] ?: ""
    }

    /**
     * Reload a panel's folder. [showLoading] swaps the list for a spinner
     * (button-driven refreshes); silent refreshes (pull-to-refresh, on-resume)
     * keep the current contents visible until the fresh list arrives.
     *
     * [minIndicatorMs] keeps `refreshing` true for at least that long.
     * PullToRefreshBox only retracts its arrow when recomposition observes
     * isRefreshing flip back to false; a silent refresh of a fast local
     * folder completes inside one frame, the true phase is never composed,
     * and the arrow parks on screen forever. Holding it briefly both fixes
     * that and gives the user a visible confirmation of the refresh.
     */
    fun refresh(panel: Int, showLoading: Boolean = true, minIndicatorMs: Long = 0) {
        val p = _ui.value.panels[panel]
        viewModelScope.launch {
            val startedAt = System.currentTimeMillis()
            setPanel(panel) {
                it.copy(
                    loading = showLoading,
                    refreshing = true,
                    // A silent retry keeps the old error until the outcome is known.
                    error = if (showLoading) null else it.error,
                )
            }
            try {
                // Filesystem work off the main thread (cold-start
                // gardening): this coroutine resumes on Main, and
                // LocalFs.list stats every entry it returns.
                val entries = withContext(Dispatchers.IO) {
                    registry.ensureRegistered(p.location.connId)
                    registry.get(p.location.connId).list(p.location.path)
                }
                    // Hidden files (dotfiles) stay hidden; no view toggle yet.
                    .filterNot { it.name.startsWith(".") }
                    .sortedForDisplay(_ui.value.sort)
                // Drop selections that no longer exist.
                val alive = entries.map { it.path }.toSet()
                setPanel(panel) {
                    it.copy(
                        entries = entries,
                        loading = false,
                        error = null,
                        selection = it.selection.intersect(alive),
                    )
                }
            } catch (e: Exception) {
                setPanel(panel) {
                    it.copy(loading = false, error = e.message ?: e.javaClass.simpleName)
                }
            }
            val elapsed = System.currentTimeMillis() - startedAt
            if (minIndicatorMs > elapsed) delay(minIndicatorMs - elapsed)
            setPanel(panel) { it.copy(refreshing = false) }
        }
    }

    /** Refresh every panel; silent so coming back to the app doesn't flash spinners. */
    fun refreshAll(showLoading: Boolean = false) {
        refresh(0, showLoading)
        refresh(1, showLoading)
    }

    fun navigate(panel: Int, location: Location) {
        setPanel(panel) { it.copy(location = location, selection = emptySet(), error = null) }
        persistLocations()
        refresh(panel)
    }

    fun up(panel: Int) {
        val loc = _ui.value.panels[panel].location
        navigate(panel, loc.copy(path = Location.parentOf(loc.path)))
    }

    fun setActive(panel: Int) {
        _ui.value = _ui.value.copy(activePanel = panel)
    }

    private fun setPanel(panel: Int, transform: (PanelState) -> PanelState) {
        _ui.value = _ui.value.copy(
            panels = _ui.value.panels.mapIndexed { i, p -> if (i == panel) transform(p) else p }
        )
    }

    private fun persistLocations() {
        viewModelScope.launch {
            runCatching { panelLocations.save(_ui.value.panels.map { it.location }) }
        }
    }

    /** Change the sort order, re-sorting both panels in place (no refetch). */
    fun setSort(options: SortOptions) {
        _ui.value = _ui.value.copy(
            sort = options,
            panels = _ui.value.panels.map { it.copy(entries = it.entries.sortedForDisplay(options)) },
        )
        viewModelScope.launch { runCatching { sortPrefs.save(options) } }
    }

    // ---- selection ----

    fun toggleSelect(panel: Int, path: String) {
        setPanel(panel) {
            it.copy(selection = if (path in it.selection) it.selection - path else it.selection + path)
        }
        setActive(panel)
    }

    fun selectAll(panel: Int) {
        setPanel(panel) { it.copy(selection = it.entries.map { e -> e.path }.toSet()) }
        setActive(panel)
    }

    fun invertSelection(panel: Int) {
        setPanel(panel) {
            it.copy(selection = it.entries.map { e -> e.path }.toSet() - it.selection)
        }
        setActive(panel)
    }

    fun clearSelection(panel: Int) {
        setPanel(panel) { it.copy(selection = emptySet()) }
    }

    fun selectedEntries(panel: Int): List<FsEntry> {
        val p = _ui.value.panels[panel]
        return p.entries.filter { it.path in p.selection }
    }

    // ---- clipboard ----

    fun cut(panel: Int) {
        val entries = selectedEntries(panel)
        if (entries.isEmpty()) return
        _ui.value = _ui.value.copy(
            clipboard = Clipboard(_ui.value.panels[panel].location.connId, entries, move = true),
        )
        clearSelection(panel)
    }

    fun copy(panel: Int) {
        val entries = selectedEntries(panel)
        if (entries.isEmpty()) return
        _ui.value = _ui.value.copy(
            clipboard = Clipboard(_ui.value.panels[panel].location.connId, entries, move = false),
        )
        clearSelection(panel)
    }

    fun clearClipboard() {
        _ui.value = _ui.value.copy(clipboard = null)
    }

    fun paste(panel: Int) {
        val clip = _ui.value.clipboard ?: return
        val destLoc = _ui.value.panels[panel].location
        viewModelScope.launch {
            try {
                registry.ensureRegistered(destLoc.connId)
                val sourceFs = registry.get(clip.sourceConnId)
                val destFs = registry.get(destLoc.connId)
                engine.transfer(sourceFs, destFs, clip.entries, destLoc.path, clip.move) { err ->
                    if (err != null) snackbar("${if (clip.move) "Move" else "Copy"} failed: $err")
                    else {
                        snackbar(
                            "${if (clip.move) "Moved" else "Copied"} ${clip.entries.size} item(s)"
                        )
                        // A successful move removed the sources; the player
                        // can't keep playing a file that no longer exists.
                        if (clip.move) player.stopIfPlaying(clip.entries.map { it.path })
                        _ui.value = _ui.value.copy(clipboard = null)
                    }
                    refresh(panel)
                    // The other panel may be showing the source (or dest) folder.
                    refresh(1 - panel)
                }
            } catch (e: Exception) {
                snackbar(e.message ?: "Paste failed")
            }
        }
    }

    // ---- destructive / create ops ----

    fun confirmDelete(panel: Int) {
        if (selectedEntries(panel).isEmpty()) return
        _ui.value = _ui.value.copy(dialog = DialogState.ConfirmDelete(panel))
    }

    fun deleteSelected(panel: Int) {
        val entries = selectedEntries(panel)
        _ui.value = _ui.value.copy(dialog = null)
        clearSelection(panel)
        if (entries.isEmpty()) return
        val loc = _ui.value.panels[panel].location
        viewModelScope.launch {
            val fs = try {
                registry.get(loc.connId)
            } catch (e: Exception) {
                snackbar(e.message ?: "Unknown storage"); return@launch
            }
            engine.delete(fs, entries) { err ->
                if (err != null) snackbar("Delete failed: $err") else {
                    snackbar("Deleted ${entries.size} item(s)")
                    // Deleted files can't keep playing.
                    player.stopIfPlaying(entries.map { it.path })
                }
                refresh(panel)
            }
        }
    }

    fun rename(panel: Int, entry: FsEntry) {
        _ui.value = _ui.value.copy(dialog = DialogState.Rename(panel, entry))
    }

    fun applyRename(panel: Int, entry: FsEntry, newName: String) {
        _ui.value = _ui.value.copy(dialog = null)
        if (newName.isBlank() || newName == entry.name) return
        viewModelScope.launch {
            try {
                val loc = _ui.value.panels[panel].location
                registry.ensureRegistered(loc.connId)
                registry.get(loc.connId).rename(entry, newName)
                // The playing track moved on disk; keep playback alive under
                // the new identity.
                val newPath = entry.path.substringBeforeLast('/') + "/" + newName
                player.onEntryRenamed(entry.path, newPath, newName)
                refresh(panel)
            } catch (e: Exception) {
                snackbar("Rename failed: ${e.message}")
            }
        }
    }

    fun createFolder(panel: Int) {
        _ui.value = _ui.value.copy(dialog = DialogState.NewFolder(panel))
    }

    fun createFile(panel: Int) {
        _ui.value = _ui.value.copy(dialog = DialogState.NewFile(panel))
    }

    fun applyCreate(panel: Int, name: String, folder: Boolean) {
        _ui.value = _ui.value.copy(dialog = null)
        if (name.isBlank()) return
        viewModelScope.launch {
            try {
                val loc = _ui.value.panels[panel].location
                registry.ensureRegistered(loc.connId)
                val fs = registry.get(loc.connId)
                if (folder) fs.mkdir(loc.path, name) else fs.createFile(loc.path, name)
                snackbar("Created $name")
                refresh(panel)
            } catch (e: Exception) {
                snackbar("Create failed: ${e.message}")
            }
        }
    }

    // ---- connections ----

    fun openDrawer() {
        _ui.value = _ui.value.copy(drawerOpen = true)
    }

    fun closeDrawer() {
        _ui.value = _ui.value.copy(drawerOpen = false)
    }

    fun openWizard() {
        _ui.value = _ui.value.copy(drawerOpen = false, wizardOpen = true)
    }

    fun closeWizard() {
        _ui.value = _ui.value.copy(wizardOpen = false)
    }

    /** Called by the wizard after a successful test connect. */
    fun saveAndOpen(conn: StoredConnection, hostKey: String?) {
        viewModelScope.launch {
            val saved = if (hostKey != null) conn.copy(knownHostKey = hostKey) else conn
            connections.save(saved)
            registry.registerRemote(saved)
            // Surface the new connection immediately so breadcrumbs/drawer can
            // resolve its display name before the DataStore collector catches up.
            _ui.value = _ui.value.copy(
                connections = _ui.value.connections.filterNot { it.id == saved.id } + saved,
            )
            val panel = _ui.value.activePanel
            _ui.value = _ui.value.copy(wizardOpen = false)
            navigate(panel, startLocation(conn.id))
            snackbar("Connected to ${conn.name}")
        }
    }

    fun deleteConnection(id: String) {
        viewModelScope.launch {
            connections.delete(id)
            // If a panel shows this connection, fall back to local storage.
            _ui.value = _ui.value.copy(
                panels = _ui.value.panels.map {
                    if (it.location.connId == id) it.copy(location = Location(Location.LOCAL_ID, "/"))
                    else it
                },
            )
            persistLocations()
            refresh(0); refresh(1)
        }
    }

    fun openConnection(conn: StoredConnection) {
        val panel = _ui.value.activePanel
        _ui.value = _ui.value.copy(drawerOpen = false)
        viewModelScope.launch { navigate(panel, startLocation(conn.id)) }
    }

    fun openLocal() {
        val panel = _ui.value.activePanel
        _ui.value = _ui.value.copy(drawerOpen = false)
        navigate(panel, Location(Location.LOCAL_ID, "/"))
    }

    // ---- misc ----

    /** Route a tap to the in-app text viewer. */
    fun showTextViewer(panel: Int, entry: FsEntry) {
        setActive(panel)
        _ui.value = _ui.value.copy(dialog = DialogState.TextViewer(panel, entry))
    }

    /** Show the Open-with sheet for an already-staged file. */
    fun showOpenWith(entry: FsEntry, file: java.io.File, mime: String) {
        _ui.value = _ui.value.copy(dialog = DialogState.OpenWith(entry, file, mime))
    }

    fun snackbar(msg: String) {
        _ui.value = _ui.value.copy(snackbar = msg)
    }

    fun snackbarShown() {
        _ui.value = _ui.value.copy(snackbar = null)
    }

    fun dismissDialog() {
        _ui.value = _ui.value.copy(dialog = null)
    }

    fun connectionName(connId: String): String =
        if (connId == Location.LOCAL_ID) "Internal Memory"
        else _ui.value.connections.firstOrNull { it.id == connId }?.name ?: connId
}

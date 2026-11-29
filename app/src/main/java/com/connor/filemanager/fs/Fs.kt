package com.connor.filemanager.fs

/** A browsable filesystem location: a connection id plus an absolute path.
 *  [LOCAL_ID] is the reserved id for the device's internal storage. */
data class Location(val connId: String, val path: String) {
    fun child(name: String): Location = copy(path = joinPath(path, name))

    companion object {
        const val LOCAL_ID = "local"

        /** Joins [name] under [base]. Absolute [base]s ("/srv", "/") stay
         *  absolute (SFTP paths above and below the connection's home); an
         *  empty base is the legacy home-relative encoding for the SFTP home
         *  and joins relative. */
        fun joinPath(base: String, name: String): String = when {
            base.isEmpty() -> name
            base.endsWith("/") -> base + name
            else -> "$base/$name"
        }

        fun parentOf(path: String): String {
            if (path == "/") return "/"
            val p = path.trimEnd('/')
            if (p.isEmpty()) return ""
            val i = p.lastIndexOf('/')
            return when {
                i < 0 -> ""
                i == 0 -> if (p.startsWith("/")) "/" else ""
                else -> p.substring(0, i)
            }
        }

        fun nameOf(path: String): String = path.trimEnd('/').substringAfterLast('/')

        /** Text copied to the system clipboard when the current folder's
         *  breadcrumb segment is long-pressed: the folder's path exactly as
         *  the app uses it internally ([Location.path]), an absolute path
         *  on its filesystem, with no decoration added. */
        fun copyTextFor(location: Location): String = location.path
    }
}

/** One breadcrumb segment: [label] as shown in the bar, [targetPath] as
 *  the path tapping it navigates its pane to. */
data class Breadcrumb(val label: String, val targetPath: String)

/** Crumb-to-location mapping for a pane's breadcrumb bar, extracted from
 *  the composable so unit tests own it. The first crumb is the location
 *  itself: its label is the connection's display name and its target is
 *  the location's root ([homeTarget], the connection's canonical home:
 *  "/" for local, the absolute home for SFTP, "" when unresolved).
 *  Each following crumb is one path segment, targeting that ancestor
 *  folder. Absolute locations build targets from "/" so taps navigate
 *  to real absolute paths (SFTP parents above home); legacy
 *  home-relative paths keep joining from "". */
fun breadcrumbsFor(location: Location, connName: String, homeTarget: String): List<Breadcrumb> =
    buildList {
        add(Breadcrumb(connName, homeTarget))
        val path = location.path.trim('/')
        var acc = if (location.path.startsWith("/")) "/" else ""
        if (location.path.isNotEmpty() && location.path != "/") {
            for (seg in path.split('/').filter { it.isNotEmpty() }) {
                acc = Location.joinPath(acc, seg)
                add(Breadcrumb(seg, acc))
            }
        }
    }

/** One row in a file listing. [childCount] is non-null for directories when the
 *  filesystem can count children cheaply (local); null means unknown (remote).
 *  [ctimeMs] is the creation/birth time, best effort: 0 means unknown and falls
 *  back to [mtimeMs] when sorting (remote filesystems rarely expose it). */
data class FsEntry(
    val name: String,
    val path: String,
    val dir: Boolean,
    val size: Long,
    val mtimeMs: Long,
    val childCount: Int? = null,
    val ctimeMs: Long = 0,
) {
    /** Creation time for sorting; never 0 for a real entry. */
    val createdMs: Long get() = if (ctimeMs > 0) ctimeMs else mtimeMs
}

/** A browsable, mutable filesystem (local storage or a remote connection). */
interface Fs {
    /** Display name shown in the drawer and root breadcrumb. */
    val displayName: String

    suspend fun list(path: String): List<FsEntry>

    suspend fun mkdir(parent: String, name: String)

    suspend fun createFile(parent: String, name: String)

    suspend fun delete(entry: FsEntry)

    suspend fun rename(entry: FsEntry, newName: String)

    /** Move an entry to an exact absolute path within the SAME filesystem. */
    suspend fun renameTo(entry: FsEntry, destPath: String)

    suspend fun openRead(entry: FsEntry): java.io.InputStream

    /** Opens (creating or truncating) a file inside [dir]. */
    suspend fun openWrite(dir: String, name: String): java.io.OutputStream

    suspend fun exists(path: String, name: String): Boolean

    /** Free bytes on this filesystem, or null when unknown (remote). */
    suspend fun freeSpace(): Long?

    suspend fun totalSpace(): Long?

    /** The folder this filesystem opens in: the storage root ("/") for
     *  local, the server's absolute home path for SFTP, canonicalized so
     *  navigation can walk above the home folder up to "/". */
    suspend fun startFolder(): String = "/"
}

/** What to sort a folder's entries by. */
enum class SortField { NAME, MODIFIED, CREATED, SIZE }

/** User-selectable ordering of a folder listing. */
data class SortOptions(
    val field: SortField = SortField.NAME,
    val descending: Boolean = false,
    val foldersFirst: Boolean = true,
)

/** Sort a listing by [options]. Name ties keep a case-insensitive order so the
 *  list is stable regardless of the chosen field. */
fun List<FsEntry>.sortedForDisplay(options: SortOptions = SortOptions()): List<FsEntry> {
    val byField = when (options.field) {
        SortField.NAME -> compareBy<FsEntry> { it.name.lowercase() }
        SortField.MODIFIED -> compareBy<FsEntry> { it.mtimeMs }
        SortField.CREATED -> compareBy<FsEntry> { it.createdMs }
        SortField.SIZE -> compareBy<FsEntry> { it.size }
    }
    val ordered = if (options.descending) {
        // Reverse only the field, not the name tiebreak.
        when (options.field) {
            SortField.NAME -> compareByDescending<FsEntry> { it.name.lowercase() }
            SortField.MODIFIED -> compareByDescending<FsEntry> { it.mtimeMs }
            SortField.CREATED -> compareByDescending<FsEntry> { it.createdMs }
            SortField.SIZE -> compareByDescending<FsEntry> { it.size }
        }
    } else {
        byField
    }
    val full = ordered.thenBy { it.name.lowercase() }
    return if (options.foldersFirst) {
        sortedWith(compareByDescending<FsEntry> { it.dir }.then(full))
    } else {
        sortedWith(full)
    }
}

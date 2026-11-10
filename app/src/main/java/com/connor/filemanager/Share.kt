package com.connor.filemanager

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.connor.filemanager.fs.FsEntry
import com.connor.filemanager.fs.LocalFs
import com.connor.filemanager.fs.Location

/** Share support: hand selected files to the system share sheet via the
 *  chooser intent, using FileProvider content URIs (never raw file://) so
 *  the receiving app gets read access without storage permissions. */

/** The selected entries Share can actually ship: regular files on local
 *  storage. A directory has no single stream to hand to a receiving app,
 *  and remote (SFTP) files have no local path for the FileProvider to
 *  map, so both are excluded, a selection made only of them offers no
 *  Share action at all (matching how the bar conditionally hides Rename). */
fun shareableEntries(connId: String, selected: List<FsEntry>): List<FsEntry> =
    if (connId == Location.LOCAL_ID) selected.filterNot { it.dir } else emptyList()

/** Best-effort MIME type for a file name; unknown extensions fall back to
 *  the generic binary type so the share never carries an empty type. */
internal fun mimeForFile(name: String): String =
    MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
        ?: "application/octet-stream"

/** Common type for a multi-file share: the exact type when every file has
 *  the same one, else the shared category ("image/*"), else "*/*". */
internal fun commonMime(mimes: List<String>): String = when {
    mimes.isEmpty() -> "application/octet-stream"
    mimes.distinct().size == 1 -> mimes[0]
    mimes.map { it.substringBefore('/') }.distinct().size == 1 ->
        mimes[0].substringBefore('/') + "/*"
    else -> "*/*"
}

/** ACTION_SEND for one file, ACTION_SEND_MULTIPLE for several, always with
 *  FLAG_GRANT_READ_URI_PERMISSION so the target can read the stream. */
internal fun shareIntent(uris: List<Uri>, mime: String): Intent {
    val intent = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uris[0])
        }
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
    }
    return intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

/** Open the system share sheet for the selected entries. Directories and
 *  remote entries are dropped ([shareableEntries]); if nothing shareable
 *  remains this is a no-op (the UI hides Share in that case anyway). */
fun shareEntries(context: Context, connId: String, selected: List<FsEntry>) {
    val files = shareableEntries(connId, selected)
    if (files.isEmpty()) return
    val uris = files.map { entry ->
        FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            LocalFs.absFile(entry.path),
        )
    }
    val mime = if (files.size == 1) mimeForFile(files[0].name)
    else commonMime(files.map { mimeForFile(it.name) })
    val title = if (files.size == 1) files[0].name else "Share ${files.size} files"
    context.startActivity(Intent.createChooser(shareIntent(uris, mime), title))
}

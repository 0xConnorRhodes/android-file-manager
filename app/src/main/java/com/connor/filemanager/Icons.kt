package com.connor.filemanager

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.ui.graphics.vector.ImageVector
import com.connor.filemanager.fs.FsEntry

fun iconFor(entry: FsEntry): ImageVector = when {
    entry.dir -> Icons.Filled.Folder
    entry.name.endsWith(".zip") || entry.name.endsWith(".tar") ||
        entry.name.endsWith(".gz") || entry.name.endsWith(".7z") -> Icons.Filled.FolderZip
    entry.name.endsWith(".jpg") || entry.name.endsWith(".jpeg") ||
        entry.name.endsWith(".png") || entry.name.endsWith(".gif") ||
        entry.name.endsWith(".webp") -> Icons.Filled.Image
    entry.name.endsWith(".mp3") || entry.name.endsWith(".ogg") ||
        entry.name.endsWith(".flac") || entry.name.endsWith(".wav") ||
        entry.name.endsWith(".m4a") -> Icons.Filled.AudioFile
    entry.name.endsWith(".mp4") || entry.name.endsWith(".mkv") ||
        entry.name.endsWith(".avi") || entry.name.endsWith(".webm") -> Icons.Filled.VideoFile
    entry.name.endsWith(".txt") || entry.name.endsWith(".md") ||
        entry.name.endsWith(".json") || entry.name.endsWith(".kt") ||
        entry.name.endsWith(".java") || entry.name.endsWith(".py") ||
        entry.name.endsWith(".sh") || entry.name.endsWith(".xml") -> Icons.Filled.Description
    else -> Icons.Filled.InsertDriveFile
}

fun humanSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
    else -> "%.2f GB".format(bytes / 1024.0 / 1024.0 / 1024.0)
}

fun humanDate(ms: Long): String {
    if (ms <= 0) return ""
    val cal = java.util.Calendar.getInstance()
    cal.timeInMillis = ms
    return String.format("%04d-%02d-%02d", cal.get(java.util.Calendar.YEAR),
        cal.get(java.util.Calendar.MONTH) + 1, cal.get(java.util.Calendar.DAY_OF_MONTH))
}

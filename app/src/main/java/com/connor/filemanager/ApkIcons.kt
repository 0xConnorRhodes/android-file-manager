package com.connor.filemanager

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.core.graphics.drawable.toBitmap
import android.util.LruCache
import com.connor.filemanager.fs.FsEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Extracted app icons for local .apk files, cached by path+mtime.
 *  Keying on mtime means a replaced APK re-extracts instead of showing
 *  the stale icon. */
private val apkIconCache = LruCache<String, ImageBitmap>(128)

private fun apkIcon(context: Context, entry: FsEntry): ImageBitmap? {
    val key = "${entry.path}|${entry.mtimeMs}"
    apkIconCache.get(key)?.let { return it }
    val file = File(Environment.getExternalStorageDirectory(), entry.path.trimStart('/'))
    return try {
        val pm = context.packageManager
        val info = pm.getPackageArchiveInfo(file.absolutePath, 0) ?: return null
        val appInfo = info.applicationInfo ?: return null
        appInfo.sourceDir = file.absolutePath
        appInfo.publicSourceDir = file.absolutePath
        val drawable = appInfo.loadIcon(pm) ?: return null
        drawable.toBitmap().asImageBitmap().also { apkIconCache.put(key, it) }
    } catch (_: Exception) {
        null
    }
}

/** Full-bleed app icon for a local .apk entry; generic icon until extraction
 *  finishes (and forever for apks that fail to parse). */
@Composable
fun ApkIcon(entry: FsEntry, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(initialValue = null, entry.path, entry.mtimeMs) {
        value = withContext(Dispatchers.IO) { apkIcon(context, entry) }
    }
    val bmp = bitmap
    if (bmp != null) {
        Image(bitmap = bmp, contentDescription = entry.name, modifier = modifier)
    } else {
        Icon(
            iconFor(entry), null,
            tint = MaterialTheme.colorScheme.onSecondary,
        )
    }
}

/** Opens the system installer for a local .apk. Routes to the
 *  "install unknown apps" settings screen when sideloading isn't
 *  allowed yet; returns an error message or null. */
fun installApk(context: Context, entry: FsEntry): String? {
    val file = File(Environment.getExternalStorageDirectory(), entry.path.trimStart('/'))
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    if (!context.packageManager.canRequestPackageInstalls()) {
        return try {
            context.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}"),
                )
            )
            "Allow installs, then tap the apk again"
        } catch (e: Exception) {
            "Can't open install settings: ${e.message}"
        }
    }
    return try {
        context.startActivity(
            Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        )
        null
    } catch (e: Exception) {
        "Install failed: ${e.message}"
    }
}

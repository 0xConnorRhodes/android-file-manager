package com.connor.filemanager

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat

/**
 * Whether the app can fully manage shared storage on this device.
 *
 * Android 11 (API 30) and later: All Files Access, reported by
 * [Environment.isExternalStorageManager]. Earlier versions have no such
 * mode; the legacy runtime permissions are the equivalent grant. The
 * manifest caps those permissions at API 29 and requests legacy storage
 * behaviour, so plain file paths keep working on those versions.
 */
object StorageAccess {

    val legacyPermissions: Array<String> = arrayOf(
        Manifest.permission.READ_EXTERNAL_STORAGE,
        Manifest.permission.WRITE_EXTERNAL_STORAGE,
    )

    fun hasAccess(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            legacyPermissions.all { permission ->
                ContextCompat.checkSelfPermission(context, permission) ==
                    PackageManager.PERMISSION_GRANTED
            }
        }
}

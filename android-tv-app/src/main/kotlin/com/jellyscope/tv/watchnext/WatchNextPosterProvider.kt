// SPDX-License-Identifier: MPL-2.0

package com.jellyscope.tv.watchnext

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.ParcelFileDescriptor
import android.os.Process
import java.io.FileNotFoundException

class WatchNextPosterProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String = POSTER_MIME_TYPE

    override fun openFile(
        uri: Uri,
        mode: String,
    ): ParcelFileDescriptor {
        if (mode != READ_MODE) {
            throw FileNotFoundException("Watch Next posters are read-only")
        }

        val providerContext = context ?: throw FileNotFoundException("Watch Next poster provider unavailable")
        val callerUid = Binder.getCallingUid()
        if (callerUid != Process.myUid()) {
            val identity = Binder.clearCallingIdentity()
            try {
                if (providerContext.packageManager.defaultHomeUid() != callerUid) {
                    throw SecurityException("Watch Next poster access denied")
                }
            } finally {
                Binder.restoreCallingIdentity(identity)
            }
        }
        val file =
            WatchNextContract.posterFileForUri(providerContext, uri)
                ?: throw FileNotFoundException("Watch Next poster path unavailable")

        if (!file.exists() || file.length() <= 0L) {
            throw FileNotFoundException("Watch Next poster unavailable")
        }

        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun insert(
        uri: Uri,
        values: ContentValues?,
    ): Uri? = null

    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}

private fun PackageManager.defaultHomeUid(): Int? {
    val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    val flags = PackageManager.MATCH_DEFAULT_ONLY
    val resolved = resolveActivity(home, flags)?.activityInfo ?: return null
    if (resolved.packageName.isNullOrBlank() || resolved.name.isNullOrBlank()) return null
    // Without a selection Android can resolve to a chooser outside the HOME candidates.
    val matchesHome =
        queryIntentActivities(home, flags).any { candidate ->
            val activity = candidate.activityInfo
            activity != null && activity.packageName == resolved.packageName && activity.name == resolved.name
        }
    if (!matchesHome) return null
    return try {
        getPackageUid(resolved.packageName, 0)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }
}

private const val POSTER_MIME_TYPE = "image/jpeg"
private const val READ_MODE = "r"

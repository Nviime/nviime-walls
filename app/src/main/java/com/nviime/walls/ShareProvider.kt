package com.nviime.walls

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * Serves wallpaper files for ACTION_SEND sharing.
 * URIs: content://com.nviime.walls.files/files/<name>  (uploads in filesDir/wallpapers)
 *       content://com.nviime.walls.files/cache/<name>  (seed copies in cacheDir/share)
 *       content://com.nviime.walls.files/updates/<name> (downloaded update APK
 *                                                          in cacheDir/updates)
 * Not exported; access is granted per-URI via FLAG_GRANT_READ_URI_PERMISSION.
 */
class ShareProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    private fun resolve(uri: Uri): File {
        val ctx = context ?: throw FileNotFoundException("No context")
        val segments = uri.pathSegments
        if (segments.size != 2) throw FileNotFoundException("Bad uri: $uri")
        val name = File(segments[1]).name // strip any traversal
        if (name.isEmpty()) throw FileNotFoundException("Bad name")
        val dir = when (segments[0]) {
            "files" -> File(ctx.filesDir, "wallpapers")
            "cache" -> File(ctx.cacheDir, "share")
            "updates" -> File(ctx.cacheDir, "updates")
            else -> throw FileNotFoundException("Bad segment: ${segments[0]}")
        }
        val file = File(dir, name)
        if (!file.isFile) throw FileNotFoundException("Not found: $name")
        return file
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Read-only provider")
        return ParcelFileDescriptor.open(resolve(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String {
        return try {
            Backend.mimeFor(resolve(uri).name)
        } catch (e: Exception) {
            "image/jpeg"
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        val file = try {
            resolve(uri)
        } catch (e: Exception) {
            return null
        }
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols)
        val row = arrayOfNulls<Any>(cols.size)
        for (i in cols.indices) {
            row[i] = when (cols[i]) {
                OpenableColumns.DISPLAY_NAME -> file.name
                OpenableColumns.SIZE -> file.length()
                else -> null
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
}

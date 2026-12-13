package com.arbdevai.webclone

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
 * Penyaji file APK pembaruan ke installer sistem, pengganti
 * androidx FileProvider (proyek ini sengaja tanpa dependensi
 * AndroidX di source set main; GeckoView membawa AndroidX transitif
 * hanya untuk flavor gecko).
 *
 * Keamanan: provider tidak diekspor, hanya melayani file .apk di
 * cacheDir/updates milik app sendiri, dan akses diberikan per-URI
 * lewat FLAG_GRANT_READ_URI_PERMISSION saat installer dibuka.
 * Path dibatasi di res/xml/update_file_paths.xml (cache-path
 * updates/) dan dicek ulang di sini dengan canonical path.
 */
class UpdateFileProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String =
        "application/vnd.android.package-archive"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("mode $mode")
        val file = resolve(uri) ?: throw FileNotFoundException("$uri")
        return ParcelFileDescriptor.open(
            file,
            ParcelFileDescriptor.MODE_READ_ONLY,
        )
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val file = resolve(uri) ?: return null
        val columns = projection ?: arrayOf(
            OpenableColumns.DISPLAY_NAME,
            OpenableColumns.SIZE,
        )
        val cursor = MatrixCursor(columns)
        val row = columns.map { column ->
            when (column) {
                OpenableColumns.DISPLAY_NAME -> file.name
                OpenableColumns.SIZE -> file.length()
                else -> null
            }
        }.toTypedArray()
        cursor.addRow(row)
        return cursor
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException("read-only")

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = throw UnsupportedOperationException("read-only")

    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = throw UnsupportedOperationException("read-only")

    /** Hanya file .apk langsung di cacheDir/updates, tanpa traversal. */
    private fun resolve(uri: Uri): File? {
        val context = context ?: return null
        val name = uri.lastPathSegment ?: return null
        if (name.contains('/') || name.contains('\\') ||
            !name.endsWith(".apk")
        ) {
            return null
        }
        val dir = File(context.cacheDir, "updates")
        val file = File(dir, name)
        val canonicalDir = dir.canonicalPath
        if (!file.canonicalPath.startsWith(canonicalDir + File.separator)) {
            return null
        }
        return if (file.isFile) file else null
    }
}

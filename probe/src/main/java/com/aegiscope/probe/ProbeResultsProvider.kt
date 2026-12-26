package com.aegiscope.probe

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri

class ProbeResultsProvider : ContentProvider() {
    override fun onCreate(): Boolean = true
    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor {
        val prefs = requireNotNull(context).getSharedPreferences("probe", 0)
        return MatrixCursor(arrayOf("done", "dns", "tcp", "udp", "https", "errors", "run_id")).apply {
            addRow(arrayOf(
                if (prefs.getBoolean("done", false)) 1 else 0,
                if (prefs.getBoolean("dns", false)) 1 else 0,
                if (prefs.getBoolean("tcp", false)) 1 else 0,
                if (prefs.getBoolean("udp", false)) 1 else 0,
                if (prefs.getBoolean("https", false)) 1 else 0,
                prefs.getString("errors", "") ?: "",
                prefs.getString("run_id", "") ?: ""
            ))
        }
    }
    override fun getType(uri: Uri): String = "vnd.android.cursor.item/vnd.com.aegiscope.probe.result"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
}

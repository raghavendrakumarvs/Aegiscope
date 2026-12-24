package com.aegiscope.android

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local-only diagnostics for VPN lifecycle and forwarding failures.
 * Does not record packet contents, DNS names, destination addresses or app names.
 */
object MonitorDiagnostics {
    const val FILE_NAME = "monitor-diagnostics.log"
    private const val MAX_BYTES = 512 * 1024
    private val lock = Any()

    fun record(context: Context, message: String) {
        synchronized(lock) {
            try {
                val file = File(context.applicationContext.filesDir, FILE_NAME)
                if (file.exists() && file.length() > MAX_BYTES) {
                    val previous = file.readLines().takeLast(500)
                    file.writeText(previous.joinToString(separator = "\n", postfix = "\n"))
                }
                val timestamp = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).format(Date())
                file.appendText("$timestamp $message\n")
            } catch (_: Exception) {
                // Diagnostics must never interrupt VPN forwarding or shutdown.
            }
        }
    }
}

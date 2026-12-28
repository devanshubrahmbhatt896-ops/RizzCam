package com.twinframe.dualcam.core.media

import android.content.Context
import java.io.File

/**
 * Where recordings wait until they are exported. Android empties the cache directory without asking
 * when storage runs low, which long or high-resolution recordings can easily cause themselves, so
 * these files are kept in the app's private storage instead.
 */
object CaptureFiles {
    private var directory: File? = null

    @Synchronized
    fun directory(context: Context): File = directory ?: File(context.noBackupFilesDir, "captures").also {
        // Nothing can be in progress yet, so whatever is here was left by a process that was killed.
        it.deleteRecursively()
        it.mkdirs()
        directory = it
    }
}

package net.maxeo.casadoc.files

import android.content.ContentProviderClient
import android.content.Context
import android.media.MediaScannerConnection
import android.provider.MediaStore

/** Fa sapere ad Android che dei file sono nuovi, cambiati o tolti: se no non si vedono in Foto, nella Galleria e dal computer. */
object MediaScan {
    // Android lascia andare l'archivio un secondo dopo ogni segnalazione, e sulla 17 di prova quella dopo, arrivata in quel momento, chiudeva l'app:
    // con un collegamento sempre aperto non lo lascia mai. Quello leggero non chiude l'app se si ferma l'archivio
    @Volatile private var held: ContentProviderClient? = null

    fun scan(context: Context, paths: Array<String>, types: Array<out String?>? = null, done: MediaScannerConnection.OnScanCompletedListener? = null) {
        val app = context.applicationContext
        synchronized(this) {
            if (held == null) held = runCatching { app.contentResolver.acquireUnstableContentProviderClient(MediaStore.AUTHORITY) }.getOrNull()
        }
        MediaScannerConnection.scanFile(app, paths, types, done)
    }
}

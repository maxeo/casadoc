package net.maxeo.casadoc

import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.MediaStore.Audio.Media
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Le registrazioni della voce fatte nell'editor. Come le riprese della fotocamera: quelle di un progetto stanno fra i file del telefono, quelle di un Video
 * CasaDoc, che può essere protetto, entrano nel documento.
 */
internal class VoiceFiles(private val app: CasadocApp) {
    private val folder = File(app.filesDir, "shots/voice")

    /** Dove registrare: un file nostro, col nome che resterà. */
    fun create(): File {
        folder.mkdirs()
        val name = tr(R.string.voice_file, LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm.ss", Locale.ROOT)))
        return File(folder, "$name.m4a")
    }

    /** Mette [file] in Registrazioni/CasaDoc (Musica/CasaDoc prima di Android 12) e dice dov'è; se non ci riesce resta dov'è, e il progetto lo usa da lì. Bloccante. */
    fun publish(file: File): File {
        val resolver = app.contentResolver
        val into = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Environment.DIRECTORY_RECORDINGS else Environment.DIRECTORY_MUSIC
        val uri = try {
            checkNotNull(resolver.insert(Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), ContentValues().apply {
                put(Media.DISPLAY_NAME, file.name)
                put(Media.MIME_TYPE, "audio/mp4")
                put(Media.RELATIVE_PATH, "$into/CasaDoc/")
                put(Media.IS_PENDING, 1)
            }))
        } catch (e: Exception) {
            AppLog.error(TAG, LogEvent.RECORDING_SAVE, e)
            return file
        }
        try {
            checkNotNull(resolver.openOutputStream(uri, "w")).use { out -> file.inputStream().use { it.copyTo(out) } }
            resolver.update(uri, ContentValues().apply { put(Media.IS_PENDING, 0) }, null, null)
            @Suppress("DEPRECATION")
            val made = checkNotNull(resolver.query(uri, arrayOf(Media.DATA), null, null, null)).use {
                check(it.moveToFirst())
                File(it.getString(0))
            }
            check(made.length() == file.length())
            file.delete()
            return made
        } catch (e: Exception) {
            AppLog.error(TAG, LogEvent.RECORDING_SAVE, e)
            runCatching { resolver.delete(uri, null, null) }
            return file
        }
    }

    /** Butta una registrazione rifatta o annullata. */
    fun discard(file: File) {
        if (file.parentFile == folder) file.delete()
        else @Suppress("DEPRECATION") runCatching {
            app.contentResolver.delete(Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), "${Media.DATA} = ?", arrayOf(file.path))
        }
    }

    /** I [files] sono entrati nel loro documento: qui non servono più. */
    fun entered(files: Set<File>) {
        for (f in files) if (f.parentFile == folder) f.delete()
    }

    private companion object {
        const val TAG = "CasadocVoice"
    }
}

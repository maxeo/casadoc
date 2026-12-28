package net.maxeo.casadoc

import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.Dialogue
import net.maxeo.casadoc.format.DialogueVersion
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.format.clock
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.library.Document
import net.maxeo.casadoc.library.Library
import java.io.File

enum class ShareKind { CASADOC, TEXT, DIALOGUE, DATA, AUDIO, FILE }

/** Un file che si può dare a un'altra app o salvare: già pronto ([source]) o da scrivere adesso ([make]) da [document]. */
class ShareOption(
    val id: String,
    val kind: ShareKind,
    val label: UiText,
    val detail: UiText,
    val name: String,
    val mime: String,
    val source: File? = null,
    val document: String? = null,
    val make: ((File) -> Unit)? = null,
)

object ShareOptions {
    /** Le voci di un documento, il casadoc intero sempre per primo; [version] è il dialogo che si sta guardando. */
    fun of(library: Library, d: Document, version: DialogueVersion): List<ShareOption> {
        val title = d.manifest.title
        val inside = when {
            d.manifest.audio.isEmpty() && d.manifest.attachments.isEmpty() -> R.string.library_share_whole
            d.manifest.attachments.isEmpty() -> R.string.library_share_whole_recordings
            d.manifest.audio.isEmpty() -> R.string.library_share_whole_attachments
            else -> R.string.library_share_whole_both
        }
        val out = ArrayList<ShareOption>()
        out += ShareOption("casadoc", ShareKind.CASADOC, UiText(R.string.app_name), UiText(inside),
            Library.fileName(title, CasadocFormat.EXTENSION), CasadocFormat.MIME, document = d.id, make = { library.export(d.id, it) })
        // il testo di un video dice solo che cos'è
        d.text?.takeIf { it.isNotBlank() && d.manifest.kind != CasadocFormat.KIND_VIDEO }?.let { text ->
            out += ShareOption("text", ShareKind.TEXT, UiText(R.string.common_text), if (d.visit == null) UiText(R.string.library_share_text_only) else UiText(R.string.library_share_summary),
                Library.fileName(title, ".md"), "text/markdown", document = d.id, make = { it.writeText(text) })
        }
        d.visit?.let { visit ->
            val dialogue = Dialogue(d.manifest, visit)
            val versions = dialogue.versions()
            val v = version.takeIf { it in versions } ?: versions.firstOrNull() ?: return@let
            out += ShareOption("dialogue-text", ShareKind.DIALOGUE, UiText(R.string.library_share_dialogue_text, UiText(v.label)), UiText(R.string.library_share_dialogue_text_detail),
                Library.fileName("$title - ${tr(v.label)}", ".txt"), "text/plain", document = d.id, make = { it.writeText(dialogue.text(v)) })
            out += ShareOption("dialogue-json", ShareKind.DATA, UiText(R.string.library_share_dialogue_json, UiText(v.label)), UiText(R.string.library_share_dialogue_json_detail),
                Library.fileName("$title - ${tr(v.label)}", ".json"), "application/json", document = d.id, make = { it.writeText(dialogue.json(v)) })
        }
        for (a in d.manifest.audio) out += audio(d, a)
        return out
    }

    fun audio(d: Document, a: ManifestItem): ShareOption {
        val extension = a.file.substringAfterLast('.').lowercase()
        val mime = when (extension) { "webm" -> "audio/webm"; "ogg" -> "audio/ogg"; "m4a" -> "audio/mp4"; "wav" -> "audio/wav"; else -> "audio/mpeg" }
        val name = if (d.visit == null) a.title else "${d.manifest.title} - ${a.title}"
        return ShareOption("audio:${a.id}", ShareKind.AUDIO, UiText.plain(a.title), if (a.duration > 0) UiText(R.string.library_recording_length, clock(a.duration)) else UiText(R.string.common_recording),
            Library.fileName(name, ".$extension"), mime, source = d.file(a.file))
    }

    fun attachment(d: Document, a: ManifestItem): ShareOption {
        val extension = a.file.substringAfter('/').substringAfterLast('.', "")
        return ShareOption("attachment:${a.id}", ShareKind.FILE, UiText.plain(a.title), UiText(R.string.common_attachment), Library.fileName(a.title, if (extension.isEmpty()) "" else ".$extension"),
            a.type.ifEmpty { "application/octet-stream" }, source = d.file(a.file))
    }

    /** Un file del telefono, o tirato fuori da un archivio o da un'email. */
    fun inner(file: File) = ShareOption("$INNER${file.path}", ShareKind.FILE, UiText.plain(file.name), UiText(R.string.common_file), file.name,
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(FileTypes.extensionOf(file.name)) ?: FileTypes.mimeOf(file.name) ?: "application/octet-stream", source = file)

    /** Una voce dal suo id, anche dopo che l'app è stata ricreata mentre si sceglieva dove salvare. */
    fun find(library: Library, document: String, version: DialogueVersion, id: String): ShareOption? {
        if (id.startsWith(INNER)) return File(id.removePrefix(INNER)).takeIf { it.isFile }?.let(::inner)
        val d = library.open(document)
        return if (id.startsWith("attachment:")) d.manifest.attachments.firstOrNull { "attachment:${it.id}" == id }?.let { attachment(d, it) }
        else of(library, d, version).firstOrNull { it.id == id }
    }

    /** Un documento intero: il file, o il casadoc. */
    fun whole(library: Library, document: String, version: DialogueVersion): ShareOption = library.file(document)?.let(::inner) ?: of(library, library.open(document), version).first()

    /** La voce «Apri» di Condividi (activity-alias nel manifesto). */
    const val OPENER = "net.maxeo.casadoc.OpenShared"

    fun uri(context: Context, file: File, name: String): Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file, name)

    /** Vero se [uri] porta a un file dato da qui: alle altre app serve per leggerlo, non per rimandarlo indietro. */
    fun isOwn(context: Context, uri: Uri): Boolean = uri.authority?.substringAfterLast('@') == "${context.packageName}.files"

    /** Il file del telefono dietro un indirizzo dato da [uri], null se è di un'altra app o di una copia. */
    fun phoneFile(context: Context, uri: Uri): File? =
        uri.path?.takeIf { uri.authority == "${context.packageName}.files" && it.startsWith("/storage/") }?.let(::File)

    fun send(uri: Uri, mime: String, title: String): Intent = Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime)
        .putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_SUBJECT, title).apply { clipData = ClipData.newRawUri(null, uri) }
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)
        // Casadoc fra le app a cui mandarlo non serve: il documento è già qui
        .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName("net.maxeo.casadoc", MainActivity::class.java.name), ComponentName("net.maxeo.casadoc", OPENER)))

    fun sendAll(uris: List<Uri>, mime: String = CasadocFormat.MIME): Intent = Intent.createChooser(Intent(Intent.ACTION_SEND_MULTIPLE).setType(mime)
        .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        .apply { clipData = ClipData.newRawUri(null, uris.first()).also { c -> uris.drop(1).forEach { c.addItem(ClipData.Item(it)) } } }
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)
        .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName("net.maxeo.casadoc", MainActivity::class.java.name), ComponentName("net.maxeo.casadoc", OPENER)))

    /** Aprire con un'altra app: mai per pagine web, disegni SVG e programmi, che aprendosi farebbero qualcosa. */
    fun canOpen(a: ManifestItem): Boolean {
        val extension = a.file.substringAfterLast('.').lowercase()
        return a.type.lowercase() !in ACTIVE_TYPES && extension !in ACTIVE_EXTENSIONS
    }

    private const val INNER = "inner:"
    private val ACTIVE_TYPES = setOf("text/html", "application/xhtml+xml", "image/svg+xml", "application/vnd.android.package-archive",
        "application/javascript", "text/javascript", "text/xml", "application/xml")
    private val ACTIVE_EXTENSIONS = setOf("html", "htm", "xhtml", "xht", "svg", "apk", "apks", "js", "mhtml", "xml")
}

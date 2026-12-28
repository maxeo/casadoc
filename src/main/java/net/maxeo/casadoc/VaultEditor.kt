package net.maxeo.casadoc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.edit.EditableText
import net.maxeo.casadoc.edit.LineEndings
import net.maxeo.casadoc.edit.LiveText
import net.maxeo.casadoc.edit.TextMode
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.vault.UnsavedText
import net.maxeo.casadoc.vault.VaultDocuments

/**
 * Un testo della cassaforte che si scrive. Si salva da solo e direttamente cifrato: una bozza sul disco sarebbe in chiaro. [save] è bloccante e
 * si può chiamare anche mentre la cassaforte si chiude, finché le chiavi ci sono.
 */
class VaultEditor(val item: String, val title: String, private val documents: VaultDocuments, code: Boolean, names: Set<String> = emptySet(),
                  /** Le immagini che il testo può mostrare. */
                  val images: ((String) -> Content?)? = null, private val onChange: (VaultEditor) -> Unit) {
    enum class Saving { SAVED, PENDING, FAILED }

    private val path = documents.textPath(item)
    private val note = path.startsWith("${Library.CONTENT}/")
    private var original = EditableText.read(documents.read(item, path, if (note) CasadocFormat.MAX_TEXT_BYTES else EditableText.MAX_BYTES.toLong()))
    // un appunto è sempre Markdown, anche se il suo nome qui non si vede
    private val name = if (note) CasadocFormat.TEXT else path.substringAfterLast('/')

    // l'impronta del testo da cui si è partiti, o dell'ultimo scritto
    private var before = print()
    private fun print() = documents.store.item(item)[path]?.sha256

    var saving by mutableStateOf(Saving.SAVED)
        internal set

    val live = LineEndings.plain(original.text).let { text ->
        LiveText(text, name, note || net.maxeo.casadoc.edit.TextFiles.isMarkdown(name), if (note && text.length <= LiveText.MAX_LIVE) TextMode.LIVE else LiveText.modeOf(name, text.length, code), images = names) {
            saving = Saving.PENDING
            onChange(this)
        }
    }

    // con la codifica, il segno all'inizio e gli a capo che aveva
    private fun ready() = LineEndings.restore(original.text, live.text).let { it to original.encoding.encode(it) }

    /** Quello che non si è riusciti a scrivere, pronto per la prossima apertura. */
    @Synchronized fun unsaved() = UnsavedText(documents.store.id, item, before, ready().second.first)

    /** Scrive l'ultimo testo arrivato; se è uguale non fa niente. */
    @Synchronized fun save() {
        val (text, ready) = ready()
        val (bytes, encoding) = ready
        if (note && bytes.size > CasadocFormat.MAX_TEXT_BYTES) throw CasadocException(UiText(R.string.library_text_over_limit))
        documents.saveText(item, bytes)
        original = EditableText(text, encoding)
        before = print()
    }
}

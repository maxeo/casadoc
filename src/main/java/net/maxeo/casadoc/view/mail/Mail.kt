package net.maxeo.casadoc.view.mail

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.Instant

/** Un indirizzo di posta col nome di chi scrive, se c'è. */
class Address(val name: String, val address: String) {
    override fun toString() = when {
        name.isEmpty() || name.equals(address, ignoreCase = true) -> address.ifEmpty { name }
        address.isEmpty() -> name
        else -> "$name <$address>"
    }
}

/** Dei byte che stanno nel file e si leggono solo quando servono; [size] è quanto sono lunghi da decodificati, circa. */
class Content(val size: Long, val open: () -> InputStream) {
    /** I primi [limit] byte. */
    fun head(limit: Int): ByteArray = open().use { input ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (out.size() < limit) {
            val n = input.read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        out.toByteArray()
    }
}

/** Un allegato, o un'immagine del corpo quando ha un [id] (`cid:`) che il corpo richiama. */
class MailFile(val name: String, val type: String, val id: String, val content: Content)

/** Un pezzo di corpo: pagina web o testo semplice. Quasi sempre ce n'è uno solo. */
class BodyPart(val html: Boolean, val flowed: Boolean = false, val read: () -> Text) {
    class Text(val text: String, val cut: Boolean = false)
}

/** Un'email letta, da qualunque formato venga. */
class Mail(
    val subject: String,
    val from: List<Address>,
    val to: List<Address>,
    val cc: List<Address>,
    val bcc: List<Address>,
    val date: Instant?,
    val body: List<BodyPart>,
    files: List<MailFile>,
) {
    /** Le immagini che il corpo mostra da sé. */
    val images: List<MailFile>

    /** Tutto il resto, da aprire a parte. */
    val attachments: List<MailFile>

    init {
        // un'immagine col suo nome per il corpo, ma che il corpo non usa, si perderebbe: resta fra gli allegati
        val used = if (files.none { it.id.isNotEmpty() }) emptySet() else body.filter { it.html }.flatMap { MailHtml.contentIds(it.read().text) }.toSet()
        images = files.filter { it.id in used }
        attachments = files - images.toSet()
    }

    companion object {
        /** Quanto corpo si legge, in byte. */
        const val MAX_BODY = 4 shl 20
    }
}

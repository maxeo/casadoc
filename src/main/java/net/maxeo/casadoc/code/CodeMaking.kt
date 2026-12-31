package net.maxeo.casadoc.code

import com.google.zxing.oned.UPCEReader
import net.maxeo.casadoc.view.card.barcode.Barcode
import net.maxeo.casadoc.view.card.barcode.Ean
import net.maxeo.casadoc.view.card.barcode.Modules

/** Quello che si scrive in un codice da creare, e quali codici lo tengono. */
internal object CodeMaking {
    /** I tipi che tengono un testo; il primo è quello di base. */
    val TEXT = listOf(Barcode.QR, Barcode.AZTEC, Barcode.PDF417, Barcode.DATA_MATRIX, Barcode.CODE128, Barcode.CODE39, Barcode.ITF)
    val PRODUCT = listOf(Barcode.EAN13, Barcode.EAN8, Barcode.UPCA, Barcode.UPCE)
    /** Come si scelgono: quelli a due dimensioni e quelli di sole barre, a una. */
    val SQUARE = listOf(Barcode.QR, Barcode.AZTEC, Barcode.PDF417, Barcode.DATA_MATRIX)
    val BARS = listOf(Barcode.CODE128, Barcode.CODE39, Barcode.ITF) + PRODUCT

    /** Quante cifre ha il numero di un prodotto, quella di controllo compresa. */
    fun digits(code: Barcode) = when (code) {
        Barcode.EAN13 -> 13
        Barcode.EAN8, Barcode.UPCE -> 8
        else -> 12
    }

    fun label(code: Barcode) = CodeFormat.valueOf(code.name).label

    /**
     * I byte di [text] per [code]; null se ha caratteri che lì non si scrivono. QR li ha tutti (UTF-8); Aztec, PDF417 e Data Matrix per chi legge sono
     * ISO-8859-1, quindi accenti sì ed emoji no.
     */
    fun bytes(code: Barcode, text: String): ByteArray? = when (code) {
        Barcode.QR -> text.toByteArray(Charsets.UTF_8)
        Barcode.AZTEC, Barcode.PDF417, Barcode.DATA_MATRIX -> text.toByteArray(Charsets.ISO_8859_1).takeIf { Charsets.ISO_8859_1.newEncoder().canEncode(text) }
        else -> text.toByteArray(Charsets.US_ASCII).takeIf { Charsets.US_ASCII.newEncoder().canEncode(text) }
    }

    fun modules(code: Barcode, text: String): Modules? = bytes(code, text)?.let(code::modules)

    /** Quali codici di testo lo tengono. */
    fun fitting(text: String) = TEXT.filter { modules(it, text) != null }

    private fun escaped(v: String) = buildString {
        for (c in v) {
            if (c in "\\;,:\"") append('\\')
            append(c)
        }
    }

    /** La rete Wi-Fi nel formato che le fotocamere dei telefoni riconoscono. */
    fun wifi(name: String, password: String, open: Boolean, hidden: Boolean): String {
        val secret = if (open) "T:nopass;" else "T:WPA;"
        return "WIFI:${secret}S:${escaped(name)};" + (if (open) "" else "P:${escaped(password)};") + (if (hidden) "H:true;" else "") + ";"
    }

    private fun card(v: String) = buildString {
        for (c in v.replace("\r\n", "\n")) when (c) {
            '\\', ';', ',' -> append('\\').append(c)
            '\n' -> append("\\n")
            else -> append(c)
        }
    }

    /** Un biglietto da visita vCard 3.0. */
    fun contact(name: String, phone: String, email: String, company: String): String = buildString {
        append("BEGIN:VCARD\r\nVERSION:3.0\r\n")
        val words = name.trim()
        // il cognome è l'ultima parola: serve solo a chi ordina i contatti
        append("N:${card(words.substringAfterLast(' '))};${card(words.substringBeforeLast(' ', ""))};;;\r\n")
        append("FN:${card(words)}\r\n")
        if (phone.isNotBlank()) append("TEL:${card(phone.trim())}\r\n")
        if (email.isNotBlank()) append("EMAIL:${card(email.trim())}\r\n")
        if (company.isNotBlank()) append("ORG:${card(company.trim())}\r\n")
        append("END:VCARD")
    }

    sealed interface Number {
        /** Il numero intero, cifra di controllo compresa. */
        data class Ready(val digits: String) : Number
        /** La cifra scritta in fondo non torna. */
        data class Wrong(val expected: Int) : Number
        /** Mancano o avanzano cifre, o c'è altro. */
        data object Incomplete : Number
    }

    /** Il numero di un prodotto, scritto con o senza l'ultima cifra. */
    fun product(code: Barcode, typed: String): Number {
        val digits = typed.filterNot { it == ' ' || it == '-' }
        val length = digits(code)
        if (digits.any { it !in '0'..'9' } || digits.length < length - 1 || digits.length > length) return Number.Incomplete
        // un UPC-E è un UPC-A accorciato: comincia per 0 o 1, e la cifra di controllo è quella del numero lungo
        if (code == Barcode.UPCE && digits[0] !in "01") return Number.Incomplete
        val expected = Ean.check(if (code == Barcode.UPCE) UPCEReader.convertUPCEtoUPCA(digits.take(7) + "0").take(11) else digits.take(length - 1))
        if (digits.length == length && digits.last() - '0' != expected) return Number.Wrong(expected)
        return Number.Ready(digits.take(length - 1) + expected)
    }
}

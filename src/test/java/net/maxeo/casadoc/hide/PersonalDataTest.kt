package net.maxeo.casadoc.hide

import net.maxeo.casadoc.hide.DataKind.CARD
import net.maxeo.casadoc.hide.DataKind.EMAIL
import net.maxeo.casadoc.hide.DataKind.IBAN
import net.maxeo.casadoc.hide.DataKind.PHONE
import net.maxeo.casadoc.hide.DataKind.TAX_CODE
import net.maxeo.casadoc.ocr.OcrLayout
import net.maxeo.casadoc.ocr.OcrLine
import net.maxeo.casadoc.ocr.OcrWord
import net.maxeo.casadoc.pdf.Spot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Numeri e indirizzi inventati: le cifre di controllo tornano, ma non sono di nessuno. */
class PersonalDataTest {
    private fun word(text: String, x: Int, y: Int) = OcrWord(text, listOf(Spot(x.toFloat(), y.toFloat()), Spot(x + text.length * 10f, y.toFloat()), Spot(x + text.length * 10f, y + 20f), Spot(x.toFloat(), y + 20f)))

    private fun line(text: String, y: Int): OcrLine {
        var at = 100
        return OcrLine(text.split(' ').map { w -> word(w, at, y).also { at += (w.length + 1) * 10 } })
    }

    /** Quello che si trova in queste righe: che cos'è, e le parole coperte. */
    private fun found(vararg lines: String) = PersonalData.find(OcrLayout.ordered(lines.mapIndexed { i, t -> line(t, 100 + i * 30) }))
        .map { d -> d.kind to d.rows.joinToString("/") { r -> r.joinToString(" ") { it.text } } }

    private fun only(kind: DataKind, covered: String, vararg lines: String) = assertEquals(lines.joinToString("|"), listOf(kind to covered), found(*lines))
    private fun nothing(vararg lines: String) = assertEquals(lines.joinToString("|"), emptyList<Any>(), found(*lines))

    @Test fun italianPhones() {
        for (n in listOf("+39 333 1234567", "+393331234567", "0039 333 1234567", "333 1234567", "333 123 4567", "3331234567", "333-1234567", "333.123.45.67", "333/1234567",
            "02 12345678", "06/1234567", "0212345678", "(02) 1234 5678", "011 123 4567", "800 123456")) only(PHONE, n, n)
        only(PHONE, "333 1234567", "Chiama il 333 1234567 dopo cena")
        only(PHONE, "+39 02 1234567", "Tel. +39 02 1234567 int. 4")
        only(PHONE, "123456", "Tel. 123456")
    }

    @Test fun foreignPhones() {
        for (n in listOf("+1 (415) 555-2671", "(415) 555-2671", "415-555-2671", "1-415-555-2671", "+44 20 7946 0958", "020 7946 0958", "+49 30 901820", "030/901820", "+33 1 23 45 67 89", "01 23 45 67 89",
            "06.12.34.56.78", "+34 612 34 56 78", "612 34 56 78", "+55 11 91234-5678", "(11) 91234-5678", "+81 90-1234-5678", "090-1234-5678", "138 1234 5678", "13812345678", "010-1234-5678", "+86 138 1234 5678")) only(PHONE, n, n)
        only(PHONE, "０９０-１２３４-５６７８", "電話 ０９０-１２３４-５６７８")
    }

    @Test fun numbersReadWithLettersInside() {
        only(PHONE, "333 12345O7", "333 12345O7")
        only(PHONE, "02 1234I678", "02 1234I678")
    }

    @Test fun twoPhonesOnTheSameLine() = assertEquals(listOf(PHONE to "333 1234567", PHONE to "02 12345678"), found("333 1234567 02 12345678"))

    @Test fun closeNumbersAreAllCovered() {
        assertEquals(listOf(PHONE to "+39 02 12345678", PHONE to "333 1234567"), found("consumo +39 02 12345678 333 1234567 documento"))
        assertEquals(listOf(PHONE to "+39 06 1234567 02", PHONE to "12345678"), found("+39 06 1234567 02 12345678"))
        only(PHONE, "333 12344567", "333 12344567")
    }

    @Test fun notPhones() {
        for (t in listOf("12/03/2024", "01.02.2024", "01/02/2024 10:30", "10:30 01/02/2024 1234", "2024-01-02", "08.30-12.30", "Orario 08.30 - 12.30 15.00 - 19.30", "1.234,56", "€ 0,12345678", "350.000.000", "1.250.000.000",
            "00184 Roma", "P.IVA 01234567890", "Partita IVA: 01234567890", "Fattura n. 0123456789", "AB3331234567", "3331234567,50", "333 1234567 €", "Totale 45 12 8", "0000000000", "2023 2024 2025", "ISBN 978-88-06-12345-6"))
            nothing(t)
    }

    @Test fun emails() {
        for (e in listOf("mario.rossi@example.com", "m@x.co", "MARIO_ROSSI+casa@posta.example.com", "luca-b@sotto.dominio.co.uk", "josé@ejemplo.es")) only(EMAIL, e, e)
        only(EMAIL, "mario.rossi @example.com", "Scrivi a mario.rossi @example.com")
        only(EMAIL, "mario.rossi@ example.com", "mario.rossi@ example.com")
        only(EMAIL, "mario. rossi@example. com", "Email: mario. rossi@example. com")
        // il riconoscimento attacca la parola prima: si copre anche lei
        only(EMAIL, "Email:mario@example.com", "Email:mario@example.com grazie")
        // come li legge davvero il riconoscimento: spezzati, o con un'altra cosa al posto della chiocciola
        only(EMAIL, "MARIO@EXAMP LE.COM", "MARIO@EXAMP LE.COM")
        only(EMAIL, "info@s tudio-verdi. example . net", "info@s tudio-verdi. example . net")
        only(EMAIL, "g.bianchi840pos ta.example . com", "g.bianchi840pos ta.example . com")
        only(EMAIL, "mario.rossiQexample.com", "mario.rossiQexample.com")
        only(EMAIL, "mario@casa", "mario@casa")
        only(EMAIL, "mario.rossi (@example.com", "a mario.rossi (@example.com")
        nothing("esempio2030.it", "dal 2020 al 2030. grazie", "Totale 10 euro. grazie", "10euro. grazie", "uso macOs. ciao")
        nothing("www.esempio.it", "Ci vediamo @ casa", "@mario", "© 2024 Esempio S.r.l.")
    }

    @Test fun ibans() {
        for (i in listOf("IT60X0542811101000000123456", "IT60 X054 2811 1010 0000 0123 456", "it60x0542811101000000123456", "DE89 3704 0044 0532 0130 00", "FR14 2004 1010 0505 0001 3M02 606", "GB29 NWBK 6016 1331 9268 19",
            "ES91 2100 0418 4502 0005 1332", "NL91 ABNA 0417 1643 00", "CH93 0076 2011 6238 5295 7", "NO93 8601 1117 947", "MT84 MALT 0110 0001 2345 MTLC AST0 01S", "SM86U0322509800000000270100")) only(IBAN, i, i)
        only(IBAN, "IT60 X054 2811 1010 0000 0123 456", "IBAN: IT60 X054 2811 1010 0000 0123 456 intestato a")
        // zeri letti come lettere
        only(IBAN, "IT6O X054 28l1 1010 OOOO 0123 456", "IT6O X054 28l1 1010 OOOO 0123 456")
        only(IBAN, "IT60 X054 2811 1010/0000 0123 456", "IT60 X054 2811 1010", "0000 0123 456")
        // una cifra letta male, la I persa o scambiata, uno zero di troppo: la forma è quella
        for (i in listOf("IT60X0542811101000000123457", "T60 X054 2811 1010 0000 0123 456", "TT60X0542811101000000123456", "IT60 XO054 2811 1010 0000 0123 456", "T6OX0542811107000000123456")) only(IBAN, i, i)
        assertFalse("tedesco, con una cifra cambiata", PersonalData.iban("DE89370400440532013001"))
        // le parole attaccate non ne fanno uno, e non portano via il dato vicino
        for (w in listOf("documento", "scadenza", "servizio", "validita", "nome", "residenza via")) only(PHONE, "3471234567", "data allegato $w", "3471234567 fornitura comune data")
        assertFalse("troppo corto", PersonalData.iban("IT60X054281110100000012345"))
        assertFalse("un paese che non c'è", PersonalData.iban("ZZ60X0542811101000000123456"))
    }

    @Test fun cards() {
        for (c in listOf("4111 1111 1111 1111", "4111111111111111", "4111-1111-1111-1111", "5555 5555 5555 4444", "3782 822463 10005", "6011 1111 1111 1117", "2223 0031 2200 3222", "3056 9309 0259 04", "3530 1113 3330 0000")) only(CARD, c, c)
        only(CARD, "4111/1111/1111/1111", "4111", "1111", "1111", "1111")
        "4 1 1 1 1 1 1 1 1 1 1 1 1 1 1 1".let { only(CARD, it, it) }
        only(CARD, "4lll 1111 1111 1111", "4lll 1111 1111 1111")
        for (c in listOf("1234 5678 9012 3456", "0000 0000 0000 0000", "9999 9999 9999 9995")) nothing(c)
        // una cifra letta male; ma quattro numeri distanti sono una tabella
        only(CARD, "4111 1711 1111 1111", "fornitura 4111 1711 1111 1111")
        val far = OcrLine(listOf("4111", "5200", "6100", "4800").mapIndexed { i, t -> word(t, 100 + i * 100, 100) })
        assertEquals(emptyList<Any>(), PersonalData.find(listOf(far)))
        // numeri qualunque uno sotto l'altro non fanno una carta
        nothing("41111", "111111", "11111")
    }

    @Test fun taxCodes() {
        only(TAX_CODE, "RSSMRA85T10A562S", "Codice fiscale RSSMRA85T10A562S")
        only(TAX_CODE, "RSS MRA 85T10 A562S", "C.F. RSS MRA 85T10 A562S")
        only(TAX_CODE, "rssmra85t10a562s", "rssmra85t10a562s")
        // lo zero letto come O, e la S come 5
        only(TAX_CODE, "R5SMRA85T1OA562S", "R5SMRA85T1OA562S")
        only(TAX_CODE, "RSSMRA80A01H5010", "RSSMRA80A01H5010")
        // una lettera o una cifra lette male
        for (c in listOf("RSSMRA85T10A562T", "RSSMRA80A01H50TU", "RSSMRA80A01 H50 7U")) only(TAX_CODE, c, c)
        assertFalse("il giorno 38 non c'è", PersonalData.taxCode("RSSMRA85T38A562S"))
        assertFalse("il mese F non c'è", PersonalData.taxCode("RSSMRA85F10A562S"))
        // per gli omonimi le ultime cifre diventano lettere
        assertTrue(PersonalData.taxCode(checked("RSSMRA8RTMPA56N")))
        // una parola davanti a una carta
        assertFalse(PersonalData.taxCode("DATA555555555555"))
        nothing("ABCDEFGHILMNOPQR", "RSSMRA85T10A562")
    }

    /** Aggiunge la lettera di controllo giusta. */
    private fun checked(first: String) = ('A'..'Z').map { first + it }.single(PersonalData::taxCode)

    @Test fun numbersOfACardOrAnIbanAreNotPhones() = assertEquals(
        listOf(IBAN to "IT60X0542811101000000123456", CARD to "4111 1111 1111 1111", PHONE to "333 1234567", EMAIL to "mario@example.com").toSet(),
        found("IBAN IT60X0542811101000000123456", "Carta 4111 1111 1111 1111", "Cell. 333 1234567 mario@example.com").toSet())

    @Test fun piecesOfOneLineReadApart() {
        // il riconoscimento dà la riga in due blocchi lontani
        val lines = listOf(OcrLine(listOf(word("333", 100, 100))), OcrLine(listOf(word("1234567", 400, 102))))
        assertEquals(PHONE, PersonalData.find(OcrLayout.ordered(lines)).single().kind)
    }
}

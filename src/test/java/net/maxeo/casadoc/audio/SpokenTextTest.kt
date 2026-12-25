package net.maxeo.casadoc.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpokenTextTest {
    private fun read(vararg pages: String) = SpokenText.of(pages.toList())
    private fun spoken(vararg pages: String) = read(*pages).filter { !it.silent }.map { it.text }

    @Test fun `le righe di un paragrafo si uniscono e le parole spezzate tornano intere`() {
        assertEquals(listOf("Il pagamento va fatto entro trenta giorni dalla consegna della merce.", "Il reso è gratuito."),
            spoken("Il pagamento va fatto entro tren-\nta giorni dalla consegna della\nmerce.\nIl reso è gratuito."))
        assertEquals(listOf("Arriva alle 10 da Milano-Roma con il treno veloce"), spoken("Arriva alle 10 da Milano-\nRoma con il treno veloce"))
    }

    @Test fun `cinese e giapponese si uniscono senza spazi e si dividono al loro punto`() {
        val text = spoken("今日はとても良い天気でしたので、公園まで\n歩いて行きました。桜がきれいでした。")
        assertEquals(listOf("今日はとても良い天気でしたので、公園まで歩いて行きました。桜がきれいでした。"), text)
        assertEquals(listOf(0, text[0].indexOf("桜")), SpokenText.sentences(text[0]))
        assertEquals(listOf(0, 5), SpokenText.sentences("他说：好。「走吧！！」"))
        assertEquals(listOf("오늘은 날씨가 좋아서 공원까지 걸어갔습니다."), spoken("오늘은 날씨가 좋아서 공원까지\n걸어갔습니다."))
    }

    @Test fun `titoli, elenchi e righe vuote cominciano un paragrafo`() {
        assertEquals(listOf("Condizioni di vendita", "Il prezzo comprende la consegna al piano e il montaggio.", "• ritiro dell'usato", "• garanzia di due anni", "Firma"),
            spoken("Condizioni di vendita\nIl prezzo comprende la consegna al piano\ne il montaggio.\n• ritiro dell'usato\n• garanzia di due anni\n\nFirma"))
    }

    @Test fun `intestazioni e numeri di pagina ripetuti si vedono ma non si leggono`() {
        val pages = (1..6).map { "Ditta di prova - Relazione 2024\nIl testo della pagina è sempre diverso, qui parla di ${"abcdef"[it - 1]}.\nSegue\n$it" }
        val all = read(*pages.toTypedArray())
        assertEquals(6, all.count { it.silent && it.text.startsWith("Ditta") })
        assertEquals((1..6).map { "$it" }, all.filter { it.silent && it.text.length == 1 }.map { it.text })
        assertTrue(all.filter { !it.silent }.none { "Ditta" in it.text || it.text.any(Char::isDigit) })
        // resta l'ordine della pagina
        assertEquals("Ditta di prova - Relazione 2024", all[0].text)
        assertEquals("1", all.last { it.page == 0 }.text)
    }

    @Test fun `il numero di pagina scritto si salta anche da solo, un importo no`() {
        assertEquals(listOf("Totale da pagare in euro 120"), spoken("Totale da pagare in euro\n120\nPagina 1 di 1"))
    }

    @Test fun `i capitoli e le copie dello stesso foglio si leggono`() {
        assertEquals(3, spoken("Capitolo 1\nParla del mare e delle onde.", "Continua a parlare del mare.", "Ancora il mare, fino in fondo.", "Capitolo 2\nParla dei monti e della neve.",
            "Continua a parlare dei monti.", "Ancora i monti.", "Capitolo 3\nParla del cielo e delle stelle.").count { it.startsWith("Capitolo") })
        assertEquals(4, spoken("Modulo di consenso\nCopia per l'ufficio e per il cliente\nFirma", "Modulo di consenso\nCopia per l'ufficio e per il cliente\nFirma").size)
    }

    @Test fun `le abbreviazioni non chiudono la frase`() {
        val p = read("Vedi l'art. 5 del sig. Rossi. Poi firma! Il dott. G. Verdi aspetta.").single()
        assertEquals(listOf("Vedi l'art. 5 del sig. Rossi. ", "Poi firma! ", "Il dott. G. Verdi aspetta."), (p.sentences + p.text.length).zipWithNext { a, b -> p.text.substring(a, b) })
    }

    @Test fun `gli indirizzi web si dicono collegamento e si evidenziano interi`() {
        val text = "Vai su https://www.example.com/a/b?c=1, poi scrivi a mario@example.com o apri example.it."
        val said = SpokenText.say(text)
        assertEquals("Vai su collegamento, poi scrivi a mario@example.com o apri collegamento.", said.text)
        val at = said.text.indexOf("collegamento")
        assertEquals("https://www.example.com/a/b?c=1", text.substring(said.shown(at, at + 12)))
        val word = said.text.indexOf("scrivi")
        assertEquals("scrivi", text.substring(said.shown(word, word + 6)))
    }

    @Test fun `da metà paragrafo le posizioni restano quelle del paragrafo`() {
        val text = "Prima frase. Seconda frase."
        val said = SpokenText.say(text, 13)
        assertEquals("Seconda frase.", said.text)
        assertEquals("frase", text.substring(said.shown(8, 13)))
        assertTrue(SpokenText.say(text, text.length).shown(0, 1).isEmpty())
    }

    @Test fun `un paragrafo smisurato si divide senza perdere niente`() {
        val text = (1..400).joinToString(" ") { "Parola$it" + if (it % 9 == 0) "." else "" }
        val parts = spoken(text)
        assertTrue(parts.all { it.length <= 1500 })
        assertEquals(text, parts.joinToString(" "))
    }

    @Test fun `una pagina senza testo non dà niente da leggere`() {
        assertTrue(Reading(read("", "  \n ")).isEmpty)
        assertTrue(Reading(read("-----\n. . . .")).isEmpty)
    }
}

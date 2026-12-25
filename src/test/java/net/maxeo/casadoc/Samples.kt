package net.maxeo.casadoc

import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.StoredBrotliOutputStream
import net.maxeo.casadoc.format.TarWriter
import java.io.ByteArrayOutputStream

/** Archivi inventati per i test, giusti e sbagliati. */
object Samples {
    const val TEXT = """# Domande per il controllo

Appunti inventati per la prova.

- [ ] Chiedere degli esami
- [x] Portare la tessera finta

> Ricordarsi di arrivare presto.
> - [ ] Casella nella citazione
"""

    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }
    private fun noise(n: Int, k: Int) = ByteArray(n) { (it * k).toByte() }

    val JPEG = bytes(0xff, 0xd8, 0xff, 0xe0) + noise(500, 3)
    val WEBM = bytes(0x1a, 0x45, 0xdf, 0xa3) + noise(4000, 7)
    val MP4 = bytes(0, 0, 0, 0x18) + "ftypisom".toByteArray() + noise(3000, 3)
    val MP3 = "ID3".toByteArray() + noise(20_000, 5)
    val OGG = "OggS".toByteArray() + noise(10_000, 11)

    class Entry(val name: String, val data: ByteArray, val type: Char = '0')

    fun entry(name: String, text: String) = Entry(name, text.toByteArray())

    fun manifest(extra: String = "", version: String = "1", kind: String = "appunti", title: String = "Domande inventate") =
        entry("casadoc.json", """{"formato":"casadoc","versione":$version,"tipologia":"$kind","titolo":"$title","data":"2026-12-18","lingua":"it"$extra}""")

    /** Un casadoc con le voci date; [size] fa mentire l'intestazione dell'ultima. */
    fun archive(vararg entries: Entry, container: Int = 1, magic: ByteArray = CasadocFormat.MAGIC): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(magic)
        out.write(container)
        val brotli = StoredBrotliOutputStream(out)
        brotli.write(tar(*entries))
        brotli.finish()
        return out.toByteArray()
    }

    fun tar(vararg entries: Entry): ByteArray {
        val out = ByteArrayOutputStream()
        val tar = TarWriter(out)
        for (e in entries) {
            val from = out.size()
            tar.file(e.name.map { if (it.code < 128) it else 'x' }.joinToString(""), e.data.size.toLong(), e.data.inputStream())
            if (e.type == '0' && e.name.all { it.code < 128 }) continue
            // si ritoccano tipo e nome nell'intestazione appena scritta, e la somma di controllo
            val all = out.toByteArray()
            all[from + 156] = e.type.code.toByte()
            e.name.toByteArray(Charsets.ISO_8859_1).copyInto(all, from)
            fixChecksum(all, from)
            out.reset()
            out.write(all)
        }
        tar.finish()
        return out.toByteArray()
    }

    fun fixChecksum(b: ByteArray, at: Int) {
        for (i in 148..155) b[at + i] = 32
        val sum = (0 until 512).sumOf { b[at + it].toInt() and 0xff }
        (sum.toString(8).padStart(6, '0') + "\u0000 ").toByteArray().copyInto(b, at + 148)
    }

    fun valid(text: String = TEXT, extra: String = "") =
        archive(manifest(extra), entry("testo.md", text), Entry("images/pianta.jpg", JPEG))

    const val FULL_EXTRA = ""","campo_futuro":{"x":1.50,"y":[1e3,null]},"usa":["evidenziatore"],
        "audio":[{"id":"a1","file":"audio/a1.webm","titolo":"Registrazione 1","inizio":"2026-12-18T10:05:00+01:00","durata_s":12.5,"sconosciuto":"resta"}],
        "allegati":[{"id":"b1","file":"attachments/b1.mp4","titolo":"Video inventato","tipo":"video/mp4","dimensione":3012,"aggiunto":"2026-12-18T10:06:00+01:00"}]"""

    /** Con un audio, un allegato, un campo sconosciuto, un JSON e un'estensione: tutto da conservare. */
    fun full(extra: String = "", kind: String = "appunti") = archive(
        manifest(FULL_EXTRA + extra, kind = kind), entry("testo.md", TEXT), entry("altro.json", """{"non": "capito"}"""),
        Entry("images/pianta.jpg", JPEG), Entry("audio/a1.webm", WEBM), Entry("attachments/b1.mp4", MP4),
        entry("extensions/evidenziatore/segni.json", """{"segni":[]}"""), Entry("extensions/evidenziatore/sotto/dati.bin", noise(70_000, 13)),
    )

    const val VISIT = """{"version":2,"campoNuovo":"resta","meetingType":"Sopralluogo","summary":"Tutto bene.",
        "notes":["Un po' di stanchezza"],
        "todos":[{"id":"d1","text":"Prenotare il controllo","when":"2026-12-23T10:30","done":false},{"id":"d2","text":"Comprare l'acqua","done":true,"extra":7}],
        "sections":[
          {"title":"Decisioni","symbol":"✅","key":"decisions","type":"list","items":[{"text":"Ritinteggiare la sala","sources":["t1"]},{"text":"Tenere il pavimento"}]},
          {"title":"Misure","type":"text","text":"Parete nord: quattro metri.\nParete sud: tre."},
          {"title":"Preventivi","symbol":"🧾","type":"entries","campoNuovo":"resta","items":[
            {"title":"Vernice lavabile","text":"Due mani","date":"2026-12-28","sources":["t2"],"details":[
              {"key":"cost","label":"Costo","type":"money","value":1240.5},{"label":"Litri","type":"number","value":12.5},
              {"label":"Consegna","type":"date","value":"2027-01-08"},{"value":"Ditta inventata"}]},
            {"title":"Battiscopa"}]}],
        "people":[{"id":"a","name":"Persona A","color":"#112233"},{"id":"b","name":"Persona B"}],
        "turns":[{"id":"t1","person":"a","audio":"prima","start":0,"end":5,"clean":"Nella prima parte.","verbatim":"Ehm, nella prima parte."},
                 {"id":"t2","person":"b","audio":"seconda","start":1.5,"end":5,"clean":"Nella seconda\n parte."}],
        "listening":{"prima":"audio/uno-ascolto.ogg"}}"""

    /** La stessa visita com'era nella versione 1, coi tre elenchi fissi. */
    val VISIT_V1 = VISIT.replace("\"version\":2", "\"version\":1").replace(Regex("\"sections\":.*?\\}]}],", RegexOption.DOT_MATCHES_ALL),
        """"medicines":[{"name":"Vitamina inventata","decision":"Una al giorno"}],
        "vaccinations":[{"date":"2026-11-14","vaccine":"Vaccino inventato","dose":"1ª dose","booster":"2027-11-14","batch":"PROVA1"}],
        "works":[{"date":"2026-11-15","kind":"tagliando","description":"Olio e filtri","km":45200,"cost":35.5,"where":"Officina Prova","next":"2027-11-15"}],""")

    const val VISIT_AUDIO = ""","audio":[
        {"id":"prima","file":"audio/uno.mp3","titolo":"Prima parte","inizio":"2026-11-20T09:00:00+01:00","durata_s":60},
        {"id":"seconda","file":"audio/due.webm","titolo":"Seconda parte","inizio":"2026-11-20T09:30:00+01:00","durata_s":60}]"""

    const val VISIT_TEXT = "# Visita in due parti\n\n18 dicembre 2026\n\n## Da fare\n\n- [ ] Prenotare il controllo (23 dicembre 2026, 10:30)\n- [x] Comprare l'acqua\n"

    /** Una visita con due registrazioni; i cambi servono a romperla. */
    fun visit(
        visit: String = VISIT, extra: String = VISIT_AUDIO, more: List<Entry> = emptyList(), listening: String? = "audio/uno-ascolto.ogg",
    ) = archive(
        manifest(extra, kind = "visita", title = "Visita in due parti"), entry("visit.json", visit), entry("testo.md", VISIT_TEXT),
        Entry("audio/uno.mp3", MP3), Entry("audio/due.webm", WEBM),
        *listOfNotNull(listening?.let { Entry(it, OGG) }).toTypedArray(), *more.toTypedArray(),
    )
}

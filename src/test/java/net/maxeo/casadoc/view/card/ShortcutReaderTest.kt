package net.maxeo.casadoc.view.card

import net.maxeo.casadoc.view.card.CardFiles.all
import net.maxeo.casadoc.view.card.CardFiles.file
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class ShortcutReaderTest {
    private fun open(name: String, bytes: ByteArray) = ShortcutReader.open(file(name, bytes), name).use { it.all() }

    private fun has(html: String, vararg texts: String) {
        for (x in texts) assertTrue(x, x in html)
    }

    @Test fun windows() {
        has(open("Ricetta.url", "[{000214A0-0000-0000-C000-000000000046}]\r\nProp3=19,11\r\n[InternetShortcut]\r\nIDList=\r\nURL=https://ricette.example.com/torta?a=1&b=2\r\n".toByteArray()), "Ricetta", "ricette.example.com", "href=\"https://ricette.example.com/torta?a=1&amp;b=2\"")
        // un indirizzo che non si apre si legge ma non si tocca
        for (x in listOf("javascript:alert(1)", "file:///C:/Windows")) open("strano.url", "[InternetShortcut]\nURL=$x".toByteArray()).let {
            assertFalse("<a " in it)
            has(it, x, "da qui non si apre")
        }
        // il sito vero, non quello messo davanti alla chiocciola
        has(open("trappola.url", "[InternetShortcut]\nURL=https://banca.example.com@altro.example.net/".toByteArray()), "<p class=\"subtitle\">altro.example.net</p>")
    }

    @Test fun webloc() {
        has(open("Pagina.webloc", """<?xml version="1.0" encoding="UTF-8"?><!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd"><plist version="1.0"><dict><key>URL</key><string>https://example.com/a?b=1&amp;c=2</string></dict></plist>""".toByteArray()), "href=\"https://example.com/a?b=1&amp;c=2\"")
        val address = "https://example.com/binario"
        val objects = listOf(byteArrayOf(0xd1.toByte(), 1, 2), byteArrayOf(0x53) + "URL".toByteArray(), byteArrayOf(0x5f, 0x10, address.length.toByte()) + address.toByteArray())
        val out = ByteArrayOutputStream()
        out.write("bplist00".toByteArray())
        val offsets = objects.map { o -> out.size().also { out.write(o) } }
        val table = out.size()
        offsets.forEach(out::write)
        out.write(ByteArray(6) + byteArrayOf(1, 1) + ByteArray(7) + byteArrayOf(3) + ByteArray(8) + ByteArray(7) + byteArrayOf(table.toByte()))
        has(open("Binario.webloc", out.toByteArray()), "href=\"$address\"")
        CardFiles.survives("Binario.webloc", out.toByteArray(), ShortcutReader::open)
    }

    private fun bencode(x: Any): String = when (x) {
        is Int -> "i${x}e"
        is List<*> -> x.joinToString("", "l", "e") { bencode(it!!) }
        is Map<*, *> -> x.entries.joinToString("", "d", "e") { bencode(it.key!!) + bencode(it.value!!) }
        else -> "${x.toString().toByteArray().size}:$x"
    }

    @Test fun torrent() {
        val old = bencode(mapOf("announce" to "udp://tracker.example.com:1337", "announce-list" to listOf(listOf("udp://tracker.example.com:1337"), listOf("https://altro.example.com/annuncio")), "comment" to "Foto inventate, perché no", "created by" to "Programma finto", "creation date" to 1_772_500_000,
            "info" to mapOf("files" to listOf(mapOf("length" to 1_450_000, "path" to listOf("foto", "città.jpg")), mapOf("length" to 512, "path" to listOf("leggimi.txt"))), "name" to "Raccolta <finta>", "piece length" to 16384, "pieces" to "x".repeat(40))))
        has(open("Raccolta.torrent", old.toByteArray()), "Raccolta &lt;finta&gt;", "2 file, 1,5 MB", "foto/città.jpg", ">1,5 MB</td>", "512 byte", "https://altro.example.com/annuncio", "perché no", "3 marzo 2026")
        has(open("uno.torrent", bencode(mapOf("info" to mapOf("length" to 2_000_000, "name" to "film.mkv"))).toByteArray()), "film.mkv", "1 file, 2,0 MB")
        has(open("due.torrent", bencode(mapOf("info" to mapOf("file tree" to mapOf("a" to mapOf("b.txt" to mapOf("" to mapOf("length" to 10)))), "name" to "nuovo"))).toByteArray()), "a/b.txt", "10 byte")
        CardFiles.survives("Raccolta.torrent", old.toByteArray(), ShortcutReader::open)
    }

    @Test fun broken() {
        for ((name, text) in listOf("a.url" to "ciao", "a.webloc" to "<plist><dict/></plist>", "a.torrent" to "d4:infoi1ee", "b.torrent" to "l".repeat(5000), "c.torrent" to "99999999999:x")) CardFiles.unreadable { ShortcutReader.open(file(name, text), name) }
    }
}

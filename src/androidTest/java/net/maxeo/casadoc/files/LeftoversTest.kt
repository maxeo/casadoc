package net.maxeo.casadoc.files

import android.graphics.Bitmap
import android.os.Process
import android.os.SystemClock
import android.print.PrintAttributes
import android.print.PrintDriver
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.VaultTraces
import net.maxeo.casadoc.photo.Photos
import net.maxeo.casadoc.ui.PhotoPrintAdapter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread

/**
 * Le copie di passaggio non restano nella cache quando l'app muore a metà. In due volte: `-e leftovers die` apre un disegno a livelli e
 * stampa una foto, e uccide il processo mentre le copie ci sono; poi `-e leftovers check`, in un processo nuovo, guarda che non ce ne sia più
 * nessuna. Le altre prove girano sempre.
 */
@RunWith(AndroidJUnit4::class)
class LeftoversTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as CasadocApp
    private val asked = InstrumentationRegistry.getArguments().getString("leftovers")
    private val folder = File(app.filesDir, "leftovers-test")
    private val made = ArrayList<File>()

    @After fun clean() {
        made.forEach { it.deleteRecursively() }
        folder.deleteRecursively()
    }

    /** Un'immagine che non si comprime, così le copie sono grandi e durano. */
    private fun noise(name: String, side: Int, seed: Long) = File(folder.also { it.mkdirs() }, name).also { f ->
        val random = Random(seed)
        val b = Bitmap.createBitmap(IntArray(side * side) { random.nextInt() or (255 shl 24) }, side, side, Bitmap.Config.ARGB_8888)
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Senza l'immagine intera: per vederlo i livelli vanno messi insieme. */
    private fun layers() = File(folder, "livelli.ora").also { f ->
        val pictures = List(3) { noise("$it.png", 2000, it.toLong()) }
        ZipOutputStream(f.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("stack.xml"))
            z.write("<image w=\"2000\" h=\"2000\"><stack>${pictures.joinToString("") { "<layer name=\"a\" src=\"data/${it.name}\"/>" }}</stack></image>".toByteArray())
            for (p in pictures) {
                z.putNextEntry(ZipEntry("data/${p.name}"))
                p.inputStream().use { it.copyTo(z) }
            }
        }
    }

    private fun print(photo: File): String = PrintDriver(PhotoPrintAdapter(app, photo, "prova", 1)).run {
        layout(PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).setMinMargins(PrintAttributes.Margins.NO_MARGINS).build())
        write(File(folder, "out.pdf"))
    }

    /** Le copie che ci sono adesso; quello che l'app ricorda apposta (miniature, testo riconosciuto) non conta. */
    private fun copies() = app.cacheDir.walk().filter { it.isFile }.map { it.relativeTo(app.cacheDir).invariantSeparatorsPath }
        .filter { it.substringBefore('/') !in setOf("thumbnails", "ocr", "books", "WebView") }.toList()

    @Test fun die() {
        assumeTrue(asked == "die")
        val photo = noise("foto.png", 2500, 9)
        val drawing = layers()
        thread { while (true) runCatching { Photos.open(drawing) } }
        thread { while (true) runCatching { print(photo) } }
        val end = SystemClock.elapsedRealtime() + 120_000
        while (SystemClock.elapsedRealtime() < end) {
            val now = copies()
            if (now.any { "livelli" in it || "/layers/" in it } && now.any { "print/" in it }) Process.killProcess(Process.myPid())
        }
        assertTrue("le copie non si sono mai viste", false)
    }

    @Test fun check() {
        assumeTrue(asked == "check")
        assertTrue("prima ci vuole «die»", File(folder, "livelli.ora").isFile)
        val end = SystemClock.elapsedRealtime() + 20_000
        while (copies().isNotEmpty() && SystemClock.elapsedRealtime() < end) SystemClock.sleep(100)
        assertEquals(emptyList<String>(), copies())
    }

    /** Quello che ha lasciato una versione vecchia, coi nomi che aveva, se ne va quando un documento entra in cassaforte: potrebbe essere suo. */
    @Test fun oldCopiesGoWhenSomethingEntersTheVault() {
        val names = listOf("livelli123456789/a", "disegno1234.pdf", "signed1234.tmp", "PDFBox1234.tmp", "second-20260101.mp4", "studio-blank.png") +
            listOf("auto-backup", "convert", "extract", "index", "motion", "office-edit", "pdf-edit", "pdf-form", "pdf-open", "pdf-tools", "photo-pdf", "print", "remote-work", "retouch",
                "save-as", "speech-audio", "speech-live", "video-sound", "viewer-pdf").map { "$it/uno/copia" }
        val kept = File(app.cacheDir, "thumbnails/prova-altra").also { it.parentFile!!.mkdirs() }.also { it.writeText("resta") }.also(made::add)
        val old = names.map { File(app.cacheDir, it) }
        for (f in old) {
            f.parentFile!!.mkdirs()
            f.writeText("in chiaro")
            made += File(app.cacheDir, f.relativeTo(app.cacheDir).invariantSeparatorsPath.substringBefore('/'))
        }
        VaultTraces(app).forget(listOf(File(app.library.home("che-entra"), "file/a.pdf")))
        assertEquals(emptyList<String>(), old.filter { it.exists() }.map { it.name })
        assertTrue("le miniature degli altri restano", kept.isFile)
    }

    /** Una stampa in corso non perde le sue copie, anche se intanto entrano documenti in cassaforte; finita, non resta niente. */
    @Test fun printingGoesOn() {
        val photo = noise("foto.png", 2000, 3)
        var result = ""
        val before = copies()
        val work = thread { result = print(photo) }
        var seen = 0
        while (work.isAlive) {
            if (copies().any { "print/" in it }) seen++
            VaultTraces(app).forget(listOf(File(app.library.home("che-entra"), "file/a.pdf")))
        }
        assertEquals("ok", result)
        assertTrue("la copia si è vista", seen > 0)
        assertTrue(File(folder, "out.pdf").length() > 100_000)
        assertEquals(emptyList<String>(), copies() - before.toSet())
    }
}

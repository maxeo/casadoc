package net.maxeo.casadoc.vision

import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.samplefiles.SampleException
import net.maxeo.casadoc.samplefiles.SamplePack
import net.maxeo.casadoc.samplefiles.SampleProblem
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipFile

/** I file scaricati non sono più quelli di allora: non si aprono, e si sono già tolti. */
class CutoutDamaged : IOException("modello rovinato")

/**
 * Il modello che riconosce i soggetti, MagicTouch di Google. Non è nell'app: si scarica la prima volta che serve e resta in [folder], fuori dalle
 * copie di sicurezza. Il pacchetto lo fa tools/vision/cutout.py; quelli pubblicati non si sostituiscono mai, uno nuovo va sotto un tag nuovo.
 */
class CutoutModel(private val folder: File, private val parts: List<Part> = PARTS) {
    class Part(val name: String, val size: Long, val sha256: String)

    /** C'è tutto. Che sia ancora intero si guarda aprendolo, con [checked]. */
    val present get() = parts.all { File(folder, it.name).length() == it.size }

    /** Quanto occupa. */
    val size get() = parts.sumOf { it.size }

    /** I file, nell'ordine delle [parts], dopo averne rifatto l'impronta: un modello cambiato potrebbe far chiudere l'app. */
    fun checked(): List<File> = parts.map { File(folder, it.name) }.also { files ->
        if (files.indices.all { files[it].length() == parts[it].size && files[it].inputStream().use { i -> print(i, parts[it].size) } == parts[it].sha256 }) return@also
        remove()
        throw CutoutDamaged()
    }

    /** Prende i file dal pacchetto [zip]. Vanno al loro posto solo quando ci sono tutti e sono quelli giusti. */
    fun install(zip: File, progress: Progress) {
        val fresh = File(folder.path + ".new")
        try {
            fresh.deleteRecursively()
            if (!fresh.mkdirs()) throw IOException("cartella del modello")
            ZipFile(zip).use { z ->
                for ((i, p) in parts.withIndex()) {
                    progress.step(i.toLong(), parts.size.toLong(), "")
                    val entry = z.getEntry(p.name) ?: throw SampleException(SampleProblem.MISMATCH, "manca ${p.name}")
                    val hash = z.getInputStream(entry).use { input -> File(fresh, p.name).outputStream().use { print(input, p.size, it) } }
                    if (hash != p.sha256) throw SampleException(SampleProblem.MISMATCH, "impronta di ${p.name}")
                }
            }
            folder.deleteRecursively()
            if (!fresh.renameTo(folder)) throw IOException("cartella del modello")
        } finally {
            fresh.deleteRecursively()
        }
    }

    fun remove() {
        folder.deleteRecursively()
    }

    /** L'impronta di [input], che copia in [out]; null se è più lungo di [size]. */
    private fun print(input: java.io.InputStream, size: Long, out: java.io.OutputStream? = null): String? {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(1 shl 16)
        var done = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            done += n
            if (done > size) return null
            digest.update(buffer, 0, n)
            out?.write(buffer, 0, n)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        val PACK = SamplePack("", "https://github.com/maxeo/casadoc/releases/download/cutout-1/magictouch-2.zip", 26_822_881, "ef374d2678ad422d8363645164175710efd88673212bbadd222fe2e94c6832c9")

        /** Prima quello che guarda la foto, poi quello che segue i tocchi. */
        val PARTS = listOf(
            Part("encoder.tflite", 28_256_696, "0edbceec02cb15707ea161806a5bc6dbc961cb4153b7504cccdfaae15ea70d7c"),
            Part("decoder.tflite", 2_268_000, "140d36971403c38ba2f26082b8d1920ea24dd347d6ffaedf4d58177db8d8362b"),
        )
    }
}

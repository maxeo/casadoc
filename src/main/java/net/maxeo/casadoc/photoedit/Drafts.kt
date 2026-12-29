package net.maxeo.casadoc.photoedit

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.photoedit.zip.Kra
import net.maxeo.casadoc.photoedit.zip.Pcraft
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** In che formato si salva; quelli con [layers] si riaprono con tutto ancora modificabile. */
enum class SaveFormat(val extension: String, val mime: String, val layers: Boolean) {
    PSD("psd", "image/vnd.adobe.photoshop", true), ORA("ora", "image/openraster", true), PCRAFT("pcraft", "image/x-pcraft", true), PSB("psb", "image/vnd.adobe.photoshop", true),
    XCF("xcf", "image/x-xcf", true), KRA("kra", "application/x-krita", true),
    JPG("jpg", "image/jpeg", false), PNG("png", "image/png", false), WEBP("webp", "image/webp", false);

    companion object {
        /** Il formato coi livelli in cui è [file], dai suoi primi byte; null se è un'immagine come le altre. Bloccante, ma di un attimo. */
        fun ofLayers(file: File): SaveFormat? = runCatching {
            val b = ByteArray(6)
            java.io.DataInputStream(file.inputStream()).use { it.readFully(b) }
            when (String(b, 0, 4, Charsets.ISO_8859_1)) {
                "8BPS" -> if (b[5].toInt() == 2) PSB else PSD
                "PK\u0003\u0004" -> java.util.zip.ZipFile(file).use { z -> if (z.getEntry("stack.xml") != null) ORA else if (z.getEntry(Pcraft.MANIFEST) != null && z.getEntry(Pcraft.SMALL) != null) PCRAFT else if (z.getEntry(Kra.DOCUMENT) != null) KRA else null }
                "gimp" -> XCF
                else -> null
            }
        }.getOrNull()
    }
}

/** Il pezzo [clip] del progetto [project] dell'editor video, che può essere un Video CasaDoc. */
data class ClipPlace(val project: String, val clip: String)

/** Un'immagine finita, [photo], e i suoi livelli: due percorsi di file già scritti. */
data class ReadyPhoto(val photo: String, val layers: String)

/**
 * Dove sta un file: del telefono in [path], di Documenti con l'id [item], o l'allegato [item] di [document]; [volume] è la cima della memoria del telefono.
 * Con [clip] è una foto di un montaggio: finendo torna lì, e il resto dice solo dove andrebbe una copia.
 */
data class PhotoPlace(val path: String?, val volume: String? = null, val document: String? = null, val item: String? = null, val clip: ClipPlace? = null) {
    /** Non ha un posto suo: le copie vanno in Documenti. */
    val nowhere get() = path == null && document == null && item == null
}

/** Quello che serve sapere di un'immagine aperta, oltre ai suoi livelli. */
data class DraftInfo(
    val title: String,
    /** Da dove si è partiti: le copie nuove ci vanno accanto. */
    val origin: PhotoPlace,
    /** Il file coi livelli da riscrivere quando si salva; null finché non si è salvato, o se riscriverlo ci farebbe perdere qualcosa. */
    val target: PhotoPlace? = null,
    val format: SaveFormat? = null,
    /** Com'era il file da riscrivere: byte e data. Se cambia, l'ha toccato qualcun altro. */
    val stamp: String? = null,
    val lost: Set<Lost> = emptySet(),
    /** Ci sono modifiche che nel file salvato non ci sono. */
    val changed: Boolean = false,
    /** La foto di partenza aveva una posizione, o altro da tenere nelle copie: i suoi dati EXIF stanno nella bozza. */
    val exif: Boolean = false,
    /** Finita, ma forse non ancora nel montaggio: finché non ci arriva, a dire che questi file servono c'è solo la bozza (vedi `library/MadeFiles.kt`). */
    val ready: ReadyPhoto? = null,
)

/** Le immagini a livelli aperte, ognuna in una cartella di [root] coi suoi punti: si salvano a ogni passo, e si ritrovano se Android chiude l'app. */
class Drafts(val root: File) {
    fun folder(id: String) = File(root, id)
    fun exif(id: String) = File(folder(id), "exif.bin")

    /** Quella rimasta aperta, se c'è. */
    fun last(): String? = root.listFiles().orEmpty().filter { File(it, FILE).isFile }.maxByOrNull { File(it, FILE).lastModified() }?.name

    /** I documenti da cui vengono quelle lasciate a metà: dentro ce n'è l'immagine. */
    fun documents(): Set<String> = root.listFiles().orEmpty().mapNotNullTo(HashSet()) { f -> runCatching { load(f.name)?.second?.origin?.let { it.document ?: it.item } }.getOrNull() }

    fun save(id: String, project: PhotoProject, info: DraftInfo) {
        val target = File(folder(id), FILE)
        val temp = File(folder(id), "$FILE.tmp")
        if (!folder(id).isDirectory && !folder(id).mkdirs()) throw IOException("bozza")
        FileOutputStream(temp).use {
            it.write(Json.compact(JsonObject("info" to write(info), "project" to ProjectJson.write(project))).toByteArray())
            it.fd.sync()
        }
        Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    /** Null se non c'è più, o non si legge. */
    fun load(id: String): Pair<PhotoProject, DraftInfo>? = try {
        val o = Json.parse(File(folder(id), FILE).readText()) as JsonObject
        val p = ProjectJson.read(o["project"]!!)
        // tutti i punti devono esserci ancora
        PixelStore(folder(id)).use { s ->
            p.files.forEach { s.file(it).files.forEach(s::file) }
            // i passi di prima non ci sono più, e nemmeno i loro punti servono
            s.keep(p.files)
        }
        // finita, ma coi file spariti: si torna a prima di «Fine»
        p to info(o["info"] as JsonObject).let { i -> if (i.ready?.run { File(photo).isFile && File(layers).isFile } == false) i.copy(ready = null) else i }
    } catch (e: Exception) {
        null
    }

    fun delete(id: String) {
        folder(id).deleteRecursively()
    }

    /** Butta quelle a metà, che non si possono riprendere; [open] resta. */
    fun tidy(open: String?) = root.listFiles().orEmpty().filter { it.name != open && !File(it, FILE).isFile }.forEach { it.deleteRecursively() }

    private fun write(i: DraftInfo) = JsonObject(
        "title" to JsonText(i.title), "origin" to write(i.origin), "target" to i.target?.let(::write), "format" to i.format?.let { JsonText(it.name) }, "stamp" to i.stamp?.let(::JsonText),
        "lost" to JsonArray(i.lost.map { JsonText(it.name) }), "changed" to JsonBool(i.changed), "exif" to JsonBool(i.exif),
        "ready" to i.ready?.let { JsonObject("photo" to JsonText(it.photo), "layers" to JsonText(it.layers)) },
    )

    private fun write(p: PhotoPlace) = JsonObject("path" to p.path?.let(::JsonText), "volume" to p.volume?.let(::JsonText), "document" to p.document?.let(::JsonText), "item" to p.item?.let(::JsonText),
        "clip" to p.clip?.let { JsonObject("project" to JsonText(it.project), "id" to JsonText(it.clip)) })

    private fun info(o: JsonObject) = DraftInfo(
        o["title"].text!!, place(o["origin"] as JsonObject), (o["target"] as? JsonObject)?.let(::place), o["format"].text?.let { f -> SaveFormat.entries.find { it.name == f } }, o["stamp"].text,
        (o["lost"] as? JsonArray)?.items.orEmpty().mapNotNull { x -> Lost.entries.find { it.name == x.text } }.toSet(), (o["changed"] as? JsonBool)?.value == true, (o["exif"] as? JsonBool)?.value == true,
        (o["ready"] as? JsonObject)?.let { ReadyPhoto(it["photo"].text!!, it["layers"].text!!) },
    )

    private fun place(o: JsonObject) = PhotoPlace(o["path"].text, o["volume"].text, o["document"].text, o["item"].text,
        (o["clip"] as? JsonObject)?.let { ClipPlace(it["project"].text!!, it["id"].text!!) })

    companion object {
        const val FOLDER = "photo-edit"
        internal const val FILE = "project.json"

        fun stamp(f: File) = "${f.length()}-${f.lastModified()}"
    }
}

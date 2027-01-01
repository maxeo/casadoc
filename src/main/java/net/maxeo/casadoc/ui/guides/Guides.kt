package net.maxeo.casadoc.ui.guides

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import net.maxeo.casadoc.R
import net.maxeo.casadoc.Section
import net.maxeo.casadoc.Tool
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.books.BookIcons
import net.maxeo.casadoc.ui.web.ComputerIcon

/*
 * Le guide animate: qui l'elenco, che l'app mostra da sé; i passi e i telefoni finti sono in src/main/assets/guides (vedi
 * docs/development.md). Una prova controlla che le due parti abbiano le stesse guide, con lo stesso argomento e la stessa icona.
 */

/** Gli argomenti, nell'ordine dell'elenco; [key] è il nome che usano le guide in assets/guides. */
enum class GuideTopic(val key: String, @StringRes val label: Int) {
    FILES("files", R.string.guides_topic_files),
    DOCUMENTS("documents", R.string.guides_topic_documents),
    SCAN("scan", R.string.guides_topic_scan),
    PDF("pdf", R.string.guides_topic_pdf),
    MEDIA("media", R.string.guides_topic_media),
    LISTEN("listen", R.string.guides_topic_listen),
    DATA("data", R.string.guides_topic_data),
}

/** Dove porta «Provalo adesso», alla fine della guida. */
sealed interface TryIt {
    data class Open(val tool: Tool) : TryIt
    data class Go(val section: Section) : TryIt
}

/** Una guida: [id] è quello di assets/guides, e dà il nome ai testi (guide_<id>, guide_<id>_detail…). */
class Guide(val id: String, val topic: GuideTopic, val icon: ImageVector, @StringRes val title: Int, @StringRes val detail: Int, val tryIt: TryIt? = null)

object Guides {
    private val PHONE = TryIt.Go(Section.PHONE)
    private val DOCUMENTS = TryIt.Go(Section.DOCUMENTS)

    val all = listOf(
        Guide("move", GuideTopic.FILES, Icons.Move, R.string.guide_move, R.string.guide_move_detail, PHONE),
        Guide("many", GuideTopic.FILES, Icons.Todo, R.string.guide_many, R.string.guide_many_detail, PHONE),
        Guide("photo", GuideTopic.FILES, Icons.Photo, R.string.guide_photo, R.string.guide_photo_detail, PHONE),
        Guide("search", GuideTopic.FILES, Icons.Search, R.string.guide_search, R.string.guide_search_detail, PHONE),
        Guide("zip", GuideTopic.FILES, Icons.Archive, R.string.guide_zip, R.string.guide_zip_detail, PHONE),
        Guide("space", GuideTopic.FILES, Icons.Weight, R.string.guide_space, R.string.guide_space_detail, TryIt.Open(Tool.CLEAN)),
        Guide("remote", GuideTopic.FILES, Icons.Cloud, R.string.guide_remote, R.string.guide_remote_detail, PHONE),
        Guide("computer", GuideTopic.FILES, ComputerIcon, R.string.guide_computer, R.string.guide_computer_detail, TryIt.Open(Tool.WEB)),
        Guide("otherphone", GuideTopic.FILES, Icons.Phone, R.string.guide_otherphone, R.string.guide_otherphone_detail, TryIt.Open(Tool.WEB)),
        Guide("note", GuideTopic.DOCUMENTS, Icons.Document, R.string.guide_note, R.string.guide_note_detail, DOCUMENTS),
        Guide("template", GuideTopic.DOCUMENTS, Icons.Copy, R.string.guide_template, R.string.guide_template_detail, DOCUMENTS),
        Guide("lock", GuideTopic.DOCUMENTS, Icons.Lock, R.string.guide_lock, R.string.guide_lock_detail, DOCUMENTS),
        Guide("vault", GuideTopic.DOCUMENTS, Icons.Safe, R.string.guide_vault, R.string.guide_vault_detail, DOCUMENTS),
        Guide("scan", GuideTopic.SCAN, Icons.Scan, R.string.guide_scan, R.string.guide_scan_detail, TryIt.Open(Tool.SCAN)),
        Guide("scantext", GuideTopic.SCAN, Icons.Search, R.string.guide_scantext, R.string.guide_scantext_detail, DOCUMENTS),
        Guide("phototext", GuideTopic.SCAN, Icons.Letter, R.string.guide_phototext, R.string.guide_phototext_detail, TryIt.Open(Tool.OCR)),
        Guide("readcode", GuideTopic.SCAN, Icons.Qr, R.string.guide_readcode, R.string.guide_readcode_detail, TryIt.Open(Tool.READ_CODE)),
        Guide("barcode", GuideTopic.SCAN, Icons.QrAdd, R.string.guide_barcode, R.string.guide_barcode_detail, TryIt.Open(Tool.CREATE_CODE)),
        Guide("wificode", GuideTopic.SCAN, Icons.Qr, R.string.guide_wificode, R.string.guide_wificode_detail, TryIt.Open(Tool.CREATE_CODE)),
        Guide("fill", GuideTopic.PDF, Icons.Sign, R.string.guide_fill, R.string.guide_fill_detail, TryIt.Open(Tool.FILL)),
        Guide("merge", GuideTopic.PDF, Icons.Merge, R.string.guide_merge, R.string.guide_merge_detail, TryIt.Open(Tool.MERGE)),
        Guide("split", GuideTopic.PDF, Icons.Split, R.string.guide_split, R.string.guide_split_detail, TryIt.Open(Tool.SPLIT)),
        Guide("compress", GuideTopic.PDF, Icons.Archive, R.string.guide_compress, R.string.guide_compress_detail, TryIt.Open(Tool.COMPRESS)),
        Guide("password", GuideTopic.PDF, Icons.Lock, R.string.guide_password, R.string.guide_password_detail, TryIt.Open(Tool.PASSWORD)),
        Guide("retouch", GuideTopic.MEDIA, Icons.Retouch, R.string.guide_retouch, R.string.guide_retouch_detail, TryIt.Open(Tool.RETOUCH)),
        Guide("photoedit", GuideTopic.MEDIA, Icons.Gallery, R.string.guide_photoedit, R.string.guide_photoedit_detail, TryIt.Open(Tool.RETOUCH)),
        Guide("cutout", GuideTopic.MEDIA, Icons.Cut, R.string.guide_cutout, R.string.guide_cutout_detail, TryIt.Open(Tool.RETOUCH)),
        Guide("hidedata", GuideTopic.MEDIA, Icons.EyeOff, R.string.guide_hidedata, R.string.guide_hidedata_detail, PHONE),
        Guide("collage", GuideTopic.MEDIA, Icons.Grid, R.string.guide_collage, R.string.guide_collage_detail, PHONE),
        Guide("readyvideo", GuideTopic.MEDIA, Icons.Music, R.string.guide_readyvideo, R.string.guide_readyvideo_detail, PHONE),
        Guide("studio", GuideTopic.MEDIA, Icons.Film, R.string.guide_studio, R.string.guide_studio_detail, TryIt.Open(Tool.EDITOR)),
        Guide("trim", GuideTopic.MEDIA, Icons.Film, R.string.guide_trim, R.string.guide_trim_detail, TryIt.Open(Tool.TRIM)),
        Guide("camera", GuideTopic.MEDIA, Icons.Photo, R.string.guide_camera, R.string.guide_camera_detail, TryIt.Open(Tool.RECORD_VIDEO)),
        Guide("convert", GuideTopic.MEDIA, Icons.Convert, R.string.guide_convert, R.string.guide_convert_detail, TryIt.Open(Tool.CONVERT)),
        Guide("model3d", GuideTopic.MEDIA, Icons.Tool, R.string.guide_model3d, R.string.guide_model3d_detail, PHONE),
        Guide("cutaudio", GuideTopic.MEDIA, Icons.Cut, R.string.guide_cutaudio, R.string.guide_cutaudio_detail, PHONE),
        Guide("webphoto", GuideTopic.MEDIA, Icons.Gallery, R.string.guide_webphoto, R.string.guide_webphoto_detail, TryIt.Open(Tool.WEB)),
        Guide("webvideo", GuideTopic.MEDIA, Icons.Film, R.string.guide_webvideo, R.string.guide_webvideo_detail, TryIt.Open(Tool.WEB)),
        Guide("listen", GuideTopic.LISTEN, BookIcons.Ear, R.string.guide_listen, R.string.guide_listen_detail, TryIt.Open(Tool.BOOKS)),
        Guide("read", GuideTopic.LISTEN, Icons.Wave, R.string.guide_read, R.string.guide_read_detail, TryIt.Open(Tool.READ)),
        Guide("audio", GuideTopic.LISTEN, Icons.Music, R.string.guide_audio, R.string.guide_audio_detail, TryIt.Open(Tool.EXPORT)),
        Guide("backup", GuideTopic.DATA, Icons.Save, R.string.guide_backup, R.string.guide_backup_detail, TryIt.Open(Tool.BACKUP)),
    )

    fun of(id: String?): Guide? = all.firstOrNull { it.id == id }
}

/** Dove si è nelle guide: l'elenco, o una guida. Sta nel modello, così girando il telefono la guida continua da dov'era. */
class GuidesState {
    var open by mutableStateOf(false)
        private set
    var guide by mutableStateOf<Guide?>(null)
        private set

    /** Aperta da uno strumento: tornando indietro si torna lì, non all'elenco. */
    var direct by mutableStateOf(false)
        private set

    /** Lo strumento da aprire, chiesto da «Provalo adesso»: lo apre Strumenti. */
    var pending by mutableStateOf<Tool?>(null)

    /** La pagina della guida aperta, tenuta fra una rotazione e l'altra. */
    internal var page: GuidePage? = null
        private set

    fun showList() {
        open = true
        guide = null
        direct = false
    }

    fun show(g: Guide, fromTool: Boolean = true) {
        open = true
        guide = g
        direct = fromTool
    }

    fun back() {
        if (guide != null && !direct) guide = null else open = false
        if (!open) guide = null
        if (guide == null) drop()
    }

    fun close() {
        open = false
        guide = null
        drop()
    }

    internal fun page(key: String, make: () -> GuidePage): GuidePage = page?.takeIf { it.key == key && !it.gone } ?: make().also {
        drop()
        page = it
    }

    private fun drop() {
        page?.close()
        page = null
    }
}

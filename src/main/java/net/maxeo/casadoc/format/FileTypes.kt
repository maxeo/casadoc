package net.maxeo.casadoc.format

/** Quale schermata mostra un file. */
enum class FileKind(val media: Boolean = false) {
    PHOTO(true), VIDEO(true), AUDIO, PDF,

    /** Tutto quello che si legge come pagina: documenti, fogli, testi, email, modelli 3D… (vedi view/Readers.kt). */
    PAGE,
    ARCHIVE,

    /** Un tipo che l'app non conosce. */
    OTHER,
}

/** Il lettore di un file [FileKind.PAGE]; a ognuno corrisponde un oggetto in view/Readers.kt. */
enum class Reader {
    WORD, EXCEL, POWERPOINT, ODT, ODS, ODP, RTF, DOC, XLS, PPT, XPS, EPUB, FB2, MOBI, COMIC,
    TEXT, WEB, MAIL, CONTACT, CALENDAR, TRACK, PASS, SIGNED, SHORTCUT, DATABASE, NOTEBOOK, FONT, MODEL, CSV, SVG,
}

/** Un tipo di file: i nomi MIME con cui lo si riceve (il primo è quello con cui lo si manda) e chi lo mostra. */
class FileType(val extension: String, val mimes: List<String>, val kind: FileKind, val reader: Reader? = null) {
    val mime get() = mimes.first()
}

/**
 * L'elenco unico dei tipi di file che l'app conosce: per aggiungerne uno si aggiunge una riga qui e, se è una pagina, il suo
 * lettore. Le firme nei primi byte contano più del nome quando dicono qualcosa di certo.
 */
object FileTypes {
    private val types = LinkedHashMap<String, FileType>()

    private fun add(kind: FileKind, reader: Reader?, vararg rows: String) {
        for (row in rows) {
            val (extensions, mimes) = row.split(" = ")
            for (x in extensions.split(' ')) types[x] = FileType(x, mimes.split(' '), kind, reader)
        }
    }

    init {
        add(FileKind.PHOTO, null, "jpg jpeg jpe jfif = image/jpeg", "png apng = image/png", "webp = image/webp", "gif = image/gif", "heic = image/heic", "heif hif = image/heif",
            "avif = image/avif", "bmp dib = image/bmp image/x-ms-bmp", "ico cur = image/x-icon image/vnd.microsoft.icon", "wbmp = image/vnd.wap.wbmp", "tif tiff = image/tiff",
            "psd psb = image/vnd.adobe.photoshop", "ora = image/openraster", "pcraft = image/x-pcraft", "xcf = image/x-xcf image/x-compressed-xcf", "kra = application/x-krita", "dng = image/x-adobe-dng", "cr2 = image/x-canon-cr2", "nef nrw = image/x-nikon-nef", "arw = image/x-sony-arw", "orf = image/x-olympus-orf", "rw2 = image/x-panasonic-rw2",
            "pef = image/x-pentax-pef", "srw = image/x-samsung-srw", "raf = image/x-fuji-raf", "3fr bay cr3 crw dcr erf kdc mos mrw raw rwl sr2 x3f = image/x-raw",
            "dds = image/vnd.ms-dds", "jp2 j2k jpx j2c jpc = image/jp2", "hdr = image/vnd.radiance", "jng mng = image/x-jng", "exr = image/x-exr", "pcd = image/x-photo-cd", "pcx = image/x-pcx", "iff = image/x-iff", "ras = image/x-cmu-raster",
            "sgi rgb rgba bw = image/x-sgi", "xbm = image/x-xbitmap", "xpm = image/x-xpixmap", "tga targa = image/x-tga", "eps = image/x-eps", "pbm pgm ppm pnm pam pfm = image/x-portable-anymap")
        add(FileKind.VIDEO, null, "mp4 m4v = video/mp4", "mov qt = video/quicktime", "3gp 3gpp = video/3gpp", "3g2 = video/3gpp2", "mkv = video/x-matroska", "webm = video/webm",
            "ts mts m2ts = video/mp2t", "avi = video/x-msvideo", "mpg mpeg = video/mpeg", "wmv = video/x-ms-wmv", "asf = video/x-ms-asf", "rm rmvb = application/vnd.rn-realmedia", "flv = video/x-flv", "ogv = video/ogg")
        add(FileKind.AUDIO, null, "mp3 = audio/mpeg", "m4a m4b 3ga = audio/mp4 audio/x-m4a", "aac = audio/aac", "ogg oga = audio/ogg application/ogg", "opus = audio/opus audio/ogg", "flac = audio/flac", "wav = audio/wav audio/x-wav",
            "amr = audio/amr", "awb = audio/amr-wb", "mka weba = audio/webm audio/x-matroska", "mid midi = audio/midi", "imy ota = audio/imelody", "xmf mxmf = audio/mobile-xmf", "rtttl rtx = audio/x-rtttl", "wma = audio/x-ms-wma", "ra = audio/x-realaudio", "aif aiff = audio/x-aiff")
        add(FileKind.PDF, null, "pdf = application/pdf", "ai = application/illustrator application/postscript")
        add(FileKind.ARCHIVE, null, "zip = application/zip application/x-zip-compressed", "7z = application/x-7z-compressed", "rar = application/vnd.rar application/x-rar-compressed", "tar = application/x-tar",
            "gz tgz = application/gzip application/x-gzip", "bz2 tbz2 = application/x-bzip2", "xz txz = application/x-xz", "z = application/x-compress", "zst tzst = application/zstd", "lz4 = application/x-lz4", "lzma = application/x-lzma",
            "jar = application/java-archive", "apk = application/vnd.android.package-archive", "apks xapk apkm = application/octet-stream", "iso = application/x-iso9660-image", "cab = application/vnd.ms-cab-compressed",
            "cpio = application/x-cpio", "deb = application/vnd.debian.binary-package", "lha lzh = application/x-lzh-compressed")
        page(Reader.WORD, "docx dotx = application/vnd.openxmlformats-officedocument.wordprocessingml.document", "docm dotm = application/vnd.ms-word.document.macroEnabled.12")
        page(Reader.EXCEL, "xlsx xltx = application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "xlsm xltm = application/vnd.ms-excel.sheet.macroEnabled.12")
        page(Reader.POWERPOINT, "pptx potx potm = application/vnd.openxmlformats-officedocument.presentationml.presentation", "pptm = application/vnd.ms-powerpoint.presentation.macroEnabled.12",
            "ppsx ppsm = application/vnd.openxmlformats-officedocument.presentationml.slideshow")
        page(Reader.ODT, "odt ott = application/vnd.oasis.opendocument.text", "fodt = application/vnd.oasis.opendocument.text-flat-xml")
        page(Reader.ODS, "ods ots = application/vnd.oasis.opendocument.spreadsheet", "fods = application/vnd.oasis.opendocument.spreadsheet-flat-xml")
        page(Reader.ODP, "odp otp = application/vnd.oasis.opendocument.presentation", "fodp = application/vnd.oasis.opendocument.presentation-flat-xml")
        page(Reader.RTF, "rtf = application/rtf text/rtf")
        page(Reader.DOC, "doc dot = application/msword")
        page(Reader.XLS, "xls xlt = application/vnd.ms-excel")
        page(Reader.PPT, "ppt pps pot = application/vnd.ms-powerpoint")
        page(Reader.XPS, "xps oxps = application/vnd.ms-xpsdocument application/oxps")
        page(Reader.EPUB, "epub = application/epub+zip")
        page(Reader.FB2, "fb2 fbz = application/x-fictionbook+xml")
        page(Reader.MOBI, "mobi prc azw azw3 pdb = application/x-mobipocket-ebook application/vnd.amazon.ebook")
        page(Reader.COMIC, "cbz = application/vnd.comicbook+zip application/x-cbz", "cbr = application/vnd.comicbook-rar application/x-cbr", "cb7 cbt = application/x-cbr")
        page(Reader.WEB, "html htm xhtml = text/html application/xhtml+xml", "mht mhtml = multipart/related message/rfc822")
        page(Reader.MAIL, "eml emlx = message/rfc822", "msg oft = application/vnd.ms-outlook", "mbox = application/mbox", "tnef = application/ms-tnef application/vnd.ms-tnef")
        page(Reader.CONTACT, "vcf vcard = text/vcard text/x-vcard")
        page(Reader.CALENDAR, "ics ical ifb = text/calendar")
        page(Reader.TRACK, "gpx = application/gpx+xml", "kml = application/vnd.google-earth.kml+xml", "kmz = application/vnd.google-earth.kmz", "geojson = application/geo+json", "tcx = application/vnd.garmin.tcx+xml")
        page(Reader.PASS, "pkpass = application/vnd.apple.pkpass")
        page(Reader.SIGNED, "p7m = application/pkcs7-mime application/x-pkcs7-mime")
        page(Reader.SHORTCUT, "url webloc = application/x-mswinurl", "torrent = application/x-bittorrent")
        page(Reader.DATABASE, "db sqlite sqlite3 db3 = application/vnd.sqlite3 application/x-sqlite3")
        page(Reader.NOTEBOOK, "ipynb = application/x-ipynb+json")
        page(Reader.FONT, "ttf = font/ttf", "otf = font/otf", "woff = font/woff", "woff2 = font/woff2", "ttc = font/collection")
        page(Reader.MODEL, "stl = model/stl application/sla application/vnd.ms-pki.stl", "3mf = model/3mf application/vnd.ms-package.3dmanufacturing-3dmodel+xml", "obj = model/obj", "ply = model/ply", "glb = model/gltf-binary",
            "gltf = model/gltf+json", "gcode bgcode = text/x.gcode", "step stp = model/step", "dxf = image/vnd.dxf")
        page(Reader.CSV, "csv psv ssv = text/csv text/comma-separated-values", "tsv tab = text/tab-separated-values")
        page(Reader.SVG, "svg svgz = image/svg+xml", "emf emz = image/emf image/x-emf", "wmf wmz = image/wmf image/x-wmf")
        page(Reader.TEXT, "txt text log nfo diz lst out = text/plain", "md markdown = text/markdown", "json json5 jsonc jsonl ndjson webmanifest har otio = application/json",
            "xml xsd xsl xslt plist rss atom opml wsdl fcpxml = text/xml application/xml", "yaml yml = application/yaml text/yaml", "toml = application/toml",
            "ini cfg conf config properties env editorconfig gitignore reg inf = text/plain", "srt sub ass ssa = application/x-subrip", "vtt = text/vtt", "lrc = text/plain", "m3u m3u8 pls = audio/x-mpegurl",
            "sql = application/sql", "js mjs cjs = text/javascript", "ts tsx jsx = text/plain", "css scss sass less = text/css", "kt kts java scala groovy gradle = text/x-java", "py = text/x-python", "sh bash zsh = application/x-sh",
            "bat cmd ps1 = text/plain", "c h cpp hpp cc cs go rs swift dart php rb pl lua r jl vb pas asm m mm mk = text/plain", "razor cshtml vue svelte jinja j2 = text/plain", "diff patch = text/x-diff", "tex bib = text/x-tex",
            "scad sculta ino = text/plain", "dockerfile makefile cmake = text/plain", "pem crt cer key pub asc = application/x-pem-file")
        // «.ts» è quasi sempre codice o quasi sempre video a seconda di chi lo manda: lo dicono i primi byte (vedi kindOf)
        types.remove("ts")
    }

    private fun page(reader: Reader, vararg rows: String) = add(FileKind.PAGE, reader, *rows)

    private val byMime: Map<String, FileType> = HashMap<String, FileType>().apply { for (t in types.values) for (m in t.mimes) if (m != "application/octet-stream") putIfAbsent(m, t) }

    val all: Collection<FileType> get() = types.values

    fun extensionOf(name: String) = name.substringAfterLast('.', "").lowercase()

    /** Il tipo di un file dal nome o, se il nome non dice niente, da come è stato mandato. */
    fun of(name: String, mime: String = ""): FileType? =
        SPECIAL[name.lowercase()]?.let(types::get) ?: types[extensionOf(name)] ?: byMime[mime.substringBefore(';').trim().lowercase()]

    fun mimeOf(name: String): String? = of(name)?.mime

    /** Quanti byte iniziali servono a [kindOf]. */
    const val HEAD = 512

    /** Chi mostra il file che comincia con [b]. */
    fun kindOf(b: ByteArray, name: String = "", mime: String = ""): FileKind {
        val known = of(name, mime)
        val signed = when {
            CasadocFormat.sniffImage(b) != null -> FileKind.PHOTO
            CasadocFormat.isPdf(b) -> FileKind.PDF
            b.has(4, "ftyp") && b.size >= 12 -> when (String(b, 8, 4, Charsets.ISO_8859_1)) {
                in HEIF_BRANDS -> FileKind.PHOTO
                "M4A ", "M4B " -> FileKind.AUDIO
                else -> if (known?.kind == FileKind.AUDIO) FileKind.AUDIO else FileKind.VIDEO
            }
            b.has(0, 0x1a, 0x45, 0xdf, 0xa3) -> if (known?.kind == FileKind.AUDIO) FileKind.AUDIO else FileKind.VIDEO
            b.has(0, "GIF8") || b.has(30, "mimetypeimage/openraster") || b.has(30, "mimetypeapplication/x-krita") || b.has(0, "gimp xcf ") -> FileKind.PHOTO
            b.has(0, "ID3") || b.has(0, "fLaC") || b.has(0, "#!AMR") || b.has(0, "MThd") || b.has(0, "RIFF") && b.has(8, "WAVE") -> FileKind.AUDIO
            b.has(0, "OggS") -> if (known?.kind == FileKind.VIDEO) FileKind.VIDEO else FileKind.AUDIO
            b.has(0, "RIFF") && b.has(8, "AVI ") -> FileKind.VIDEO
            b.has(0, 0x47) && b.has(188, 0x47) && b.has(376, 0x47) -> FileKind.VIDEO
            b.has(0, "Rar!") || b.has(0, 0x37, 0x7a, 0xbc, 0xaf, 0x27, 0x1c) || b.has(257, "ustar") || b.has(0, 0x1f, 0x8b) || b.has(0, 0xfd, 0x37, 0x7a, 0x58, 0x5a) || b.has(0, 0x28, 0xb5, 0x2f, 0xfd) ->
                // fumetti, disegni compressi e simili sono archivi con un lettore loro
                if (known != null && known.kind != FileKind.OTHER) known.kind else FileKind.ARCHIVE
            else -> null
        }
        if (signed != null) return signed
        val text = looksLikeText(b)
        return when {
            known == null -> if (text && b.isNotEmpty()) (if (extensionOf(name).isEmpty() || mime.startsWith("text/") || extensionOf(name) == "ts") FileKind.PAGE else FileKind.OTHER) else FileKind.OTHER
            // i disegni di Illustrator sono PDF, tranne quelli di vent'anni fa; un documento firmato può aver perso il «.p7m»
            known.kind == FileKind.PDF -> if (CasadocFormat.isSignedPdf(b)) FileKind.PDF else FileKind.OTHER
            // un file di testo non ha byte a zero, tranne quelli in UTF-16 che cominciano con un segno loro
            (known.reader == Reader.TEXT || known.reader == Reader.CSV) && !text -> FileKind.OTHER
            else -> known.kind
        }
    }

    /** Il lettore di un file che [kindOf] dà per pagina: quello del suo tipo, o il testo. */
    fun readerOf(name: String, mime: String = ""): Reader = of(name, mime)?.reader ?: Reader.TEXT

    fun looksLikeText(b: ByteArray) = b.none { it == 0.toByte() } || b.has(0, 0xff, 0xfe) || b.has(0, 0xfe, 0xff)

    // file che si riconoscono dal nome intero
    private val SPECIAL = mapOf("dockerfile" to "dockerfile", "makefile" to "makefile", "winmail.dat" to "tnef")

    private val HEIF_BRANDS = setOf("heic", "heix", "heim", "heis", "hevc", "hevx", "mif1", "msf1", "avif", "avis", "crx ")

    private fun ByteArray.has(at: Int, vararg bytes: Int) = size >= at + bytes.size && bytes.indices.all { this[at + it] == bytes[it].toByte() }

    private fun ByteArray.has(at: Int, text: String) = size >= at + text.length && text.indices.all { this[at + it] == text[it].code.toByte() }
}

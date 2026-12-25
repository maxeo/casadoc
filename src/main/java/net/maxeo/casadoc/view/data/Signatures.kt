package net.maxeo.casadoc.view.data

import androidx.annotation.StringRes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr

/** Che cosa sembra un file dai suoi primi byte, per quelli che l'app non apre. */
internal object Signatures {
    private class Signature(val at: Int, val bytes: String, @StringRes val kind: Int, val word: String? = null)

    // i byte si scrivono come caratteri, uno per byte
    private val all = listOf(
        Signature(0, "MZ", R.string.data_kind_windows_program), Signature(0, "\u007fELF", R.string.data_kind_elf), Signature(0, "\u00cf\u00fa\u00ed\u00fe", R.string.data_kind_mac_program),
        Signature(0, "\u00fe\u00ed\u00fa\u00ce", R.string.data_kind_mac_program), Signature(0, "\u00ca\u00fe\u00ba\u00be", R.string.data_kind_java_class), Signature(0, "dex\n", R.string.data_kind_dex), Signature(0, "\u0000asm", R.string.data_kind_wasm),
        Signature(0, "PK\u0003\u0004", R.string.data_kind_zip), Signature(0, "PK\u0005\u0006", R.string.data_kind_zip_empty), Signature(0, "Rar!", R.string.data_kind_rar), Signature(0, "7z\u00bc\u00af", R.string.data_kind_7z),
        Signature(0, "\u001f\u008b", R.string.data_kind_compressed, "gzip"), Signature(0, "BZh", R.string.data_kind_compressed, "bzip2"), Signature(0, "\u00fd7zXZ", R.string.data_kind_compressed, "xz"), Signature(0, "(\u00b5/\u00fd", R.string.data_kind_compressed, "zstd"),
        Signature(0, "\u0004\"M\u0018", R.string.data_kind_compressed, "lz4"), Signature(257, "ustar", R.string.data_kind_tar), Signature(0x8001, "CD001", R.string.data_kind_iso), Signature(0, "MSCF", R.string.data_kind_cab), Signature(0, "!<arch>\ndebian", R.string.data_kind_deb),
        Signature(0, "!<arch>", R.string.data_kind_code_library), Signature(0, "\u00ed\u00ab\u00ee\u00db", R.string.data_kind_rpm), Signature(0, "SQLite format 3", R.string.data_kind_sqlite), Signature(4, "Standard Jet DB", R.string.data_kind_access),
        Signature(4, "Standard ACE DB", R.string.data_kind_access), Signature(0, "\u0003\u00d9\u00a2\u009a", R.string.data_kind_keepass), Signature(0, "\u00d0\u00cf\u0011\u00e0\u00a1\u00b1\u001a\u00e1", R.string.data_kind_old_office),
        Signature(0, "!BDN", R.string.data_kind_pst), Signature(0, "%PDF", R.string.data_kind_pdf), Signature(0, "%!PS", R.string.data_kind_postscript), Signature(0, "{\\rtf", R.string.data_kind_rtf), Signature(0, "ITSF", R.string.data_kind_chm),
        Signature(0, "\u0089PNG", R.string.data_kind_image, "PNG"), Signature(0, "\u00ff\u00d8\u00ff", R.string.data_kind_image, "JPEG"), Signature(0, "GIF8", R.string.data_kind_image, "GIF"), Signature(0, "8BPS", R.string.data_kind_photoshop), Signature(0, "II*\u0000", R.string.data_kind_image, "TIFF"),
        Signature(0, "MM\u0000*", R.string.data_kind_image, "TIFF"), Signature(0, "BM", R.string.data_kind_image, "BMP"), Signature(8, "WEBP", R.string.data_kind_image, "WebP"), Signature(4, "ftyp", R.string.data_kind_mp4), Signature(0, "\u001aE\u00df\u00a3", R.string.data_kind_matroska),
        Signature(8, "AVI ", R.string.data_kind_avi), Signature(8, "WAVE", R.string.data_kind_audio, "WAV"), Signature(0, "FLV\u0001", R.string.data_kind_flash), Signature(0, "OggS", R.string.data_kind_audio, "Ogg"), Signature(0, "ID3", R.string.data_kind_audio, "MP3"), Signature(0, "fLaC", R.string.data_kind_audio, "FLAC"),
        Signature(0, "\u0030\u0026\u00b2\u0075", R.string.data_kind_windows_media), Signature(0, "wOFF", R.string.data_kind_web_font), Signature(0, "wOF2", R.string.data_kind_web_font), Signature(0, "OTTO", R.string.data_kind_opentype),
        Signature(0, "\u0000\u0001\u0000\u0000\u0000", R.string.data_kind_truetype), Signature(0, "AC10", R.string.data_kind_dwg), Signature(0, "BLENDER", R.string.data_kind_blender), Signature(0, "glTF", R.string.data_kind_glb),
        Signature(0, "L\u0000\u0000\u0000\u0001\u0014\u0002\u0000", R.string.data_kind_windows_shortcut), Signature(0, "bplist", R.string.data_kind_plist), Signature(0, "d8:announce", R.string.data_kind_torrent), Signature(0, "PAR1", R.string.data_kind_parquet),
        Signature(0, "\u0089HDF", R.string.data_kind_hdf5), Signature(0, "RIFF", R.string.data_kind_riff), Signature(0, "CrAU", R.string.data_kind_android_update), Signature(0, "ANDROID!", R.string.data_kind_android_boot), Signature(0, "ANDROID BACKUP", R.string.data_kind_android_backup),
        Signature(0, "-----BEGIN PGP", R.string.data_kind_pgp), Signature(0, "Salted__", R.string.data_kind_openssl), Signature(0, "LUKS\u00ba\u00be", R.string.data_kind_luks), Signature(0, "conectix", R.string.data_kind_virtual_disk), Signature(0, "vhdxfile", R.string.data_kind_virtual_disk),
        Signature(0, "KDMV", R.string.data_kind_virtual_disk_of, "VMware"), Signature(0, "QFI\u00fb", R.string.data_kind_virtual_disk_of, "QEMU"), Signature(0, "regf", R.string.data_kind_registry), Signature(0, "\u00ed\u00fe\u00ed\u00fe", R.string.data_kind_java_keys),
    ).sortedByDescending { it.bytes.length }

    /** Quanti byte iniziali servono a [nameOf]. */
    const val HEAD = 0x8010

    /** Coll'articolo, da mettere dopo «Sembra». */
    fun nameOf(b: ByteArray): String? = all.firstOrNull { s -> b.size >= s.at + s.bytes.length && s.bytes.indices.all { b[s.at + it].toInt() and 0xff == s.bytes[it].code } }?.let { if (it.word == null) tr(it.kind) else tr(it.kind, it.word) }
}

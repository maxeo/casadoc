package net.maxeo.casadoc.video.exchange

import java.io.File

/** I formati coi quali un montaggio passa ad altri programmi. */
enum class ExchangeFormat(val extension: String) {
    /** Final Cut Pro 7 XML (xmeml 5): DaVinci Resolve, Premiere Pro. */
    XMEML("xml"),

    /** FCPXML 1.9: Final Cut Pro. */
    FCPXML("fcpxml"),

    /** OpenTimelineIO. */
    OTIO("otio"),
}

enum class MediaKind { VIDEO, PHOTO, AUDIO }

/**
 * Quello che serve sapere di un file: lo legge chi chiama, qui non c'è Android. [length] è in microsecondi (0 se non si sa, o per una foto), [fps] sono i
 * fotogrammi al secondo, in media se la frequenza è [variable] (0 se non si sanno), [width] e [height] quelli scritti nel file, prima di [rotation].
 */
data class MediaInfo(
    val kind: MediaKind, val length: Long = 0, val fps: Double = 0.0, val variable: Boolean = false, val width: Int = 0, val height: Int = 0, val rotation: Int = 0,
    val channels: Int = 0, val sampleRate: Int = 48_000, val bytes: Long = 0,
) {
    val audio get() = channels > 0

    /** Larghezza e altezza come si vedono. */
    val shown get() = if (rotation % 180 != 0) height to width else width to height
}

/** Quello che in un formato non passa, o passa cambiato. Le parole le mette l'interfaccia. */
enum class LossKind {
    /** Sfocature, bagliori e gli altri che lavorano sull'immagine. */
    EFFECTS,
    COLORS,
    /** Lo sfondo di un colore resta. */
    GREEN_SCREEN,
    /** «Tieni»: di là si vede tutta l'immagine. */
    KEEP,
    /** I pezzi che si muovono, o seguono un volto, restano dove sono all'inizio. */
    MOVES,
    /** Bordo, angoli, cerchio e sfumatura: passa il riquadro. */
    FRAME_STYLE,
    /** La linea obliqua fra le due metà diventa dritta. */
    SLANTED_SPLIT,
    /** Un riquadro dove tutto quello che sta sotto si restringe: sotto resta intero. */
    COMPOSITE,
    /** Ruotati e specchiati: di là si vedono com'erano. */
    TURN,
    /** Rallentati e accelerati: di là vanno a velocità normale, e quello che viene dopo si sposta con loro. */
    SPEED,
    /** I fotogrammi ritoccati: di là la ripresa si vede com'era. */
    FRAME_EDITS,
    /** Grandezza, colore e sfondo delle scritte. */
    TEXT_STYLE,
    /** Il video o un audio che compaiono o spariscono piano: di là cominciano e finiscono di colpo. */
    FADES,
    /** Un passaggio diventato dissolvenza. */
    TRANSITION_KIND,
    /** Più corto: ai bordi dei file non c'è altro video. */
    TRANSITION_SHORTENED,
    TRANSITION_DROPPED,
    /** Riduzione del rumore e voce più chiara. */
    VOICE,
    /** La musica non si abbassa quando qualcuno parla. */
    DUCKING,
    /** Oltre i 12 decibel. */
    VOLUME_LIMITED,
    /** Il formato non ha un volume, una posizione o dei testi che gli altri programmi capiscano. */
    VOLUME,
    POSITION,
    TITLES,
    /** Un video a frequenza variabile: i tagli possono scostarsi. */
    VARIABLE_RATE,
    /** File che non ci sono più: nel progetto restano, nello ZIP no. */
    MISSING_FILES,
}

/** Quante volte succede. */
data class Loss(val kind: LossKind, val count: Int)

/** Quello che di un file altrui non si è capito, o si è adattato. */
enum class NoteKind {
    EFFECTS,
    /** Rallentamenti, accelerazioni e fermi immagine: il pezzo va a velocità normale. */
    SPEED,
    /** Valori che cambiano nel tempo: vale il primo. */
    ANIMATION,
    /** Una posizione che qui non si può dare uguale: rotazioni, ritagli liberi, un pezzo rimpicciolito nella striscia di base. */
    POSITION,
    /** Un passaggio diventato dissolvenza, o senza due pezzi attorno. */
    TRANSITIONS,
    /** Montaggi dentro il montaggio, multicamera e simili: al loro posto c'è il nero. */
    COMPOUND,
    /** Sfondi, barre e altri elementi generati. */
    GENERATORS,
    AUDIO_FADES,
    MARKERS,
    /** Nel file ci sono altri montaggi: si apre il primo. */
    MORE_TIMELINES,
    /** Il primo pezzo ha un'altra forma, e da noi la decide lui. */
    FRAME_SHAPE,
    /** Pezzi troppo corti, lasciati fuori. */
    TOO_SHORT,
    /** Elementi che non si conoscono. */
    UNKNOWN,
}

data class Note(val kind: NoteKind, val count: Int)

/** Le conta, nell'ordine dell'enum. */
internal class Tally<K : Enum<K>> {
    private val counts = HashMap<K, Int>()

    fun add(kind: K, count: Int = 1) {
        if (count > 0) counts[kind] = (counts[kind] ?: 0) + count
    }

    fun <T> list(make: (K, Int) -> T) = counts.entries.sortedBy { it.key.ordinal }.map { make(it.key, it.value) }
}

/** Un file da mettere nello ZIP, come `media/`[name]. */
data class ExportMedia(val file: File, val name: String, val bytes: Long)

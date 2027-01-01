package net.maxeo.casadoc.video

import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/** Come si nasconde: [COVER] è un colore pieno. */
enum class ZoneKind { COVER, PIXELS, BLUR }

enum class ZoneShape { OVAL, RECTANGLE, FREE }

/**
 * Una zona nascosta di un pezzo, da [start] a [end]. Tutti i tempi sono del file del pezzo e le misure vanno da 0 a 1 dell'immagine già dritta, larghezza e altezza
 * ognuna per conto suo: così dividendo, spostando o rallentando il pezzo la zona resta sulla sua immagine.
 *
 * [points] è la forma intorno al suo centro, a grandezza 1: per ovale e rettangolo un punto solo, metà larghezza e metà altezza; per la forma libera [FREE_POINTS]
 * punti lungo il bordo. [keys] dice dov'è: almeno una, in ordine di tempo. Prima della prima e dopo l'ultima resta ferma.
 */
data class HiddenZone(val id: String, val start: Long, val end: Long, val kind: ZoneKind, val shape: ZoneShape, val points: List<PairPoint>, val keys: List<ZoneKey>) {
    /** Dov'è e com'è la forma all'istante [time] del file. */
    fun at(time: Long): ZoneNow {
        val next = keys.indexOfFirst { it.at >= time }
        if (next <= 0) return now(if (next < 0) keys.last() else keys.first())
        val (a, b) = keys[next - 1] to keys[next]
        if (b.at == time) return now(b)
        val f = ((time - a.at).toDouble() / (b.at - a.at)).toFloat()
        fun mix(from: Float, to: Float) = from + (to - from) * f
        val (p, q) = pointsOf(a) to pointsOf(b)
        return ZoneNow(id, kind, shape, mix(a.x, b.x), mix(a.y, b.y), mix(a.scale, b.scale), a.turn + turning(a.turn, b.turn) * f,
            if (p === q || p == q) p else p.zip(q) { s, t -> PairPoint(mix(s.x, t.x), mix(s.y, t.y)) })
    }

    private fun now(k: ZoneKey) = ZoneNow(id, kind, shape, k.x, k.y, k.scale, k.turn, pointsOf(k))

    fun pointsOf(k: ZoneKey) = k.points ?: points

    /** La stessa zona coi tempi spostati di [by]. */
    fun later(by: Long) = if (by == 0L) this else copy(start = start + by, end = end + by, keys = keys.map { it.copy(at = it.at + by) })

    /** Con la forma corretta in [key], che prende il posto di quella dello stesso istante; senza [ZoneKey.points] ha la forma che c'era lì. */
    fun with(key: ZoneKey): HiddenZone {
        val drawn = key.points ?: at(key.at).points
        return copy(keys = (keys.filter { it.at != key.at } + key.copy(points = drawn)).sortedBy { it.at }).untwisted()
    }

    /** La zona intera spostata, ingrandita e girata di quanto [key] è lontana da com'era in quell'istante: le correzioni si muovono tutte insieme. */
    fun moved(key: ZoneKey): HiddenZone {
        val now = at(key.at)
        val grow = key.scale / now.scale
        return copy(points = key.points ?: points, keys = keys.map { k ->
            k.copy(x = (k.x + key.x - now.x).coerceIn(PLACE), y = (k.y + key.y - now.y).coerceIn(PLACE), scale = (k.scale * grow).coerceIn(SCALE), turn = ((k.turn + key.turn - now.turn) % 360 + 360) % 360,
                points = if (key.points == null) k.points else null)
        }).untwisted()
    }

    /**
     * Ogni forma libera coi punti nell'ordine che segue quella prima: partendo da un altro, in mezzo si attorciglierebbe. La forma si tiene nella correzione solo
     * dove non è quella della zona.
     */
    fun untwisted(): HiddenZone {
        var before = points
        return copy(keys = keys.map { k ->
            val own = pointsOf(k)
            before = if (shape == ZoneShape.FREE) ZonePoints.aligned(own, before) else own
            k.copy(points = before.takeIf { it != points })
        })
    }

    /** Senza la correzione all'istante [at]; l'ultima rimasta non si toglie. */
    fun without(at: Long) = if (keys.size < 2) this else copy(keys = keys.filter { it.at != at })

    companion object {
        const val FREE_POINTS = 32

        /** Quante per pezzo. */
        const val MOST = 8

        val SCALE = .02f..50f

        /** Quanto può uscire dall'immagine il centro. */
        val PLACE = -1f..2f

        /** Più stretta di così, una zona non copre niente. */
        const val THINNEST = .002f

        /** Da [a] a [b], in gradi, per la via più breve: da 359 a 1 sono 2. */
        fun turning(a: Float, b: Float): Float = ((b - a) % 360 + 540) % 360 - 180
    }
}

/** La forma corretta all'istante [at] del file: il centro, quanto è ingrandita e girata, in gradi in senso orario; [points] solo se la forma non è quella della zona. */
data class ZoneKey(val at: Long, val x: Float, val y: Float, val scale: Float = 1f, val turn: Float = 0f, val points: List<PairPoint>? = null)

/** Una zona a un istante preciso. */
data class ZoneNow(val id: String, val kind: ZoneKind, val shape: ZoneShape, val x: Float, val y: Float, val scale: Float, val turn: Float, val points: List<PairPoint>) {
    /** Il bordo della forma prima di ingrandirla, girarla e metterla al suo posto. */
    val base: List<PairPoint> get() = when (shape) {
        ZoneShape.FREE -> points
        ZoneShape.RECTANGLE -> points.single().let { (w, h) -> listOf(PairPoint(-w, -h), PairPoint(w, -h), PairPoint(w, h), PairPoint(-w, h)) }
        // un poligono un filo più grande: i suoi lati non entrano nell'ovale
        ZoneShape.OVAL -> points.single().let { (w, h) -> (cos(PI / SIDES)).toFloat().let { k -> List(SIDES) { i -> (2 * PI * i / SIDES).let { PairPoint(w * cos(it).toFloat() / k, h * sin(it).toFloat() / k) } } } }
    }

    /** Il bordo nell'immagine, che ha la forma [aspect]. */
    fun outline(aspect: Float): List<PairPoint> {
        val r = turn * PI / 180
        val (c, s) = cos(r).toFloat() * scale to sin(r).toFloat() * scale
        return base.map { PairPoint(x + (it.x * aspect * c - it.y * s) / aspect, y + it.x * aspect * s + it.y * c) }
    }

    private companion object {
        const val SIDES = 48
    }
}

/** Quali zone si vedono in un fotogramma. Nel dubbio si copre: ai bordi del tratto conta anche chi è appena fuori. */
object ZoneTimes {
    /** I tempi dei fotogrammi ballano, e quello che si vede a un istante è cominciato un po' prima. */
    const val EDGE = 50_000L

    /**
     * Le zone sul fotogramma che nel file sta all'istante [time], di un pezzo che ne fa vedere il tratto da [from] a [until]. Una zona che c'è dall'inizio del
     * pezzo, o fino alla fine, vale anche per i fotogrammi a cavallo del taglio, comunque siano distanti.
     */
    fun on(zones: List<HiddenZone>, time: Long, from: Long, until: Long): List<ZoneNow> = if (zones.isEmpty()) emptyList() else zones.filter { covers(it, time, from, until) }.map { it.at(time) }

    private fun covers(z: HiddenZone, time: Long, from: Long, until: Long) =
        (time >= z.start - EDGE || z.start <= from + EDGE && z.end > from - EDGE && time <= from) && (time <= z.end + EDGE || z.end >= until - EDGE && z.start < until + EDGE && time >= until)

    /**
     * Per un'immagine di cui si sa solo che nel file sta fra [first] e [last]: la forma in tutti i posti in cui può essere, l'ultima quella di [time].
     */
    fun around(zones: List<HiddenZone>, time: Long, first: Long, last: Long, from: Long, until: Long): List<ZoneNow> {
        if (zones.isEmpty()) return emptyList()
        if (last <= first) return on(zones, time, from, until)
        val inside = zones.flatMap { z -> listOf(z.start, z.end) + z.keys.map { it.at } }.filter { it in first..last }
        val steps = (0..STEPS).map { first + (last - first) * it / STEPS }
        return ((steps + inside).filter { it != time }.distinct().sorted() + time).flatMap { on(zones, it, from, until) }.distinct()
    }

    /** Abbastanza fitti perché fra un posto e il seguente, a distanza di pochi fotogrammi, non resti niente di scoperto. */
    private const val STEPS = 4
}

/** I conti sul bordo delle forme libere. */
object ZonePoints {
    /** Il centro e la forma intorno a lui, da un bordo disegnato a mano in un'immagine di forma [aspect]; null se è troppo piccola. */
    fun of(line: List<PairPoint>, aspect: Float): Pair<PairPoint, List<PairPoint>>? {
        if (line.size < 3) return null
        val (l, r) = line.minOf { it.x } to line.maxOf { it.x }
        val (t, b) = line.minOf { it.y } to line.maxOf { it.y }
        val center = PairPoint(tidy((l + r) / 2), tidy((t + b) / 2))
        val points = resampled(line, aspect).map { PairPoint(tidy(it.x - center.x), tidy(it.y - center.y)) }
        return if (thick(points)) center to points else null
    }

    /** [HiddenZone.FREE_POINTS] punti alla stessa distanza lungo il bordo chiuso [line]. */
    fun resampled(line: List<PairPoint>, aspect: Float): List<PairPoint> {
        fun far(a: PairPoint, b: PairPoint) = hypot((b.x - a.x) * aspect, b.y - a.y)
        val sides = line.indices.map { far(line[it], line[(it + 1) % line.size]) }
        val step = sides.sum() / HiddenZone.FREE_POINTS
        if (step <= 0) return List(HiddenZone.FREE_POINTS) { line.first() }
        var side = 0
        var before = 0f
        return List(HiddenZone.FREE_POINTS) { i ->
            val want = step * i
            while (side < sides.lastIndex && before + sides[side] < want) before += sides[side++]
            val f = if (sides[side] > 0) ((want - before) / sides[side]).coerceIn(0f, 1f) else 0f
            val (a, b) = line[side] to line[(side + 1) % line.size]
            PairPoint(a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f)
        }
    }

    /**
     * [points] nell'ordine che va più vicino a [to], punto per punto: partendo da un altro, o girando al contrario, in mezzo la forma si attorciglierebbe.
     */
    fun aligned(points: List<PairPoint>, to: List<PairPoint>): List<PairPoint> {
        if (points.size != to.size) return points
        val n = points.size
        fun way(back: Boolean, from: Int) = List(n) { points[Math.floorMod(if (back) from - it else from + it, n)] }
        return listOf(false, true).flatMap { back -> (0 until n).map { way(back, it) } }.minBy { all -> all.indices.sumOf { i -> ((all[i].x - to[i].x) * (all[i].x - to[i].x) + (all[i].y - to[i].y) * (all[i].y - to[i].y)).toDouble() } }
    }

    /** Se la forma copre qualcosa: né un punto né una linea. */
    fun thick(points: List<PairPoint>): Boolean {
        val wide = points.maxOf { it.x } - points.minOf { it.x }
        val high = points.maxOf { it.y } - points.minOf { it.y }
        val area = points.indices.sumOf { i -> points[i].let { a -> points[(i + 1) % points.size].let { b -> (a.x * b.y - b.x * a.y).toDouble() } } } / 2
        return wide >= HiddenZone.THINNEST && high >= HiddenZone.THINNEST && abs(area) >= HiddenZone.THINNEST * HiddenZone.THINNEST
    }

    /** Un decimillesimo dell'immagine è meno di mezzo punto anche in 4K, e si scrive in poco. */
    fun tidy(value: Float) = (value * 10_000).roundToInt() / 10_000f

    /** Quanto ([x], [y]) è lontano dalla forma dentro il bordo [line]; 0 se è dentro. Tutto in punti. */
    fun distance(line: List<PairPoint>, x: Float, y: Float): Float {
        var least = Float.MAX_VALUE
        var winding = 0
        for (i in line.indices) {
            val (a, b) = line[i] to line[(i + 1) % line.size]
            val (vx, vy) = b.x - a.x to b.y - a.y
            val long = vx * vx + vy * vy
            val t = if (long == 0f) 0f else (((x - a.x) * vx + (y - a.y) * vy) / long).coerceIn(0f, 1f)
            least = minOf(least, hypot(x - a.x - vx * t, y - a.y - vy * t))
            // quante volte il bordo gli gira intorno: dove una forma disegnata a mano si incrocia, è dentro comunque
            val side = vx * (y - a.y) - vy * (x - a.x)
            if (a.y <= y) { if (b.y > y && side > 0) winding++ } else if (b.y <= y && side < 0) winding--
        }
        return if (winding != 0) 0f else least
    }
}

/** Le modifiche alle zone, senza Android. */
object ZoneEdits {
    /** Il nome con cui si dicono le zone del pezzo [id], o quelle della sua seconda ripresa. */
    fun key(id: String, second: Boolean) = if (second) "$id/2" else id

    /** Le zone del pezzo [id], di A o di un'altra traccia; con [second] quelle della sua seconda ripresa. */
    fun of(p: VideoProject, id: String, second: Boolean = false): List<HiddenZone> =
        p.clips.find { it.id == id }?.let { if (second) it.second?.zones else it.zones } ?: p.overlays.find { it.id == id }?.zones.orEmpty()

    fun change(p: VideoProject, id: String, second: Boolean = false, change: (List<HiddenZone>) -> List<HiddenZone>): VideoProject = p.copy(
        clips = p.clips.map { c -> if (c.id != id) c else if (second) c.copy(second = c.second?.let { it.copy(zones = change(it.zones)) }) else c.copy(zones = change(c.zones)) },
        overlays = p.overlays.map { if (it.id == id) it.copy(zones = change(it.zones)) else it },
    )

    fun file(p: VideoProject, id: String): File? = p.clips.find { it.id == id }?.file ?: p.overlays.find { it.id == id }?.file

    /** Se qualche pezzo fatto col file [file] ne ha. */
    fun on(p: VideoProject, file: File) = p.clips.any { it.file == file && it.zones.isNotEmpty() || it.second?.file == file && it.second.zones.isNotEmpty() } || p.overlays.any { it.file == file && it.zones.isNotEmpty() }

    /** Tutte, pezzo per pezzo. */
    fun all(p: VideoProject) = (p.clips.flatMap { listOf(it.id to it.zones, key(it.id, true) to it.second?.zones.orEmpty()) } + p.overlays.map { it.id to it.zones }).filter { it.second.isNotEmpty() }

    /** Se il montaggio ha zone nascoste, anche in un tratto che adesso non si vede. */
    fun any(p: VideoProject) = p.clips.any { it.zones.isNotEmpty() || it.second?.zones?.isNotEmpty() == true } || p.overlays.any { it.zones.isNotEmpty() }

    /**
     * Un pezzo che andava da [from] a [until] adesso va da [start] a [end]: una zona che arrivava fino al bordo ci arriva ancora. Se no, riallungandolo, il
     * tratto in più si vedrebbe scoperto. Quando il pezzo si accorcia le zone restano com'erano.
     */
    fun stretched(zones: List<HiddenZone>, from: Long, until: Long, start: Long, end: Long): List<HiddenZone> = if (start >= from && end <= until) zones else zones.map {
        it.copy(start = if (start < from && it.start <= from + ZoneTimes.EDGE) minOf(start, it.start) else it.start, end = if (end > until && it.end >= until - ZoneTimes.EDGE) max(end, it.end) else it.end)
    }

    /** Le stesse zone sull'immagine che prima era messa come [old] e adesso come [new]: seguono quello che coprono. */
    fun posed(zones: List<HiddenZone>, old: Pose, new: Pose): List<HiddenZone> {
        if (old == new) return zones
        fun moved(x: Float, y: Float) = old.source(x, y).let { (u, v) -> new.place(u, v) }
        val (ox, oy) = moved(0f, 0f)
        fun shape(z: HiddenZone, points: List<PairPoint>) = points.map { p ->
            val (x, y) = moved(p.x, p.y)
            if (z.shape == ZoneShape.FREE) PairPoint(ZonePoints.tidy(x - ox), ZonePoints.tidy(y - oy)) else PairPoint(ZonePoints.tidy(abs(x - ox)), ZonePoints.tidy(abs(y - oy)))
        }
        return zones.map { z ->
            z.copy(points = shape(z, z.points), keys = z.keys.map { k ->
                val (x, y) = moved(k.x, k.y)
                k.copy(x = x, y = y, turn = if (old.mirror != new.mirror) -k.turn else k.turn, points = k.points?.let { shape(z, it) })
            })
        }
    }

    /** Se [z] si capisce tutta e copre qualcosa. Chi legge un progetto si ferma se no: una zona saltata in silenzio mostrerebbe quello che nascondeva. */
    fun sound(z: HiddenZone): Boolean {
        fun shape(points: List<PairPoint>) = points.all { it.x.isFinite() && it.y.isFinite() && abs(it.x) <= 2 && abs(it.y) <= 2 } && when (z.shape) {
            ZoneShape.FREE -> points.size == HiddenZone.FREE_POINTS && ZonePoints.thick(points)
            else -> points.size == 1 && points[0].x * 2 >= HiddenZone.THINNEST && points[0].y * 2 >= HiddenZone.THINNEST
        }
        return z.end > z.start && z.keys.isNotEmpty() && z.keys.zipWithNext().all { (a, b) -> a.at < b.at } && shape(z.points) && z.keys.all { k ->
            k.x in HiddenZone.PLACE && k.y in HiddenZone.PLACE && k.scale in HiddenZone.SCALE && k.turn.isFinite() && (k.points == null || shape(k.points))
        }
    }
}

package net.maxeo.casadoc.photo.decode.jp2

/** Un tratto di dati compressi di un blocco, coi passi che contiene. */
internal class Segment(val limit: Int) {
    var data = ByteArray(0)
    var length = 0
    var passes = 0

    fun add(from: ByteArray, at: Int, n: Int) {
        if (length + n > data.size) data = data.copyOf(maxOf(length + n, data.size * 2))
        System.arraycopy(from, at, data, length, n)
        length += n
    }
}

/** Un blocco di coefficienti; [x] e [y] nella sua banda, [band]: 0 LL, 1 HL, 2 LH, 3 HH. */
internal class CodeBlock(val x: Int, val y: Int, val width: Int, val height: Int, val band: Int) {
    var included = false
    var planes = 0
    var lengthBits = 3
    val segments = ArrayList<Segment>(1)
}

/** L'albero con cui i pacchetti dicono numeri che si somigliano fra blocchi vicini. */
internal class TagTree(width: Int, height: Int) {
    private class Level(val width: Int, height: Int) {
        val value = IntArray(width * height)
        val known = BooleanArray(width * height)
    }

    private val levels = buildList {
        var w = width
        var h = height
        while (true) {
            add(Level(w, h))
            if (w <= 1 && h <= 1) break
            w = (w + 1) / 2
            h = (h + 1) / 2
        }
    }

    /** Vero se il valore di (x, y) è meno di [limit]; legge solo i bit che servono a saperlo. */
    fun below(x: Int, y: Int, limit: Int, bits: PacketBits): Boolean {
        var low = 0
        for (i in levels.indices.reversed()) {
            val l = levels[i]
            val at = (y shr i) * l.width + (x shr i)
            if (l.value[at] < low) l.value[at] = low
            while (!l.known[at] && l.value[at] < limit) if (bits.bit() == 1) l.known[at] = true else l.value[at]++
            low = l.value[at]
        }
        return levels[0].let { it.known[y * it.width + x] && it.value[y * it.width + x] < limit }
    }

    fun value(x: Int, y: Int, bits: PacketBits): Int {
        var limit = 1
        while (!below(x, y, limit, bits)) if (++limit > 80) throw java.io.IOException("piani di bit")
        return limit - 1
    }
}

/** I blocchi di una banda che stanno in una stessa zona (precinct). */
internal class Zone(val columns: Int, val rows: Int, val blocks: List<CodeBlock>) {
    val inclusion = if (blocks.isEmpty()) null else TagTree(columns, rows)
    val empty = if (blocks.isEmpty()) null else TagTree(columns, rows)
}

/** Una banda di frequenze di un livello: dove va nella [Plane] e quanto vale un passo. */
internal class Band(val kind: Int, val left: Int, val top: Int, val planes: Int, val step: Float, val zones: List<Zone>)

/** Un livello di risoluzione. [zonesX] × [zonesY] zone; [refX] e [refY]: dove cominciano sulla griglia dell'immagine, per l'ordine dei pacchetti. */
internal class Level(val width: Int, val height: Int, val oddX: Int, val oddY: Int, val zonesX: Int, val zonesY: Int, val bands: List<Band>, val refX: LongArray, val refY: LongArray) {
    val layers = IntArray(zonesX * zonesY)
}

/** I bit dell'intestazione di un pacchetto: dopo un FF ce n'è uno vuoto. */
internal class PacketBits(private val b: ByteArray, var at: Int, private val end: Int) {
    private var current = 0
    private var left = 0

    fun bit(): Int {
        if (left == 0) {
            if (at >= end) throw java.io.EOFException()
            left = if (current == 0xff) 7 else 8
            current = b[at++].toInt() and 0xff
        }
        left--
        return current shr left and 1
    }

    fun bits(n: Int): Int {
        var v = 0
        repeat(n) { v = v shl 1 or bit() }
        return v
    }

    /** Fine dell'intestazione: si va al byte dopo. */
    fun align() {
        if (current == 0xff) at++
        left = 0
        current = 0
    }
}

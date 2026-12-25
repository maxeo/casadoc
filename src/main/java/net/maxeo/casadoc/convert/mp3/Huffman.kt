// Da go-mp3 (https://github.com/tphakala/go-mp3, commit 79f7272), MIT, Copyright (c) 2026 Tomi P. Hakala. Portato da Go a Kotlin.
package net.maxeo.casadoc.convert.mp3

/** Un libro di codici della norma (tabella B.7): valori fino a [dim]-1 per riga, più [linbits] bit di seguito quando il valore è l'ultimo. */
internal class Codebook(val dim: Int, val linbits: Int, val codes: IntArray, val lengths: IntArray)

/** Quattro caratteri per coppia: la lunghezza del codice in base 36 e il codice in esadecimale. */
private val WORDS = mapOf(
    1 to "1001300120013000",
    2 to "100130026001300330015001500350026000",
    3 to "200320026001300120015001500350026000",
    5 to "1001300260067005300330016004700460076005700780017006600170018000",
    6 to "3007300350057001300620024003500240054004500460016003500360027000",
    7 to "10013002600a80138010900a300340036007700a70058003600b5004700d801180089004700c700b8012900f900b9002700770068009900e9003a001800680049005a003a002" +
        "a000",
    8 to "2003300460068012800c9005300520014002801080098003600740036005800e8007900380138011800f900d900aa004800d70058008900ba005a001900c800490049001b001" +
        "b000",
    9 to "300730055009600e800f9007300630044005500560068007400740065008600870088005600f50066009700a70058001700b60077009700680049001800e7004800680029006" +
        "9000",
    10 to "10013002600a80179023901e900ca011300340036008700c80129015800c8007600b6009700f80159020a02890139006700e700d80169022a02ea0179012a007801480139021" +
        "a02fa01ba016a009a003901f9016a029a01ab015b014a005b003800e800d900aa00ba010a006b005b001900980089007a008a004b004b002b000",
    11 to "20033004500a7018802290218015900f300530034004600a80208011700b800a500b5007600d7012801e901f801480057019600b7013903b801ba012800c900580238021801f" +
        "903a901ea0109007a005801c801a9020a013a011b00fa008b00e800e700c7009800d900ea009a004a001800b700480069006a006a003a002a000",
    12 to "4009300650107021802990279026901a300730054006500970177010801a800b50114007500b600e7015801e700a80076011500a600f600c7012801c800e80057020600d7016" +
        "7013801280108009900580287011801f801d8011900d80049002801b700c700b800f800a90079004a001901b800c8008900c900690039001a000",
    13 to "10014005600e701580229033902ea047902aa034b044b034c043c02cd02bd01330034004600c7013801f801a902c9021901f9018a020a018b01fc023c016c00e600f600d7017" +
        "8024903b9031a04da041901da028a01eb028b01bc021d02ad010701670148025903d9038a04fa049a040a02bb04cb038b025b01ac01fd019d00e80237010903c9039a061a04b" +
        "b072b05ba036b049b037c029c030d035d017e018903a801b9032a060a04ca046b05db054b04db03ac04fb01dd04ad031e029e011902f902da04ea04ab073b05eb05ab04fb045" +
        "c053c047c032d03bd026e024e00fa0489022a038b05fb05cb055c05bc05ac056c049d04dd041d033e02cg02bg02a902b8014901ea02ca037b04eb048c057c04ec03dc02ed036" +
        "d025e01ef014f010a0359019a029a025b02cb03bb036d051c042d04cd039e036e025e012g027f00ba023a021a01fb039b02ac052c048d050c02fd03ae037d015e016f01ag026" +
        "h016b035a019a017b026c046c03cc033c024d037d01ad022e017f01bf00ef009g007b022b020b01cc027c031d04bc01ed034e030e028f034f01cf012g011g009g005c02db015" +
        "c022d040d038d032e031e02de01fe013e00cf00fg00af007g006g003d030c017c014d027d024d023f035e015e010h017f00df00af006h001g004g002c010c00fd011e01be019" +
        "e014f01de00bf011f00cg010g008j001i001j000g001",
    15 to "3007400c50127035702f804c907c906c9059a07ba06cb077b06bb051c07ad03f400d30055010601b702e7024803d8033802a90469034a053a041a029b03bb02450135011500f" +
        "601870297022803b8030802890409032a04ea03eb050b038b021601d601c6019702b7027803f8037905d904c903ba05da048a036b04bb032b01d70346016702a702880438039" +
        "905f904f90489039a059a045a031b042b02eb01b804d702570238042803a8034905b904a903e9030a04fa03fb05ab03eb028c026907d7020803c80388032905c904e90419037" +
        "a057a047a033b049b033c046c01e906d80358031905e9058904b9042a07aa05ba049a038a02ab040b02cb015c019905a802b8029904d9049903f9038a05ca04da042a02fb043" +
        "b030c035c024c014904780229043903c903a9031a058a04ca043b06ab047b036b026c027c017c00fa06d90359033902fa05aa052a03aa039a030b048b039b029b017c01bd03e" +
        "c009a056902a90289025a046a040a034a02bb046b037b02ab019c01dc012c00bd00bb076a044901ea037a032a02eb04ab041b031b027b018b010c016c00dd00ed007b05ba02c" +
        "a027a026a022b03fb034b02db01fc034c01cc013c00ec008d009d003c07bb03cb03ab035b02fb02bb020b016c025c018c011c00cd00fd00ac002d001c047b025b022b01eb01c" +
        "b014b011c01ac015c010c00ac006d008d006d002d000",
    16 to "10014005600e802c904a903fa06ea05db0acb095b08ac0f2c0e1c0c3d178901130034004600c70148023903e9035902fa053a04ba044b077c0c9b06bc0cf8009600f600d7017" +
        "80269043903aa067a05ab0a1a048b07fb075b06ec0d1c0ce9010802d7015802790459040a072a063a057b09eb08cc0fcc0d4c0c7d183d16da01a904b802490449041a073a065" +
        "b0b3b0a4b09bc108c0f6c0e2d18bd17ed16a90099042801e903b9038a066b0b9b0adc109b08ec0fdc0e8d190d184d17ae1bda010a06f90369034a064b0b8b0b2b0a0b085c101" +
        "c0f4c0e4c0d9d181d16ee2cba00aa0629030a05ba058b0a5b09db094c105c0f8d197d18dd174d17cf379f374a008a055a054a051b09fb09cb08fc104c0f9d1abd191d188d17f" +
        "e2d7e2c9e2c4a007b09aa04ca049b08db083c100c0f5d1aad196d18ad180e2dfd167e2c6d160b00bb08bb081a043b07dc0f7c0e9c0e5c0dbd189e2e7e2e1e2d0f375f372e1b7" +
        "a004c0f3b078b076b073c0e3c0dfd18ce2eae2e6e2e0e2d1e2c8e2c2d0dfe1b4b006c0cac0e0c0dec0dac0d8d185d182d17dd16cf378e1bbe2c3e1b8e1b5g6c0b004e2ebc0d3" +
        "c0d2c0d0d172d17be2dee2d3e2cag6c7f373f36df36chd83f361b002d179d171b066c0bbe2d6e2d2d166e2c7e2c5f362g6c6f367hd82f366e1b2b000900c800a8007900b900a" +
        "a011a00ba009b00db00cb00ab007b005b003b0018003",
    24 to "400f400d602e70508092910690f8a1b2a1aab29db28db289b26db205c4089058400e400c5015602670478082807a90d890d190c6a147a159a13fa129a117802a602f50166029" +
        "704a70448080807890dd90cf90c290b6a154a13ba127b21d701270516027704b70468086807d807490dc90cc90be90b2a145a137a125a10f70108093704870458087807f8076" +
        "807090d290c890bca160a143a132a11db21c700e910770428081807e8077807290d690ca90c090b4a155a13da12da119a106700c90f9807b80798075807190d790ce90c390b9" +
        "a15ba14aa134a123a110b208700aa1b38073806f806d90d390cb90c490bba161a14ca139a12aa11bb213b17d8011a1ab90d490d090cd90c990c190ba90b190a9a140a12fa11e" +
        "a10cb202b1798010a14f90c790c590bf90bd90b590aea14da141a131a121a113b209b17bb173800bb29c90b890b790b390afa158a14ba13aa130a122a115b212b17fb175b16e" +
        "800ab28ca15a90ab90a890a4a13ea135a12ba11fa114a107b201b177b170b16a8006b288a142a13ca138a133a12ea124a11ca10da105b200b178b172b16cb1678004b26ca12c" +
        "a128a126a120a11aa111a10ab203b17cb176b171b16db169b1658002c409a118a116a112a10ba108a103b17eb17ab174b16fb16bb168b166b1648000802b701470137011700f" +
        "700d700b700970077006700480078005800380014003",
)

private const val ESCAPE = 15 // da qui in su un valore dei libri 16-31 continua nei linbits

internal val CODEBOOKS: Array<Codebook> = run {
    val dims = intArrayOf(1, 2, 3, 3, 1, 4, 4, 6, 6, 6, 8, 8, 8, 16, 1, 16)
    val linbits = intArrayOf(1, 2, 3, 4, 6, 8, 10, 13, 4, 5, 6, 7, 8, 9, 11, 13)
    val codes = WORDS.mapValues { (_, w) -> IntArray(w.length / 4) { w.substring(4 * it + 1, 4 * it + 4).toInt(16) } }
    val lengths = WORDS.mapValues { (_, w) -> IntArray(w.length / 4) { w[4 * it].digitToInt(36) } }
    Array(32) {
        val words = if (it < 16) it else if (it < 24) 16 else 24
        // il libro 0 vale solo per gli zeri; 4 e 14 non esistono
        Codebook(if (it < 16) dims[it] else 16, if (it < 16) 0 else linbits[it - 16], codes[words] ?: IntArray(1), lengths[words] ?: IntArray(1))
    }
}

private val QUAD_CODES = intArrayOf(1, 5, 4, 5, 6, 5, 4, 4, 7, 3, 6, 0, 7, 2, 3, 1)
private val QUAD_LENGTHS = intArrayOf(1, 4, 4, 5, 4, 6, 5, 6, 4, 5, 5, 6, 5, 6, 6, 6)

// Le colonne di PAIR_COSTS sono i libri; i posti di quelli che non servono o non esistono li prendono le due famiglie con i linbits.
private const val ESCAPES = 0 // quanti dei due valori continuano nei linbits
private const val FAMILY16 = 4
private const val FAMILY24 = 14
private val PLAIN = intArrayOf(0, 1, 2, 3, 5, 6, 7, 8, 9, 10, 11, 12, 13, 15)
private const val IMPOSSIBLE = 0xffff

/** I bit, segni compresi e linbits esclusi, di ogni coppia (x shl 4 or y, fino a 15) in ogni libro; zero dove il libro non ci arriva. */
private val PAIR_COSTS = IntArray(256 * 16).also { cost ->
    for (x in 0..15) for (y in 0..15) {
        val row = (x shl 4 or y) * 16
        val signs = minOf(x, 1) + minOf(y, 1)
        for (t in PLAIN) if (t > 0 && x < CODEBOOKS[t].dim && y < CODEBOOKS[t].dim) cost[row + t] = CODEBOOKS[t].lengths[x * CODEBOOKS[t].dim + y] + signs
        cost[row + ESCAPES] = x / ESCAPE + y / ESCAPE
        cost[row + FAMILY16] = CODEBOOKS[16].lengths[x shl 4 or y] + signs
        cost[row + FAMILY24] = CODEBOOKS[24].lengths[x shl 4 or y] + signs
    }
}

/** La classe di grandezza di un valore: sé stesso fino a 15, poi una per ogni bit in più dei linbits. */
internal fun sizeClass(m: Int) = if (m <= ESCAPE) m else ESCAPE + 32 - Integer.numberOfLeadingZeros(m - ESCAPE)
private const val CLASSES = 29

/** Il primo libro della famiglia che parte da [first] con abbastanza linbits per la classe [c]. */
private fun escapeBook(first: Int, c: Int): Int {
    var t = first
    while (CODEBOOKS[t].linbits < c - ESCAPE) t++
    return t
}

/** Per classe e colonna: la maschera che esclude i libri troppo piccoli e i linbits di ogni valore che continua. */
private val MASK = IntArray(CLASSES * 16) { i ->
    val top = (i / 16).let { if (it <= ESCAPE) it else ESCAPE + (1 shl (it - ESCAPE - 1)) }
    if (i % 16 in PLAIN && top >= CODEBOOKS[i % 16].dim) IMPOSSIBLE else 0
}
private val EXTRA = IntArray(CLASSES * 16) { i ->
    when (i % 16) {
        FAMILY16 -> CODEBOOKS[escapeBook(16, i / 16)].linbits
        FAMILY24 -> CODEBOOKS[escapeBook(24, i / 16)].linbits
        else -> 0
    }
}

/** I bit del libro migliore per ogni coppia presa da sola. */
private val PAIR_MIN = IntArray(256) { pair ->
    val c = 16 * maxOf(pair shr 4, pair and 15)
    (0 until 16).minOf { t -> PAIR_COSTS[16 * pair + t] + PAIR_COSTS[16 * pair + ESCAPES] * EXTRA[c + t] or MASK[c + t] }
}
private val MAX_PAIR_MIN = PAIR_MIN.max()

/**
 * Un granulo quantizzato visto a coppie, per contarne i bit e scegliere le regioni: [load] lo legge, [partition] lo divide, [classes] prende il
 * massimo di ogni banda e [regions] trova la divisione in tre regioni e i libri che costano meno.
 */
internal class PairCounter {
    val pairs = IntArray(LINES / 2)   // x shl 4 or y, ognuno al massimo 15
    val classes = IntArray(40)
    private var last = 0              // coppie fino all'ultima non nulla
    private var big = 0               // righe fino all'ultima sopra 1
    private val edges = IntArray(40)
    private val cost = IntArray(40 * 16)
    private val floor = IntArray(40)
    private var splitA = 0            // l'ultima divisione scelta: costa quasi sempre poco anche la volta dopo
    private var splitC = 0
    private val tailClass = IntArray(41)
    private val tail = IntArray(40)
    private var table = 0

    fun load(ix: IntArray) {
        last = 0
        big = 0
        for (p in pairs.indices) {
            val a = Math.abs(ix[2 * p])
            val b = Math.abs(ix[2 * p + 1])
            pairs[p] = minOf(a, 15) shl 4 or minOf(b, 15)
            if (a or b != 0) last = p + 1
            if (b > 1) big = 2 * p + 2 else if (a > 1) big = 2 * p + 1
        }
    }

    fun partition(gc: Coding) {
        gc.quads = (2 * last - big) / 4
        gc.bigPairs = last - 2 * gc.quads
    }

    /** Bit delle quaterne di valori fino a 1, col migliore dei due libri. */
    fun quadBits(gc: Coding): Int {
        var a = 0
        var signs = 0
        for (q in 0 until gc.quads) {
            val i = quad(gc.bigPairs + 2 * q)
            a += QUAD_LENGTHS[i]
            signs += Integer.bitCount(i)
        }
        gc.quadBook = if (a <= 4 * gc.quads) 0 else 1
        return minOf(a, 4 * gc.quads) + signs
    }

    private fun quad(p: Int) = (pairs[p] shr 3 or (pairs[p] and 1) shl 2) or (pairs[p + 1] shr 3 or (pairs[p + 1] and 1))

    /** Falso se nemmeno col libro migliore per ogni coppia ci si sta. */
    fun mayFit(bigPairs: Int, room: Int): Boolean {
        if (MAX_PAIR_MIN * bigPairs <= room) return true
        var sum = 0
        for (p in 0 until bigPairs) sum += PAIR_MIN[pairs[p]]
        return sum <= room
    }

    fun classes(ix: IntArray, bigPairs: Int, layout: BandLayout) {
        boundaries(layout, bigPairs, edges)
        for (b in 0 until layout.bands) {
            var m = 0
            for (i in 2 * edges[b] until 2 * edges[b + 1]) m = maxOf(m, Math.abs(ix[i]))
            classes[b] = sizeClass(m)
        }
    }

    /** Riempie regioni, libri e bit di [gc]; falso, senza toccarli, se le coppie grandi passano [cap]. */
    fun regions(gc: Coding, quadBits: Int, cap: Int): Boolean {
        val layout = gc.layout
        val n = layout.bands
        boundaries(layout, gc.bigPairs, edges)
        for (k in 0 until n) {
            val row = 16 * (k + 1)
            System.arraycopy(cost, row - 16, cost, row, 16)
            for (p in edges[k] until edges[k + 1]) {
                val from = 16 * pairs[p]
                for (t in 0 until 16) cost[row + t] += PAIR_COSTS[from + t]
            }
            floor[k + 1] = floor[k] + rangeMin(k, k + 1, classes[k])
        }
        val bits = if (gc.blockType == LONG) choose(gc, n, cap) else fixed(gc, n)
        if (bits > cap) return false
        gc.bits = bits + quadBits
        return true
    }

    private fun rangeMin(a: Int, b: Int, c: Int): Int {
        val lo = 16 * a
        val hi = 16 * b
        val escapes = cost[hi] - cost[lo]
        var best = IMPOSSIBLE
        for (t in 0 until 16) best = minOf(best, cost[hi + t] - cost[lo + t] + escapes * EXTRA[16 * c + t] or MASK[16 * c + t])
        return best
    }

    private fun rangeClass(a: Int, b: Int): Int {
        var c = 0
        for (i in a until b) c = maxOf(c, classes[i])
        return c
    }

    private fun rangeMin(a: Int, b: Int) = rangeMin(a, b, rangeClass(a, b))

    /** I bit delle bande da [a] a [b] nel libro migliore, che resta in [table]. */
    private fun rangeTable(a: Int, b: Int): Int {
        val c = rangeClass(a, b)
        val escapes = cost[16 * b] - cost[16 * a]
        var best = IMPOSSIBLE
        table = 0
        fun bits(t: Int) = cost[16 * b + t] - cost[16 * a + t] + escapes * EXTRA[16 * c + t] or MASK[16 * c + t]
        for (t in PLAIN) if (bits(t) < best) { best = bits(t); table = t }
        if (bits(FAMILY16) < best) { best = bits(FAMILY16); table = escapeBook(16, c) }
        if (bits(FAMILY24) < best) { best = bits(FAMILY24); table = escapeBook(24, c) }
        return best
    }

    /** Prova tutte le divisioni in tre regioni, saltando quelle che già in parte costano troppo. */
    private fun choose(gc: Coding, n: Int, cap: Int): Int {
        if (floor[n] > cap) return cap + 1
        var most = cap
        if (splitA > 0 && splitC <= n) most = minOf(most, rangeMin(0, splitA) + rangeMin(splitA, splitC) + rangeMin(splitC, n))
        var best = most + 1
        var bestA = 0
        var bestC = 0
        for (b in n - 1 downTo 0) tailClass[b] = maxOf(tailClass[b + 1], classes[b])
        tail.fill(-1)
        var headClass = 0
        for (a in 1..minOf(16, n - 1)) {
            headClass = maxOf(headClass, classes[a - 1])
            val head = rangeMin(0, a, headClass)
            if (head + floor[n] - floor[a] >= best) continue
            var midClass = 0
            for (c in a + 1..minOf(a + 8, n)) {
                midClass = maxOf(midClass, classes[c - 1])
                val low = head + floor[c] - floor[a]
                if (tail[c] < 0) {
                    if (low + floor[n] - floor[c] >= best) continue
                    tail[c] = rangeMin(c, n, tailClass[c])
                }
                if (low + tail[c] >= best) continue
                val total = head + rangeMin(a, c, midClass) + tail[c]
                if (total < best) {
                    best = total
                    bestA = a
                    bestC = c
                }
            }
        }
        if (best > most) return cap + 1
        splitA = bestA
        splitC = bestC
        rangeTable(0, bestA); gc.books[0] = table
        rangeTable(bestA, bestC); gc.books[1] = table
        rangeTable(bestC, n); gc.books[2] = table
        gc.region0 = bestA - 1
        gc.region1 = bestC - bestA - 1
        return best
    }

    /** Nei blocchi non lunghi le regioni sono due e il confine lo fissa la norma. */
    private fun fixed(gc: Coding, n: Int): Int {
        val a = if (gc.blockType == SHORT) 9 else 8
        val first = rangeTable(0, a); gc.books[0] = table
        val second = rangeTable(a, n); gc.books[1] = table; gc.books[2] = table
        gc.region0 = a - 1
        gc.region1 = n
        return first + second
    }
}

/** Le coppie grandi fino alla fine di ogni banda. */
private fun boundaries(layout: BandLayout, bigPairs: Int, out: IntArray) {
    var sum = 0
    for (b in 0 until layout.bands) {
        sum = minOf(sum + layout.width[b] / 2, bigPairs)
        out[b + 1] = sum
    }
}

/** Scrive le righe quantizzate di [gc]; [edges] è solo spazio di lavoro. */
internal fun writeSpectrum(w: BitWriter, gc: Coding, edges: IntArray) {
    val n = gc.layout.bands
    boundaries(gc.layout, gc.bigPairs, edges)
    val a = minOf(gc.region0 + 1, n)
    val c = minOf(a + gc.region1 + 1, n)
    for (p in 0 until gc.bigPairs) {
        val book = CODEBOOKS[gc.books[if (p < edges[a]) 0 else if (p < edges[c]) 1 else 2]]
        val x = gc.ix[2 * p]
        val y = gc.ix[2 * p + 1]
        val at = minOf(Math.abs(x), book.dim - 1) * book.dim + minOf(Math.abs(y), book.dim - 1)
        w.write(book.codes[at], book.lengths[at])
        writeRest(w, book, x)
        writeRest(w, book, y)
    }
    for (q in 0 until gc.quads) {
        val at = 2 * gc.bigPairs + 4 * q
        var i = 0
        for (k in 0 until 4) i = i shl 1 or (gc.ix[at + k] and 1)
        if (gc.quadBook == 0) w.write(QUAD_CODES[i], QUAD_LENGTHS[i]) else w.write(i.inv() and 15, 4)
        for (k in 0 until 4) if (gc.ix[at + k] != 0) w.write(gc.ix[at + k] ushr 31, 1)
    }
}

/** I linbits, se il valore continua, e il segno. */
private fun writeRest(w: BitWriter, book: Codebook, v: Int) {
    if (book.linbits > 0 && Math.abs(v) >= ESCAPE) w.write(Math.abs(v) - ESCAPE, book.linbits)
    if (v != 0) w.write(v ushr 31, 1)
}

package net.maxeo.casadoc.view.card

/** Una fila di punti in poca memoria: un'escursione ne ha facilmente centomila. Quota e ora mancano spesso: NaN e [NO_TIME]. */
internal class Points {
    var size = 0
        private set
    private var latitudes = DoubleArray(64)
    private var longitudes = DoubleArray(64)
    private var heights = FloatArray(64)
    private var times = LongArray(64)

    fun add(latitude: Double, longitude: Double, height: Double = Double.NaN, time: Long = NO_TIME) {
        if (size == latitudes.size) {
            latitudes = latitudes.copyOf(size * 2)
            longitudes = longitudes.copyOf(size * 2)
            heights = heights.copyOf(size * 2)
            times = times.copyOf(size * 2)
        }
        latitudes[size] = latitude
        longitudes[size] = longitude
        heights[size] = height.toFloat()
        times[size++] = time
    }

    fun latitude(i: Int) = latitudes[i]
    fun longitude(i: Int) = longitudes[i]
    fun height(i: Int) = heights[i].toDouble()
    fun time(i: Int) = times[i]

    companion object {
        const val NO_TIME = Long.MIN_VALUE

        fun valid(latitude: Double, longitude: Double) = latitude in -90.0..90.0 && longitude in -180.0..180.0
    }
}

/** Un luogo segnato nel file. */
internal class Place(val name: String, val note: String, val latitude: Double, val longitude: Double, val height: Double)

/** Un tracciato, anche in più pezzi; [area] se è il contorno di una zona. */
internal class Track(val name: String, val note: String, val area: Boolean = false) {
    val pieces = ArrayList<Points>()

    /** Distanza e durata dette dal file, per gli allenamenti al chiuso che non hanno posizioni. */
    var saidMeters = 0.0
    var saidSeconds = 0.0

    val size get() = pieces.sumOf { it.size }
}

/** Tutto quello che c'è in un file di percorsi. */
internal class TrackFile {
    var name = ""
    var note = ""
    val tracks = ArrayList<Track>()
    val places = ArrayList<Place>()

    /** Qualcosa non è stato tenuto perché il file è troppo grande. */
    var cut = false
    private var points = 0

    fun place(p: Place) {
        if (places.size < MAX_PLACES) places += p else cut = true
    }

    /** Vero se c'è posto per un altro punto. */
    fun room(): Boolean = (points++ < MAX_POINTS).also { if (!it) cut = true }

    private companion object {
        const val MAX_POINTS = 400_000
        const val MAX_PLACES = 3000
    }
}

/** I conti su un tracciato: distanza, tempo, dislivelli. */
internal class TrackSums(track: Track) {
    var meters = 0.0
        private set
    var seconds = 0L
        private set
    var up = 0.0
        private set
    var down = 0.0
        private set
    var lowest = Double.NaN
        private set
    var highest = Double.NaN
        private set

    /** Per il profilo: metri percorsi e quota, un paio per punto con la quota. */
    val distances = ArrayList<Double>()
    val heights = ArrayList<Double>()

    init {
        for (p in track.pieces) {
            var first = Points.NO_TIME
            var last = Points.NO_TIME
            // si conta la salita solo oltre qualche metro: il GPS balla anche da fermo
            var reference = Double.NaN
            for (i in 0 until p.size) {
                if (i > 0) meters += distance(p.latitude(i - 1), p.longitude(i - 1), p.latitude(i), p.longitude(i))
                if (p.time(i) != Points.NO_TIME) {
                    if (first == Points.NO_TIME) first = p.time(i)
                    last = p.time(i)
                }
                val h = p.height(i)
                if (h.isNaN()) continue
                distances += meters
                heights += h
                lowest = if (lowest.isNaN()) h else minOf(lowest, h)
                highest = if (highest.isNaN()) h else maxOf(highest, h)
                if (reference.isNaN()) reference = h
                if (h - reference >= STEP) up += h - reference else if (reference - h >= STEP) down += reference - h else continue
                reference = h
            }
            if (last > first) seconds += (last - first) / 1000
        }
        if (meters == 0.0) meters = track.saidMeters
        if (seconds == 0L) seconds = track.saidSeconds.toLong()
    }

    companion object {
        private const val STEP = 3.0
        private const val EARTH = 6_371_008.8

        fun distance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val a = Math.toRadians(lat1)
            val b = Math.toRadians(lat2)
            val dLat = Math.sin((b - a) / 2)
            val dLon = Math.sin(Math.toRadians(lon2 - lon1) / 2)
            return 2 * EARTH * Math.asin(Math.sqrt(minOf(1.0, dLat * dLat + Math.cos(a) * Math.cos(b) * dLon * dLon)))
        }
    }
}

package net.maxeo.casadoc.hide

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.ocr.OcrEngine
import net.maxeo.casadoc.ocr.OcrLayout
import net.maxeo.casadoc.ocr.OcrPlan
import net.maxeo.casadoc.ocr.OcrScript
import net.maxeo.casadoc.pdf.Spot
import net.maxeo.casadoc.vision.FaceFinder
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** Cerca i dati e i volti in una foto, coi modelli dentro l'app. Tutto in memoria, e bloccante: di quello che si legge restano solo i posti. */
class DataFinder(context: Context) {
    private val app = context.applicationContext as CasadocApp

    /**
     * [step] si chiama prima di ogni pezzo: può fermare tutto lanciando. La foto si guarda due volte: coprire quello che si è trovato cambia un poco
     * la lettura del resto, e qualcosa che la prima volta era sfuggito si vede. [first] ha i dati della prima volta, che poi restano in testa agli altri.
     */
    fun look(photo: HidePhoto, step: () -> Unit = {}, first: (List<Found>) -> Unit = {}): Findings {
        // le lettere latine servono sempre: email e codici si scrivono così ovunque
        OcrEngine(app, (app.settings.ocrScripts + OcrScript.LATIN).distinct()).use { ocr ->
            val pieces = pieces(photo.width, photo.height)
            val one = round(photo, ocr, pieces, emptyList(), step)
            first(one.items)
            val hidden = one.items.flatMap { it.zones }
            // un pezzo in cui non c'è niente di coperto è uguale a prima, e darebbe lo stesso
            val again = pieces.filter { p -> hidden.any { it.left < p.area.right && it.right > p.area.left && it.top < p.area.bottom && it.bottom > p.area.top } }
            if (again.isEmpty()) return one
            // se non riesce resta quello che si sa già: tutta la foto si era guardata
            val two = round(photo, ocr, again, hidden, step)
            return Findings(one.items + two.items.filter { Findings.fresh(it, hidden) }, one.text, one.faces)
        }
    }

    /** Guarda i pezzi [pieces], con le zone [hidden] coperte. Il primo è tutta la foto. */
    private fun round(photo: HidePhoto, ocr: OcrEngine, pieces: List<Look>, hidden: List<Zone>, step: () -> Unit): Findings {
        val found = ArrayList<Found>()
        var text = true
        var faces = true
        for ((i, piece) in pieces.withIndex()) {
            step()
            var own: Bitmap? = null
            var ready: Bitmap? = null
            try {
                own = photo.look(piece.area, piece.sample)
                if (hidden.isNotEmpty()) own = covered(own, piece.area, hidden)
                ready = prepared(own)
                val readings = ocr.readings(ready)
                if (readings == null) text = false
                // da un punto dell'immagine letta a quelli della foto
                val scale = if (ready.width >= own.width * 2) .5f else 1f
                val (sx, sy) = piece.area.width().toFloat() / own.width * scale to piece.area.height().toFloat() / own.height * scale
                fun place(z: Zone) = Zone(z.corners.map { Spot(it.x * sx + piece.area.left, it.y * sy + piece.area.top) })
                for (lines in readings.orEmpty()) PersonalData.find(OcrLayout.ordered(lines)).mapTo(found) { d -> Found(d.kind, d.rows.filter { it.isNotEmpty() }.map { place(Zone.of(it)) }) }
                // i volti piccoli li cerca già a pezzi lui
                if (i == 0) faces(ready).let { all ->
                    if (all == null) faces = false else all.mapTo(found) { Found(DataKind.FACE, listOf(place(Zone.face(it.left, it.top, it.right, it.bottom)))) }
                }
            } catch (e: Exception) {
                text = false
                if (i == 0) faces = false
            } catch (e: OutOfMemoryError) {
                text = false
                if (i == 0) faces = false
            } finally {
                if (ready !== own) ready?.recycle()
                own?.recycle()
            }
        }
        return Findings(Findings.single(found), text, faces)
    }

    /** Il pezzo [area] con le zone [hidden] piene di nero. */
    private fun covered(piece: Bitmap, area: Rect, hidden: List<Zone>): Bitmap {
        val b = if (piece.isMutable) piece else (try { piece.copy(Bitmap.Config.ARGB_8888, true) } finally { piece.recycle() }) ?: throw OutOfMemoryError()
        Canvas(b).apply {
            scale(b.width.toFloat() / area.width(), b.height.toFloat() / area.height())
            translate(-area.left.toFloat(), -area.top.toFloat())
            for (z in hidden) drawPath(Path().apply { z.corners.forEachIndexed { k, c -> if (k == 0) moveTo(c.x, c.y) else lineTo(c.x, c.y) }; close() }, Paint())
        }
        return b
    }

    /** Null se non si è potuto guardare. */
    private fun faces(b: Bitmap) = try {
        FaceFinder(app).use { it.find(b) }
    } catch (e: LinkageError) {
        null
    }

    /** Le scritte piccole si leggono meglio ingrandite, e sotto una certa misura il riconoscitore non guarda proprio: lì si aggiunge del bianco. */
    private fun prepared(b: Bitmap): Bitmap {
        val twice = if (max(b.width, b.height) <= SMALL) 2 else 1
        val (w, h) = b.width * twice to b.height * twice
        if (twice == 1 && min(w, h) >= OcrPlan.MIN_SIDE && !b.hasAlpha()) return b
        // il bianco sotto le parti trasparenti: una scritta nera sul niente si leggerebbe nera su nero
        return Bitmap.createBitmap(max(w, OcrPlan.MIN_SIDE), max(h, OcrPlan.MIN_SIDE), Bitmap.Config.ARGB_8888).also {
            Canvas(it).apply { drawColor(Color.WHITE); drawBitmap(b, null, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG)) }
        }
    }

    /** Un pezzo di foto da guardare, un punto ogni [sample]. */
    internal class Look(val area: Rect, val sample: Int)

    internal companion object {
        private const val SMALL = 1200
        private const val LAP = .2f

        /** Tutta la foto, in piccolo se è grande; e allora anche a pezzi a grandezza piena, sovrapposti: una scritta minuta rimpicciolita non si legge più, ma ingrandendo la foto sì. */
        fun pieces(width: Int, height: Int): List<Look> {
            var sample = 1
            while (width.toLong() / sample * (height / sample) > OcrPlan.MAX_PIXELS * 1.6f) sample *= 2
            val whole = listOf(Look(Rect(0, 0, width, height), sample))
            if (sample == 1) return whole
            val side = kotlin.math.sqrt(OcrPlan.MAX_PIXELS)
            fun cuts(long: Int): List<IntRange> {
                val n = if (long <= side) 1 else ceil((long - side * LAP) / (side * (1 - LAP))).toInt()
                val one = min(long.toFloat(), side).toInt()
                return (0 until n).map { i -> (if (n == 1) 0 else ((long - one).toLong() * i / (n - 1)).toInt()).let { it until it + one } }
            }
            return whole + cuts(height).flatMap { y -> cuts(width).map { x -> Look(Rect(x.first, y.first, x.last + 1, y.last + 1), 1) } }
        }
    }
}

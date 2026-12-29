package net.maxeo.casadoc.trial

import android.content.Context
import android.graphics.Bitmap
import java.io.File

/** Un punto in frazioni della foto (0..1). */
class Dot(val x: Float, val y: Float)

/** Una correzione: [keep] aggiunge, altrimenti toglie; [width] è la larghezza del pennello in frazioni del lato lungo. */
class Stroke(val keep: Boolean, val dots: List<Dot>, val width: Float)

/** Una maschera 0..1 che copre tutta la foto, [subjects] quanti soggetti distinti ha dato il motore. */
class Mask(val width: Int, val height: Int, val values: FloatArray, val subjects: Int)

/** Un volto, in frazioni della foto. */
class Face(val left: Float, val top: Float, val right: Float, val bottom: Float, val score: Float)

interface Engine {
    fun open(context: Context, models: File)
    fun close() {}
}

interface CutoutEngine : Engine {
    /** La parte che si fa una volta per foto. */
    fun photo(photo: Bitmap)

    /** Il soggetto toccato in [tap]; [strokes] sono le correzioni, solo se [corrects]. */
    fun cut(tap: Dot, strokes: List<Stroke>): Mask

    /** Se le pennellate le capisce il modello. Altrimenti si dipingono sulla maschera, come farebbero i pennelli dell'editor. */
    val corrects: Boolean get() = false
}

interface FaceEngine : Engine {
    fun find(photo: Bitmap): List<Face>
}

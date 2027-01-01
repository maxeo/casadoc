package net.maxeo.casadoc.ui.photoedit

import net.maxeo.casadoc.photoedit.PhotoCommands.draw
import net.maxeo.casadoc.photoedit.PhotoCommands.STRENGTH
import net.maxeo.casadoc.photoedit.PhotoCommands.RADIUS
import net.maxeo.casadoc.photoedit.PhotoCommands.OVER
import net.maxeo.casadoc.photoedit.PhotoCommands.LINE
import net.maxeo.casadoc.photoedit.PhotoCommands.LAYER
import net.maxeo.casadoc.photoedit.PhotoCommands.HARDNESS
import net.maxeo.casadoc.photoedit.PhotoCommands.ERASING
import net.maxeo.casadoc.photoedit.PhotoCommands.COLOR
import net.maxeo.casadoc.photoedit.PhotoCommands
import androidx.compose.ui.geometry.Offset
import net.maxeo.casadoc.Pen
import net.maxeo.casadoc.PhotoEditor
import net.maxeo.casadoc.PhotoSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.photoedit.ArtDraw
import net.maxeo.casadoc.photoedit.Brush
import net.maxeo.casadoc.photoedit.Edits
import net.maxeo.casadoc.photoedit.Figure
import net.maxeo.casadoc.photoedit.FigureKind
import net.maxeo.casadoc.photoedit.Job
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.Painting
import net.maxeo.casadoc.photoedit.Spot
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.Box

/** Disegna a mano, su un livello suo: la foto sotto non si tocca. La prima pennellata ne fa uno nuovo. */
internal class SheetTouch(private val session: PhotoSession, private val looking: Looking, private val dp: Float, private val say: (UiText) -> Unit) : Touching {
    override val taps get() = true
    override val strokes get() = true
    private var painting: Painting? = null
    private lateinit var sheet: Layer
    private var over: String? = null
    private var color = 0

    override fun start(at: Offset): Boolean {
        val p = session.project
        val hand = session.hand
        val erasing = hand.pen == Pen.ERASER
        val l = session.layer
        fun fits(l: Layer?) = l != null && PhotoCommands.drawable(l, p)
        sheet = when {
            fits(l) -> l!!
            session.work.drawing -> session.work.sheet()
            erasing -> p.layers.lastOrNull(::fits) ?: run {
                say(UiText(R.string.photoedit_nothing_drawn))
                return false
            }
            else -> session.work.sheet()
        }
        over = session.selected
        color = hand.ink
        val zoom = looking.of(p).zoom
        val s = -looking.of(p).x / zoom to -looking.of(p).y / zoom
        val seen = Box(s.first.toDouble(), s.second.toDouble(), (s.first + looking.area.width / zoom).toDouble(), (s.second + looking.area.height / zoom).toDouble())
        val job = Job(sheet.id, if (erasing) Brush.ERASE else Brush.PAINT, if (hand.pen == Pen.PENCIL) 1f else hand.density, color = ArtDraw.color(hand.ink, p.wide))
        painting = Painting(session.store, session.work.sheet(p, sheet, over), job, seen, (hand.nib * dp / zoom).toDouble(), if (hand.pen == Pen.PENCIL) 1.0 else hand.softness.toDouble())
        session.finger = at
        add(at)
        return true
    }

    private fun add(at: Offset) {
        val a = painting ?: return
        a.add(looking.point(session.project, at).let { Spot(it.x.toDouble(), it.y.toDouble()) })
        val (s, o) = sheet to over
        session.preview = { p -> a.show(session.work.sheet(p, s, o)) }
    }

    override fun move(at: Offset, by: Offset) {
        session.finger = at
        add(at)
    }

    override fun end(moved: Boolean) {
        session.finger = null
        val a = painting ?: return
        painting = null
        val (s, o) = sheet to over
        val line = a.stroke
        session.run(draw(
            LAYER of s.id.takeIf { session.project.find(it) != null }, OVER of o, LINE of line.points, RADIUS of line.radius.toFloat(), HARDNESS of line.hardness.toFloat(), STRENGTH of a.job.strength,
            COLOR of color, ERASING of (a.job.brush == Brush.ERASE),
        ), show = { p -> a.show(session.work.sheet(p, s, o)) })
    }

    override fun cancel() {
        painting = null
        session.finger = null
        session.preview = null
    }
}

/** Una linea, una freccia o una forma, da un capo all'altro del trascinamento; le maniglie di quella scelta la cambiano. */
internal class FigureTouch(private val editor: PhotoEditor, private val session: PhotoSession, private val looking: Looking, private val dp: Float, private val grips: MoveTouch) : Touching {
    private var gripped = false
    private var from = Offset.Zero
    private var made: Figure? = null

    override fun start(at: Offset): Boolean {
        made = null
        gripped = session.artOf(session.layer) is Figure && grips.start(at)
        from = looking.point(session.project, at)
        return true
    }

    override fun move(at: Offset, by: Offset) {
        if (gripped) return grips.move(at, by)
        val p = session.project
        val zoom = looking.of(p).zoom
        val to = looking.point(p, at)
        val hand = session.hand
        val kind = when (hand.pen) { Pen.LINE -> FigureKind.LINE; Pen.ARROW -> FigureKind.ARROW; Pen.ELLIPSE -> FigureKind.ELLIPSE; else -> FigureKind.RECTANGLE }
        val f = Figure(kind, to.x - from.x, to.y - from.y, hand.ink, (hand.nib * dp / zoom).coerceAtLeast(1f), hand.fill.takeIf { kind == FigureKind.RECTANGLE || kind == FigureKind.ELLIPSE })
        made = f
        val quick = Layer("figure", "", ArtDraw.quick(session.store, f, Affine.move(from.x.toDouble(), from.y.toDouble()), p.wide, zoom.toDouble()))
        val over = session.selected
        session.preview = { x -> Edits.add(x, quick, over) }
    }

    override fun end(moved: Boolean) {
        if (gripped) return grips.end(moved)
        val f = made ?: return
        made = null
        editor.place(f, Affine.move(from.x.toDouble(), from.y.toDouble()), tr(f.kind.label), looking.of(session.project).zoom)
    }

    override fun cancel() {
        if (gripped) return grips.cancel()
        made = null
        session.preview = null
    }
}

/** Toccando la foto si scrive lì; un testo che c'è già si sposta, si ingrandisce e si gira. */
internal class WordsTouch(private val session: PhotoSession, private val looking: Looking, private val move: MoveTouch) : Touching {
    override val taps get() = true
    private var held = false
    private var at = Offset.Zero

    override fun start(at: Offset): Boolean {
        this.at = at
        held = move.start(at)
        return true
    }

    override fun move(at: Offset, by: Offset) {
        if (held) move.move(at, by)
    }

    override fun end(moved: Boolean) {
        if (held) move.end(moved) else if (!moved) looking.point(session.project, at).let { session.writing = Spot(it.x.toDouble(), it.y.toDouble()) }
    }

    override fun cancel() {
        if (held) move.cancel()
    }
}

/** Il prossimo tocco prende il colore della foto. */
internal class DropperTouch(private val editor: PhotoEditor, private val session: PhotoSession, private val looking: Looking) : Touching {
    override val taps get() = true
    private var at = Offset.Zero

    override fun start(at: Offset): Boolean {
        this.at = at
        session.finger = at
        return true
    }

    override fun move(at: Offset, by: Offset) = start(at).let { }

    override fun end(moved: Boolean) {
        session.finger = null
        val take = session.hand.dropper ?: return
        session.hand.dropper = null
        editor.colorAt(looking.point(session.project, at).let { Spot(it.x.toDouble(), it.y.toDouble()) }, take)
    }

    override fun cancel() {
        session.finger = null
    }
}

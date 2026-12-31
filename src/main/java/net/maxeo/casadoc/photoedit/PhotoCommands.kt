package net.maxeo.casadoc.photoedit

import net.maxeo.casadoc.R
import net.maxeo.casadoc.commands.Command
import net.maxeo.casadoc.commands.Commands
import net.maxeo.casadoc.commands.Field
import net.maxeo.casadoc.commands.Order
import net.maxeo.casadoc.commands.Values
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.photoedit.gl.Painter
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.Geometry
import net.maxeo.casadoc.retouch.Retouch
import net.maxeo.casadoc.vision.Dot
import kotlin.math.roundToInt

/**
 * Tutto quello che si può fare a un'immagine a livelli. Le misure sono punti dell'immagine. I limiti si controllano qui, chiunque lo chieda: su un livello
 * bloccato, nascosto o del tipo sbagliato il comando dice perché no con un [FileProblem], e non cambia niente.
 */
object PhotoCommands : Commands<PhotoWork>() {
    val LAYER = Field.id("layer")
    val LAYERS = Field.ids("layers")

    /** Il livello sopra a cui va quello nuovo; se manca, va in cima. */
    val OVER = Field.id("over").maybe()
    val ON = Field.flag("on")
    val NAME = Field.text("name", 200)
    val TAG = Field.whole("tag", 0..Tags.OFFERED)
    val BY = Field.whole("by", -10_000..10_000)
    val GROUP = Field.id("group")
    val VALUE = Field.number("value", 0f..1f)
    val BLEND = Field.choice("blend", Blend.OFFERED)
    val WAY = Field.way("way")
    val ADJUSTMENT = Field.data("adjustment", "adjustment", write = ProjectJson::adjustment) { ProjectJson.adjustment(it).takeIf(::fits) }
    val ART = Field.data("art", "art", JsonObject("most" to JsonNumber(WORDS.toLong())), ProjectJson::art) { o -> ProjectJson.art(o).takeIf { it is Figure || it is Words && it.text.isNotBlank() && it.text.length <= WORDS } }

    /** Di quanti gradi si raddrizza, e che pezzo si tiene dell'immagine raddrizzata; se manca, il più grande senza angoli vuoti. */
    val ANGLE = Field.number("angle", -45f..45f)
    val BOX = Field.box("box")
    val WIDTH = Field.whole("width", 1..PhotoProject.LONGEST)
    val HEIGHT = Field.whole("height", 1..PhotoProject.LONGEST)

    /** Da che parte resta l'immagine cambiando la tela: da 0, in alto a sinistra, a 8. */
    val ANCHOR = Field.whole("anchor", 0..8)
    val AT = Field.spot("at")
    val FROM = Field.spot("from")
    val LINE = Field.line("line")
    val EDGE = Field.line("line", least = 3)
    val RADIUS = Field.number("radius", 0.1f..100_000f)
    val HARDNESS = Field.number("hardness", 0f..1f)
    val STRENGTH = Field.number("strength", 0f..1f)
    val JOINING = Field.choice("joining", Joining.entries)
    val TOLERANCE = Field.number("tolerance", 0f..1f)
    val EVERYWHERE = Field.flag("everywhere")
    val GROW = Field.whole("by", -200..200)
    val FEATHER = Field.whole("by", 1..200)
    val OUTSIDE = Field.flag("outside")
    val MOVE = Field.flag("move")
    val BRUSH = Field.choice("brush", Brush.entries - Brush.PATCH - Brush.PAINT)
    val REVEAL = Field.flag("reveal")
    val COLOR = Field.color("color")
    val ERASING = Field.flag("erasing")
    val KEEP = Field.flag("keep")

    /** Le immagini da aggiungere, come le chiama chi ospita la sessione: dal browser sono i posti dei suoi elenchi. */
    val FILES = Field.ids("files", 10, Field.PLACE)
    val FILE = Field.text("file", Field.PLACE)

    private const val WORDS = 2000

    // ---------------------------------------------------------------- l'elenco dei livelli

    /** Quello scelto: non è un passo, ma chi continua altrove lo ritrova. */
    val select = command("select", LAYER) { v, _ -> if (project.find(v[LAYER]) != null) selected = v[LAYER] }

    val show = change("show", LAYERS, ON) { p, v -> each(p, v[LAYERS]) { it.copy(visible = v[ON]) } }
    val rename = change("rename", LAYER, NAME) { p, v -> Edits.update(p, v[LAYER]) { it.copy(name = v[NAME]) } }
    val tag = change("tag", LAYERS, TAG) { p, v -> each(p, v[LAYERS]) { it.copy(tag = v[TAG]) } }
    val lock = change("lock", LAYER, ON) { p, v -> Edits.update(p, v[LAYER]) { it.copy(locked = v[ON]) } }
    val opacity = change("opacity", LAYER, VALUE, live = true) { p, v -> Edits.update(p, v[LAYER]) { it.copy(opacity = v[VALUE]) } }

    /** La fusione di un gruppo che lascia passare tutto è quella dei suoi livelli. */
    val blend = change("blend", LAYER, BLEND) { p, v -> Edits.update(p, v[LAYER]) { if ((it.content as? Group)?.through == true) it else it.copy(blend = v[BLEND]) } }
    val duplicate = command("duplicate", LAYERS) { v, _ ->
        val all = Edits.picked(project, v[LAYERS].toSet()).mapNotNull(project::find)
        step(all.fold(project) { p, l -> Edits.duplicate(p, l.id, tr(R.string.photoedit_copy_of, l.name)) })
        all.singleOrNull()?.let { l -> Edits.siblings(project, l.id).let { near -> selected = near.getOrNull(near.indexOfFirst { it.id == l.id } + 1)?.id } }
    }
    val remove = command("remove", LAYERS) { v, _ ->
        step(Edits.remove(project, v[LAYERS].toSet()))
    }
    val shift = change("shift", LAYER, BY) { p, v -> Edits.shift(p, v[LAYER], v[BY]) }
    val clip = change("clip", LAYER, ON) { p, v -> Edits.clip(p, v[LAYER], v[ON]) }
    val group = command("group", LAYERS) { v, _ ->
        val all = together(v[LAYERS])
        val id = Edits.newId()
        step(Edits.group(project, all, id, tr(R.string.photoedit_group)))
        selected = id
    }
    val ungroup = command("ungroup", LAYER) { v, _ ->
        val g = project.find(v[LAYER])?.content as? Group ?: return@command
        step(Edits.ungroup(project, v[LAYER]))
        selected = g.layers.lastOrNull()?.id
    }
    val into = command("into", LAYER, GROUP) { v, _ ->
        step(Edits.into(project, v[LAYER], v[GROUP]))
        selected = v[LAYER]
    }
    val out = command("out", LAYER) { v, _ ->
        step(Edits.out(project, v[LAYER]))
        selected = v[LAYER]
    }

    /** I livelli scelti diventano uno solo: quelli nascosti sparirebbero, e una regolazione in fondo cambierebbe solo il vuoto. */
    val merge = command("merge", LAYERS) { v, _ -> merge(together(v[LAYERS]).also { all -> if (all.any { !it.visible } || all[0].content is Adjust) refuse(R.string.photoedit_not_merged) }) }

    /** Il livello con quello sotto, o coi suoi agganciati. */
    val mergeDown = command("merge-down", LAYER) { v, _ -> merge(joined(project, v[LAYER]) ?: refuse(R.string.photoedit_not_merged)) }
    val mergeGroup = command("merge-group", LAYER) { v, _ -> merge(listOf(project.find(v[LAYER])?.takeIf { it.content is Group } ?: return@command)) }
    val mergeAll = command("merge-all") { _, _ -> if (project.layers.size > 1) merge(project.layers) }

    /** Con che cosa si unirebbe [id] scendendo; null se non si può. */
    fun joined(p: PhotoProject, id: String): List<Layer>? {
        val l = p.find(id)?.takeIf { it.visible } ?: return null
        val near = Edits.siblings(p, id)
        val at = near.indexOfFirst { it.id == id }
        // fra due livelli che si vedono; quelli agganciati si uniscono insieme alla loro base
        near.clippings().firstOrNull { g -> g.any { it.id == id } }?.takeIf { it.size > 1 && it[0].id != id }?.let { return it }
        return near.getOrNull(at - 1)?.takeIf { b -> !l.clipped && !b.clipped && b.content !is Adjust }?.let { listOf(it, l) + near.drop(at + 1).takeWhile { x -> x.clipped } }
    }

    // ---------------------------------------------------------------- livelli nuovi

    val addEmpty = command("add-empty", OVER) { v, _ ->
        val made = blank(tr(R.string.photoedit_add_empty))
        step(Edits.add(project, made, v.maybe(OVER)))
        selected = made.id
    }
    val addPictures = command("add-pictures", FILES, OVER) { v, _ -> layers({ stack(it, v.maybe(OVER)) }) { v[FILES].map { name -> host.reading(name) { file, title -> layer(file, title) } } } }

    /** Un testo o una forma. */
    val addArt = command("add-art", ART, WAY, NAME, OVER) { v, _ -> place(v[ART], v[WAY], v[NAME], v.maybe(OVER)) }

    /** Il testo o la forma del livello, cambiati: durante un gesto se ne vede una prova. */
    val art: Command<PhotoWork> = command("art", LAYER, ART, live = true) { v, live ->
        if ((project.find(v[LAYER])?.content as? Picture)?.made?.art.let { it == null || it == Ink }) return@command
        sketch(v[LAYER], v[ART])
        if (!live) redraw()
    }

    /** Quello che si vede dietro al soggetto scontornato: niente, un colore, la foto sfocata o un'altra foto. */
    val backdropNone = command("backdrop-none", LAYER) { v, _ -> behind(v[LAYER]) { _, _ -> null } }
    val backdropColor = command("backdrop-color", LAYER, COLOR) { v, _ -> behind(v[LAYER]) { p, id -> Cutting.color(store, p, id, tr(R.string.cutout_backdrop), v[COLOR]) } }
    val backdropBlur = command("backdrop-blur", LAYER) { v, _ -> behind(v[LAYER]) { p, id -> Painter(store).use { Cutting.blurred(store, p, id, tr(R.string.cutout_backdrop), Cutting.BLUR, it) } } }
    val backdropPhoto = command("backdrop-photo", LAYER, FILE) { v, _ ->
        layers({ made ->
            if (project.find(v[LAYER]) != null) step(Cutting.put(project, v[LAYER], Cutting.photo(project, v[LAYER], tr(R.string.cutout_backdrop), (made.single().content as Picture).pixels)))
            selected = v[LAYER]
        }) { listOf(host.reading(v[FILE]) { file, title -> layer(file, title) }) }
    }

    // ---------------------------------------------------------------- regolazioni

    /** Una regolazione nuova: su tutto va in cima, su un livello solo si aggancia a quello. Con una selezione vale solo lì. */
    val addAdjustment = command("add-adjustment", ADJUSTMENT, LAYER.maybe()) { v, _ ->
        val only = v.maybe(LAYER)?.let(project::find)
        val l = Layer(Edits.newId(), tr(v[ADJUSTMENT].label), Adjust(v[ADJUSTMENT]), clipped = only != null, mask = project.selection)
        step(Edits.add(project, l, (only ?: project.layers.last()).id))
        selected = l.id
    }
    val adjust = change("adjust", LAYER, ADJUSTMENT, live = true) { p, v -> Edits.update(p, v[LAYER]) { if (it.content is Adjust) it.copy(content = Adjust(v[ADJUSTMENT])) else it } }

    /** Un filtro o un effetto al posto di un altro: restano quanto si vede e la grandezza scelte. */
    val swapFilter = change("swap-filter", LAYER, ADJUSTMENT) { p, v ->
        val a = v[ADJUSTMENT]
        Edits.update(p, v[LAYER]) { l ->
            val now = l.adjustment
            if (now is Filter && a is Filter || now is Style && a is Style) l.copy(name = tr(a.label), visible = true, content = Adjust(if (a is Style) (now as Style).copy(kind = a.kind) else a)) else l
        }
    }

    /** La luce che serve, guardando l'immagine. */
    val improve = command("improve", LAYER.maybe()) { v, _ -> improve(v.maybe(LAYER)) }

    // ---------------------------------------------------------------- posto e misure

    /** Sposta, ingrandisce o gira il livello, rispetto a com'era all'inizio del gesto. */
    val move = command("move", LAYER, WAY, live = true) { v, live ->
        val l = base.find(v[LAYER]) ?: return@command
        if (l.locked) refuse(R.string.photoedit_locked_detail)
        if (!Edits.shown(project, l.id)) refuse(R.string.photoedit_hidden_detail)
        val next = l.moved(v[WAY])
        // un livello perso lontano o grande come una città non si ritrova più, e i suoi numeri non si rileggono dalla bozza
        if (Edits.bounds(next)?.let { b -> maxOf(-b.left, -b.top, b.right, b.bottom) > FAR || maxOf(b.width, b.height) < .5 } == true) return@command
        change(live) { p -> Edits.update(p, l.id) { next } }
    }
    val crop = command("crop", ANGLE, BOX.maybe()) { v, _ ->
        whole()
        val p = project
        val g = Geometry(p.width, p.height, Retouch(angle = Math.round(v[ANGLE] * 10) / 10.0, crop = v.maybe(BOX)))
        if (!g.untouched) step(if (g.straight) Edits.crop(p, g.frame) else Edits.canvas(p, g.outWidth, g.outHeight, g.output))
    }

    /** Un quarto di giro in senso antiorario. */
    val turn = command("turn") { _, _ ->
        whole()
        change(false) { p -> Edits.canvas(p, p.height, p.width, Affine(0.0, -1.0, p.height.toDouble(), 1.0, 0.0, 0.0)) }
    }
    val mirror = command("mirror") { _, _ ->
        whole()
        change(false) { p -> Edits.canvas(p, p.width, p.height, Affine(-1.0, 0.0, p.width.toDouble(), 0.0, 1.0, 0.0)) }
    }
    val resize = command("resize", WIDTH, HEIGHT) { v, _ ->
        room(v)
        step(Edits.resize(project, v[WIDTH], v[HEIGHT]))
    }
    val canvas = command("canvas", WIDTH, HEIGHT, ANCHOR) { v, _ ->
        room(v)
        val (w, h) = v[WIDTH] to v[HEIGHT]
        val p = project
        step(Edits.canvas(p, w, h, Affine.move(((w - p.width) * (v[ANCHOR] % 3) / 2.0).roundToInt().toDouble(), ((h - p.height) * (v[ANCHOR] / 3) / 2.0).roundToInt().toDouble())))
    }

    /** Se un'immagine può essere grande così. */
    fun fits(width: Int, height: Int) = width in 1..PhotoProject.LONGEST && height in 1..PhotoProject.LONGEST && width.toLong() * height <= PhotoProject.POINTS

    // ---------------------------------------------------------------- selezioni

    val selectAll = command("select-all") { _, _ -> pick { all(it) } }
    val selectNone = command("select-none") { _, _ ->
        trace = null
        step(project.copy(selection = null))
    }
    val selectInverted = command("select-inverted") { _, _ -> pick { inverted(it) } }
    val selectRectangle = command("select-rectangle", BOX, JOINING) { v, _ -> pick { rectangle(it, v[BOX], v[JOINING]) } }
    val selectEllipse = command("select-ellipse", BOX, JOINING) { v, _ -> pick { ellipse(it, v[BOX], v[JOINING]) } }
    val selectShape = command("select-shape", EDGE, JOINING) { v, _ -> pick { shape(it, v[EDGE], v[JOINING]) } }
    val selectBrush = command("select-brush", LINE, RADIUS, HARDNESS, JOINING) { v, _ -> pick { brush(it, stroke(v), v[JOINING]) } }
    val selectWand = command("select-wand", AT, TOLERANCE, EVERYWHERE, JOINING) { v, _ -> if (v[AT].x >= 0 && v[AT].y >= 0 && v[AT].x < project.width && v[AT].y < project.height) wand(v[AT], v[JOINING], v[TOLERANCE], v[EVERYWHERE]) }

    /** La bacchetta di nuovo nello stesso punto, regolata in un altro modo. */
    val wandAgain = command("wand-again", TOLERANCE, EVERYWHERE) { v, _ -> again(v[TOLERANCE], v[EVERYWHERE]) }
    val grow = command("grow", GROW) { v, _ -> if (project.selection != null && v[GROW] != 0) pick { grown(it, v[GROW]) } }
    val feather = command("feather", FEATHER) { v, _ -> if (project.selection != null) pick { feathered(it, v[FEATHER]) } }

    /** Nasconde del livello quello che sta nella selezione, o tutto il resto. */
    val erase = command("erase", LAYER, OUTSIDE) { v, _ ->
        val id = free(v[LAYER]).id
        if (project.selection != null) turn(Waiting(null, null)) { p -> Edits.update(p, id) { it.copy(mask = Selections(store).masked(p, it.mask, v[OUTSIDE])) }.copy(selection = null) }
    }

    /** Il pezzo scelto in un livello nuovo; togliendolo dal suo, se glielo si chiede. */
    val separate = command("separate", LAYER, MOVE) { v, _ ->
        val l = project.find(v[LAYER])
        if (l == null || l.content is Adjust) refuse(R.string.photoedit_choose_picture)
        if (v[MOVE] && l.locked) refuse(R.string.photoedit_locked_detail)
        if (project.selection != null) separate(l.id, v[MOVE])
    }

    // ---------------------------------------------------------------- maschere e pennelli

    val maskOn = change("mask-on", LAYER, ON) { p, v -> Edits.update(p, v[LAYER]) { l -> l.copy(mask = l.mask?.copy(on = v[ON])) } }
    val maskRemove = change("mask-remove", LAYER) { p, v -> Edits.update(p, v[LAYER]) { it.copy(mask = null) } }
    val maskSelection = command("mask-selection", LAYER) { v, _ ->
        val id = usable(v[LAYER]).id
        if (project.selection != null) turn(Waiting(null, null)) { p -> Edits.update(p, id) { it.copy(mask = Selections(store).masked(p, it.mask, true)) } }
    }
    val maskInvert = command("mask-invert", LAYER) { v, _ ->
        val id = usable(v[LAYER]).id
        turn(Waiting(null, null)) { p ->
            Edits.update(p, id) { l -> l.copy(mask = l.mask?.let { m -> Selections(store).inverted(p.copy(selection = m))?.copy(outside = 255 - m.outside, on = m.on) ?: Mask(store.create(1, 1, intArrayOf(0), 1), STILL, 255 - m.outside) }) }
        }
    }
    val maskToSelection = command("mask-to-selection", LAYER) { v, _ -> project.find(v[LAYER])?.mask?.let { m -> pick { from(it, m) } } }

    /** Una pennellata; per clonare, FROM è di quanto è lontano il posto da cui si copia. Durante il gesto si manda tutta la linea fatta fin lì. */
    val brush = command("brush", LAYER, BRUSH, LINE, RADIUS, HARDNESS, STRENGTH, FROM.maybe(), live = true) { v, live ->
        if (v[BRUSH] == Brush.CLONE && v.maybe(FROM) == null) return@command
        stroke(Job(picture(v[LAYER]).id, v[BRUSH], v[STRENGTH], v.maybe(FROM)), stroke(v), live)
    }
    val maskBrush = command("mask-brush", LAYER, LINE, RADIUS, HARDNESS, STRENGTH, REVEAL, live = true) { v, live -> stroke(Job(seen(v[LAYER]).id, null, v[STRENGTH], reveal = v[REVEAL]), stroke(v), live) }

    /** La zona LINE del livello rifatta con quello che sta FROM più in là. */
    val patch = command("patch", LAYER, EDGE, FROM, live = true) { v, live -> stroke(Job(picture(v[LAYER]).id, Brush.PATCH, 1f, v[FROM]), Region(v[EDGE]), live) }

    /** Una pennellata di colore, o la gomma: su LAYER se è un disegno, se no su un livello nuovo sopra a OVER. */
    val draw = command("draw", LAYER.maybe(), OVER, LINE, RADIUS, HARDNESS, STRENGTH, COLOR, ERASING.maybe()) { v, _ ->
        val own = v.maybe(LAYER)?.let(project::find)?.takeIf { drawable(it, project) }
        val erasing = v.maybe(ERASING) == true
        if (own == null && erasing && !drawing) refuse(R.string.photoedit_nothing_drawn)
        draw(Job(own?.id ?: sheet().id, if (erasing) Brush.ERASE else Brush.PAINT, v[STRENGTH], color = ArtDraw.color(v[COLOR], project.wide)), stroke(v), own ?: sheet(), v.maybe(OVER))
    }

    // ---------------------------------------------------------------- scontornare

    /** Quello che c'è nel punto AT si tiene, o si toglie. */
    val cutout = command("cutout", LAYER, AT, KEEP, RADIUS.maybe()) { v, _ ->
        val l = subject(v[LAYER])
        if (v[AT].x !in 0.0..project.width.toDouble() || v[AT].y !in 0.0..project.height.toDouble()) return@command
        if (!v[KEEP] && l.mask == null) refuse(R.string.cutout_tap)
        cut(l.id, v[AT], v[KEEP], v.maybe(RADIUS)?.toDouble() ?: (14.0 / zoom), false)
    }

    /** Il soggetto al centro, per chi non può toccare la foto. */
    val cutoutMiddle = command("cutout-middle", LAYER) { v, _ -> cut(subject(v[LAYER]).id, Spot(project.width / 2.0, project.height / 2.0), true, 1.0, true) }

    // ---------------------------------------------------------------- pezzi

    private const val FAR = 900_000.0

    /** Un cambiamento che si calcola subito da com'è l'immagine. */
    private fun change(name: String, vararg fields: Field<*>, live: Boolean = false, make: PhotoWork.(PhotoProject, Values) -> PhotoProject) = command(name, *fields, live = live) { v, on -> change(on) { make(it, v) } }

    private fun each(p: PhotoProject, ids: List<String>, change: (Layer) -> Layer) = ids.fold(p) { now, id -> Edits.update(now, id, change) }
    private fun stroke(v: Values) = Stroke(v[LINE], v[RADIUS].toDouble(), v[HARDNESS].toDouble())
    private fun refuse(text: Int): Nothing = throw FileProblem(UiText(text))

    /** I valori che i cursori possono dare: quelli dei file di altri programmi vanno anche oltre, ma da qui non si scelgono. */
    private fun fits(a: Adjustment) = when (a) {
        is Curves -> listOf(a.all, a.red, a.green, a.blue).all { c -> c.size <= Curves.MOST && c.zipWithNext().all { (x, y) -> x.x < y.x } }
        is Levels -> listOf(a.all, a.red, a.green, a.blue).all { it.black <= it.white - 2 }
        else -> true
    }

    private fun PhotoWork.together(ids: List<String>) = Edits.together(project, ids.toSet()) ?: refuse(R.string.photoedit_not_together)

    /** Un livello che si può cambiare. */
    private fun PhotoWork.usable(id: String): Layer = (project.find(id) ?: refuse(R.string.photoedit_choose_picture)).also { if (it.locked) refuse(R.string.photoedit_locked_detail) }
    private fun PhotoWork.free(id: String) = usable(id).also { if (it.content is Adjust) refuse(R.string.photoedit_choose_picture) }
    private fun PhotoWork.seen(id: String) = usable(id).also { if (!it.visible) refuse(R.string.photoedit_hidden_detail) }
    private fun PhotoWork.picture(id: String) = seen(id).also { if (it.content !is Picture) refuse(R.string.photoedit_choose_picture) }

    private fun PhotoWork.subject(id: String) = (Cutting.target(project, id) ?: refuse(R.string.photoedit_choose_picture)).also { if (it.locked) refuse(R.string.photoedit_locked_detail) }

    private fun PhotoWork.cut(id: String, at: Spot, keep: Boolean, radius: Double, near: Boolean) {
        val tap = CutTap(Dot((at.x / project.width).toFloat(), (at.y / project.height).toFloat()), keep)
        turn(Waiting(Trace.Line(listOf(at), radius), null), { selected = id }) { p -> host.cut(this, p, id, tap, near) }
    }

    private fun PhotoWork.behind(id: String, make: (PhotoProject, String) -> Layer?) {
        val l = subject(id).id
        turn(Waiting(null, null), { selected = l }) { p -> if (p.find(l) == null) p else Cutting.put(p, l, make(p, l)) }
    }

    /** Se ci si può disegnare: è un disegno, ed è grande almeno quanto l'immagine. */
    fun drawable(l: Layer, p: PhotoProject): Boolean {
        val c = l.content as? Picture ?: return false
        if (c.made?.art != Ink || l.locked || !l.visible) return false
        val back = c.place.inverse()
        val b = c.pixels.box
        return p.box.corners().all { (x, y) -> back.x(x, y) in -1.0..b.right + 1 && back.y(x, y) in -1.0..b.bottom + 1 }
    }

    /** Un gesto sui punti: a metà se ne vede la prova, alla fine si cambiano davvero. */
    private fun PhotoWork.stroke(job: Job, cover: Cover, live: Boolean) {
        if (!live && trial != null) return paint(job, cover, trial)
        // sulla maschera si continua da com'è adesso, anche se le pennellate di prima non sono ancora finite
        val now = Painting(store, if (job.brush == null) awaited else project, job, project.box, (cover as? Stroke)?.radius ?: 1.0, (cover as? Stroke)?.hardness ?: 1.0)
        if (cover is Stroke) cover.points.forEach(now::add) else now.fill(cover as Region)
        trace = if (job.brush == Brush.HEAL) Trace.Line((cover as Stroke).points, cover.radius) else null
        if (live) preview = { now.show(it) } else paint(job, cover) { now.show(it) }
    }

    /** Un fotogramma del montaggio deve restare grande com'è: torna sopra gli altri. */
    private fun PhotoWork.whole() { if (info.origin.clip?.frame != null) refuse(R.string.photoedit_frame_size) }

    private fun PhotoWork.room(v: Values) {
        whole()
        if (!fits(v[WIDTH], v[HEIGHT])) throw FileProblem(UiText(R.string.photoedit_size_limit, PhotoProject.LONGEST, PhotoProject.POINTS / 1_000_000))
    }
}

/** Un comando dei [PhotoCommands] coi suoi valori. */
typealias PhotoOrder = Order<PhotoWork>

package net.maxeo.casadoc.ui.photoedit

import net.maxeo.casadoc.photoedit.PhotoCommands
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.Pen
import net.maxeo.casadoc.PhotoEditor
import net.maxeo.casadoc.PhotoSession
import net.maxeo.casadoc.PhotoTool
import net.maxeo.casadoc.Picking
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.photoedit.Brush
import net.maxeo.casadoc.photoedit.Edits
import net.maxeo.casadoc.photoedit.Figure
import net.maxeo.casadoc.photoedit.PhotoFiles
import net.maxeo.casadoc.photoedit.Words
import net.maxeo.casadoc.retouch.Geometry
import net.maxeo.casadoc.retouch.Retouch
import net.maxeo.casadoc.ui.CasadocTheme
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.ui.MenuAction
import net.maxeo.casadoc.ui.OverflowMenu
import net.maxeo.casadoc.ui.edit.TopBackHandler
import net.maxeo.casadoc.ui.export.ExportScreen
import net.maxeo.casadoc.ui.files.rememberFilePicker
import net.maxeo.casadoc.ui.retouch.ColorsIcon
import net.maxeo.casadoc.ui.retouch.SavingDialog
import net.maxeo.casadoc.ui.retouch.frame

/** L'editor avanzato, coi livelli. Come il ritocco veloce, sul nero e coi colori del tema scuro. */
@Composable
internal fun PhotoEditorScreen(model: AppViewModel, session: PhotoSession) = CasadocTheme(dark = true) {
    val editor = model.photoEditor
    val project = session.project
    var asking by rememberSaveable { mutableStateOf(false) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    // uscendo si è scelto di salvare: poi si chiude
    var last by rememberSaveable { mutableStateOf(false) }
    var before by remember { mutableStateOf(false) }
    var snap by remember { mutableStateOf<Edits.Snap?>(null) }
    // il pannello abbassato lascia lo schermo alla foto; lo strumento resta in mano
    var lowered by rememberSaveable { mutableStateOf(false) }
    // quanto può essere alto, in dp, se lo si è scelto trascinando la maniglia
    var tall by rememberSaveable { mutableStateOf<Float?>(null) }
    var content by remember { mutableIntStateOf(0) }
    val looking = remember(session) { Looking() }
    var crop by remember(session, project.width, project.height) { mutableStateOf(Retouch(tall = project.height > project.width)) }
    val leave = { if (editor.unsaved) leaving = true else editor.close() }
    // una foto del montaggio non si salva da nessuna parte: torna lì
    val clip = session.info.origin.clip != null
    val save = { away: Boolean ->
        if (clip) editor.done() else if (editor.direct) editor.save(away) else {
            last = away
            asking = true
        }
    }
    val gallery = rememberFilePicker(PickKind.PHOTOS, limit = 10) { editor.add(it) }
    // si apre con le scelte di adesso, e finché c'è copre l'editor
    val exporting = remember(asking, session) { if (asking) editor.export() else null }
    LaunchedEffect(asking) { if (!asking) editor.endExport() }
    LightSystemIcons(exporting == null)
    TopBackHandler(model) {
        when {
            editor.saving -> Unit
            asking -> asking = false
            session.picked.isNotEmpty() -> session.picked = emptySet()
            session.tool != null -> session.tool = null
            else -> leave()
        }
    }
    LaunchedEffect(session.tool) { if (session.tool == PhotoTool.CROP || session.tool == PhotoTool.SIZE) looking.whole() }

    Box(Modifier.fillMaxSize()) {
    // sotto «Salva con nome» l'editor resta com'è, ma TalkBack non lo legge
    Surface(if (exporting != null) Modifier.fillMaxSize().clearAndSetSemantics {} else Modifier.fillMaxSize(), color = Color.Black) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 4.dp, end = 8.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
                IconAction(Icons.Back, stringResource(R.string.common_close), onClick = leave)
                Text(session.info.title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconAction(Icons.Undo, stringResource(R.string.document_undo), enabled = session.history.canUndo && session.waiting.isEmpty(), onClick = session::undo)
                IconAction(Icons.Redo, stringResource(R.string.document_redo), enabled = session.history.canRedo && session.waiting.isEmpty(), onClick = session::redo)
                OverflowMenu(stringResource(R.string.photoedit_menu), listOfNotNull(
                    MenuAction(Icons.Save, tr(R.string.photoedit_save_as)) {
                        last = false
                        asking = true
                    },
                    MenuAction(Icons.Gallery, tr(R.string.photoedit_add_photo), run = gallery),
                    MenuAction(Icons.Photo, tr(R.string.photoedit_take_photo)) { model.camera.layer() },
                    if (project.layers.size > 1) MenuAction(Icons.Merge, tr(R.string.photoedit_merge_all)) { session.run(PhotoCommands.mergeAll()) } else null,
                ))
                Button({ save(false) }, Modifier.heightIn(min = 48.dp), enabled = !editor.saving && session.waiting.isEmpty(), contentPadding = PaddingValues(horizontal = 16.dp)) {
                    // accanto agli altri pulsanti c'è poco posto: coi caratteri molto grandi cresce meno
                    Text(stringResource(if (clip) R.string.video_photo_done else R.string.common_save), fontSize = MaterialTheme.typography.labelLarge.fontSize * minOf(1f, 1.3f / LocalDensity.current.fontScale), maxLines = 1)
                }
            }
            BoxWithConstraints(Modifier.weight(1f)) {
                val wide = maxWidth > maxHeight * 1.1f || maxWidth >= 840.dp
                val room = maxHeight
                val density = LocalDensity.current
                val most = if (wide) room - 76.dp - 28.dp else minOf(tall?.dp ?: (room * 0.48f - 28.dp), room * 0.75f)
                val view: @Composable (Modifier) -> Unit = { m -> View(model, session, looking, crop, { crop = it }, before, { before = it }, snap, { snap = it }, m) }
                val panel: @Composable (Modifier) -> Unit = { m ->
                    Surface(m, color = MaterialTheme.colorScheme.surfaceContainer) {
                        Column {
                            PanelHandle(lowered, { if (lowered) 0 else content }, {
                                lowered = it
                                // chiuso piccolissimo, si riapre grande come al solito
                                if (!it && (tall ?: 100f) < LEAST) tall = null
                            }, if (wide) null else { h ->
                                tall = with(density) { h.toDp() }.value.coerceIn(0f, room.value * 0.75f)
                                lowered = false
                            }) {
                                if (!wide && (tall ?: 100f) < LEAST) {
                                    lowered = true
                                    tall = null
                                }
                            }
                            // quello che si apre dalla lista comincia dall'alto
                            if (!lowered) Column((if (wide) Modifier else Modifier.heightIn(max = most)).onSizeChanged { content = it.height }.verticalScroll(remember(session.tool, session.layer?.id.takeIf { session.tool != PhotoTool.LAYERS && session.layer?.adjustment != null }) { androidx.compose.foundation.ScrollState(0) }).padding(bottom = 8.dp)) {
                                when (session.tool) {
                                    PhotoTool.LAYERS -> LayersPanel(editor, session, gallery, model::say)
                                    PhotoTool.MOVE -> MovePanel(session)
                                    PhotoTool.ADJUST -> AdjustPanel(session, most) { session.run(PhotoCommands.improve(PhotoCommands.LAYER of it?.id)) }
                                    PhotoTool.FILTERS -> FilterPanel(session)
                                    PhotoTool.TEXT -> TextPanel(editor, session, looking.of(project).zoom)
                                    PhotoTool.DRAW -> DrawPanel(editor, session, looking.of(project).zoom)
                                    PhotoTool.CUTOUT -> CutoutPanel(model, session)
                                    PhotoTool.SELECT -> SelectPanel(session)
                                    PhotoTool.RETOUCH -> RetouchPanel(session)
                                    PhotoTool.MASK -> MaskPanel(session)
                                    PhotoTool.CROP -> CropPanel(session, crop) { crop = it }
                                    PhotoTool.SIZE -> SizePanel(session)
                                    null -> Unit
                                }
                            }
                        }
                    }
                }
                // di traverso i comandi stanno di fianco, se no alla foto non resterebbe niente
                if (wide && !(lowered && session.tool != null)) Row(Modifier.fillMaxSize()) {
                    view(Modifier.weight(1f).fillMaxHeight())
                    Column(Modifier.width(360.dp.coerceAtMost(this@BoxWithConstraints.maxWidth / 2)).fillMaxHeight()) {
                        Tools(editor, session, gallery) { lowered = false }
                        if (session.tool != null) panel(Modifier.fillMaxWidth().weight(1f))
                    }
                } else Column(Modifier.fillMaxSize()) {
                    view(Modifier.weight(1f).fillMaxWidth())
                    if (session.tool != null) panel(Modifier.fillMaxWidth())
                    Tools(editor, session, gallery) { lowered = false }
                }
            }
        }
        if (editor.dot == true && !editor.saving) QuickDot(quickItems(editor, session), editor.dotPlace, editor::moveDot, Modifier.safeDrawingPadding())
    }
    if (exporting != null) CasadocTheme {
        ExportScreen(exporting, if (project.layers.size > 1 || PhotoFiles.layered(project)) stringResource(R.string.photoedit_flat_warning) else null, { asking = false }) {
            asking = false
            editor.saveAs(it, last)
        }
    }
    }
    if (leaving) UnsavedDialog({ leaving = false }, {
        leaving = false
        editor.close()
    }) {
        leaving = false
        save(true)
    }
    if (session.writing != null || session.rewriting) WordsDialog(editor, session, looking.of(project).zoom)
    if (editor.warn) LostDialog(session.info.lost) { editor.warn = false }
    if (editor.saving) SavingDialog(model.jobs, stringResource(R.string.retouch_saving_photo), null, editor.finishing, editor::stop.takeIf { editor.finishing != null })
}

/** Sotto questa altezza, in dp, il pannello lasciato si chiude. */
private const val LEAST = 40f

/** L'immagine, con sopra quello che serve allo strumento in mano. */
@Composable
private fun View(
    model: AppViewModel, session: PhotoSession, looking: Looking, crop: Retouch, onCrop: (Retouch) -> Unit, before: Boolean, onBefore: (Boolean) -> Unit, snap: Edits.Snap?, onSnap: (Edits.Snap?) -> Unit, modifier: Modifier,
) {
    val density = LocalDensity.current
    val near = with(density) { 28.dp.toPx() }
    val far = with(density) { 36.dp.toPx() }
    val dp = density.density
    val project = session.project
    val tool = session.tool
    var surface by remember { mutableStateOf<android.view.SurfaceView?>(null) }
    val cut by androidx.compose.runtime.rememberUpdatedState(crop)
    val setCut by androidx.compose.runtime.rememberUpdatedState(onCrop)
    val setSnap by androidx.compose.runtime.rememberUpdatedState(onSnap)
    val dropping = session.hand.dropper != null
    val freehand = session.hand.pen.freehand
    val touching = remember(session, tool, near, far, dropping, freehand) {
        val refused = { text: Int -> model.say(UiText(text)) }
        if (dropping) DropperTouch(model.photoEditor, session, looking) else when (tool) {
            PhotoTool.TEXT -> WordsTouch(session, looking, MoveTouch(session, looking, near, far, { setSnap(it) }, refused, { session.artOf(it) is Words }))
            PhotoTool.DRAW -> if (freehand) SheetTouch(session, looking, dp, model::say)
                else FigureTouch(model.photoEditor, session, looking, dp, MoveTouch(session, looking, near, far, { setSnap(it) }, refused, { session.artOf(it) is Figure }, grips = true))
            PhotoTool.MOVE, PhotoTool.LAYERS -> MoveTouch(session, looking, near, far, { setSnap(it) }, refused)
            PhotoTool.CUTOUT -> CutoutTouch(model.cutouts, session, looking, dp, refused)
            PhotoTool.SELECT -> PickTouch(session, looking, dp)
            PhotoTool.RETOUCH, PhotoTool.MASK -> BrushTouch(session, looking, dp, tool == PhotoTool.MASK, model::say)
            PhotoTool.CROP -> CropTouch(session, looking, near, { cut }) { setCut(it) }
            else -> null
        }
    }
    val g = Geometry(project.width, project.height, crop)
    val shown = if (before) session.start else if (tool == PhotoTool.CROP && !g.straight) remember(project, crop.angle) { Edits.canvas(project, project.width, project.height, g.placed) } else session.shown
    val accent = MaterialTheme.colorScheme.primary
    val brushing = tool == PhotoTool.RETOUCH && session.hand.brush != Brush.PATCH || tool == PhotoTool.MASK || tool == PhotoTool.SELECT && session.hand.picking == Picking.BRUSH
    // quanto è largo sullo schermo quello che si ha in mano: il cerchio intorno al dito
    val ring = if (dropping) 0f else if (tool == PhotoTool.DRAW && freehand) session.hand.nib * dp else if (brushing) session.hand.reach * dp else 0f
    Box(modifier) {
        PhotoCanvas(session, shown, looking, touching, stringResource(R.string.photoedit_image, project.width, project.height), onBefore, { model.say(UiText(R.string.photoedit_not_shown)) }, Modifier.fillMaxSize(), { surface = it }) {
            if (!before) when (tool) {
                PhotoTool.SELECT, PhotoTool.RETOUCH, PhotoTool.MASK, PhotoTool.CUTOUT -> traces(session, looking.of(project), ring, accent)
                PhotoTool.DRAW -> if (freehand) traces(session, looking.of(project), ring, accent) else if (session.artOf(session.layer) is Figure && session.preview == null) handles(session.layer, looking.of(project), snap, far, accent)
                PhotoTool.TEXT -> if (session.artOf(session.layer) is Words) handles(session.layer, looking.of(project), snap, far, accent)
                PhotoTool.MOVE, PhotoTool.LAYERS -> handles(session.layer, looking.of(project), snap, far, accent)
                PhotoTool.CROP -> looking.of(project).onScreen(g.frame).let { (at, size) -> frame(at, size) }
                else -> Unit
            }
        }
        if (!before && tool != PhotoTool.CROP && project.selection != null) SelectionView(session.store, project, looking, veil = tool == PhotoTool.SELECT)
        val finger = session.finger
        if (finger != null && (dropping || brushing || tool == PhotoTool.RETOUCH || tool == PhotoTool.DRAW || session.hand.picking == Picking.LASSO)) Loupe(surface, finger, ring)
        // un lavoro che dura si vede
        var long by remember { mutableStateOf(false) }
        LaunchedEffect(session.waiting.isNotEmpty()) {
            long = false
            if (session.waiting.isNotEmpty()) {
                kotlinx.coroutines.delay(350)
                long = true
            }
        }
        val working = stringResource(R.string.photoedit_working)
        if (long) androidx.compose.material3.LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth().semantics { contentDescription = working })
        if (before) Surface(Modifier.align(Alignment.TopCenter).padding(8.dp), MaterialTheme.shapes.small, Color.Black.copy(alpha = 0.6f)) { Text(stringResource(R.string.retouch_before), Modifier.padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge) }
    }
}

/**
 * La maniglia in cima al pannello: trascinata segue il dito, e il pannello resta alto quanto lo si lascia; toccata lo abbassa del tutto, o lo rialza.
 * [height] è quanto è alto adesso quello che c'è sotto; [onHeight] null: qui l'altezza non si sceglie, e trascinando si abbassa e basta.
 */
@Composable
private fun PanelHandle(lowered: Boolean, height: () -> Int, onLower: (Boolean) -> Unit, onHeight: ((Float) -> Unit)?, onDone: () -> Unit) {
    val label = stringResource(if (lowered) R.string.photoedit_panel_raise else R.string.photoedit_panel_lower)
    val lower by androidx.compose.runtime.rememberUpdatedState(onLower)
    val resize by androidx.compose.runtime.rememberUpdatedState(onHeight)
    val done by androidx.compose.runtime.rememberUpdatedState(onDone)
    val tall by androidx.compose.runtime.rememberUpdatedState(height)
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Box(
        Modifier.fillMaxWidth().onGloballyPositioned { place[0] = it }.clickable(role = Role.Button) { onLower(!lowered) }.semantics { contentDescription = label }.pointerInput(Unit) {
            // la maniglia si muove col pannello: il dito si misura sullo schermo, non su di lei
            var from: Float? = null
            var start = 0
            detectVerticalDragGestures({ from = null }, { done() }, { done() }) { change, _ ->
                change.consume()
                val y = place[0]?.takeIf { it.isAttached }?.localToRoot(change.position)?.y ?: return@detectVerticalDragGestures
                val f = from ?: y.also {
                    from = it
                    start = tall()
                }
                val set = resize
                if (set != null) set(start + f - y) else if (kotlin.math.abs(y - f) > 20.dp.toPx()) lower(y > f)
            }
        }.height(28.dp),
        Alignment.Center,
    ) { Box(Modifier.size(44.dp, 5.dp).background(MaterialTheme.colorScheme.onSurfaceVariant, CircleShape)) }
}

/** Un fotogramma del montaggio deve restare grande com'è: torna sopra gli altri. */
private fun PhotoTool.fits(s: PhotoSession) = s.info.origin.clip?.frame == null || this != PhotoTool.CROP && this != PhotoTool.SIZE

/** Gli strumenti, coi loro nomi. Toccando quello in mano lo si posa. */
@Composable
private fun Tools(editor: PhotoEditor, session: PhotoSession, onAdd: () -> Unit, onRaise: () -> Unit) = Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
    Column {
        if (editor.dot == null) DotOffer(editor)
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 4.dp)) {
            val dot = editor.dot == true
            ToolItem(QuickIcon, stringResource(R.string.photoedit_dot), dot, Modifier.toggleable(dot, role = Role.Switch) { editor.dot(it) })
            for (t in PhotoTool.entries) if (t.fits(session)) {
                val on = session.tool == t
                ToolItem(t.icon, stringResource(t.label), on, Modifier.selectable(on, role = Role.Tab) {
                    session.tool = if (on) null else t
                    onRaise()
                })
            }
            ToolItem(Icons.Gallery, stringResource(R.string.photoedit_add_photo), false, Modifier.clickable(role = Role.Button, onClick = onAdd))
        }
    }
}

@Composable
private fun ToolItem(icon: ImageVector, label: String, on: Boolean, action: Modifier) {
    val color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Column(Modifier.clip(MaterialTheme.shapes.small).then(action).widthIn(min = 72.dp, max = 132.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)).heightIn(min = 60.dp).padding(horizontal = 8.dp, vertical = 8.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
        Icon(icon, null, tint = color)
        Text(label, style = MaterialTheme.typography.labelMedium, color = color, textAlign = TextAlign.Center, maxLines = 2)
    }
}

/** La prima volta il pallino si propone, con una riga che dice a che cosa serve. Coi caratteri grandi scorre: la foto e gli strumenti si devono vedere. */
@Composable
private fun DotOffer(editor: PhotoEditor) = Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 10.dp)) {
    Row(Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp * .3f).dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(QuickIcon, null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.photoedit_dot), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.photoedit_dot_detail), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Row(Modifier.align(Alignment.End)) {
        androidx.compose.material3.TextButton({ editor.dot(false) }) { Text(stringResource(R.string.photoedit_dot_no)) }
        androidx.compose.material3.TextButton({ editor.dot(true) }) { Text(stringResource(R.string.photoedit_dot_try)) }
    }
}

/** Quello che sta nel cerchio del pallino. */
@Composable
private fun quickItems(editor: PhotoEditor, session: PhotoSession): List<QuickItem> {
    val hand = session.hand
    fun take(t: PhotoTool) = { session.tool = t }
    @Composable
    fun tool(t: PhotoTool, more: List<QuickItem> = emptyList()) = QuickItem(t.icon, stringResource(t.label), session.tool == t, more, take(t))
    @Composable
    fun brush(b: Brush) = QuickItem(b.icon, stringResource(b.label), session.tool == PhotoTool.RETOUCH && hand.brush == b) {
        session.tool = PhotoTool.RETOUCH
        hand.put()
        hand.brush = b
    }
    @Composable
    fun group(all: List<Brush>, icon: ImageVector, label: String) = all.map { brush(it) }.let { l -> QuickItem(icon, label, l.any { it.on }, l) }
    val picks = Picking.entries.map { x ->
        QuickItem(x.icon, stringResource(x.label), session.tool == PhotoTool.SELECT && hand.picking == x) {
            session.tool = PhotoTool.SELECT
            hand.picking = x
        }
    }
    val masks = listOf(false, true).map { on ->
        QuickItem(if (on) Icons.Eye else HiddenIcon, stringResource(if (on) R.string.photoedit_mask_reveal else R.string.photoedit_mask_hide), session.tool == PhotoTool.MASK && hand.reveal == on) {
            session.tool = PhotoTool.MASK
            hand.reveal = on
        }
    }
    val pens = Pen.entries.map { x ->
        QuickItem(x.icon, stringResource(x.label), session.tool == PhotoTool.DRAW && hand.pen == x) {
            session.tool = PhotoTool.DRAW
            hand.pen = x
        }
    }
    val adjustments = listOf(tool(PhotoTool.FILTERS)) + ADJUSTMENTS.take(7).map { k -> QuickItem(k.icon, stringResource(k.label)) { addAdjustment(session, k) } }
    val undo = stringResource(R.string.pages_undo)
    return listOfNotNull(
        QuickItem(SelectIcon, stringResource(R.string.photoedit_select), session.tool == PhotoTool.SELECT || session.tool == PhotoTool.CUTOUT, picks + tool(PhotoTool.CUTOUT)),
        group(listOf(Brush.HEAL, Brush.PATCH, Brush.CLONE, Brush.ERASE), HealIcon, stringResource(R.string.photoedit_brush_heal)),
        group(listOf(Brush.DODGE, Brush.BURN, Brush.BLUR), Brush.DODGE.icon, stringResource(R.string.photoedit_dot_light)),
        QuickItem(PencilIcon, stringResource(R.string.photoedit_draw), pens.any { it.on }, pens),
        tool(PhotoTool.TEXT),
        QuickItem(ColorsIcon, stringResource(R.string.photoedit_adjust), session.tool == PhotoTool.ADJUST || session.tool == PhotoTool.FILTERS, adjustments),
        QuickItem(LayersIcon, stringResource(R.string.photoedit_layers), session.tool == PhotoTool.LAYERS || session.tool == PhotoTool.MOVE, listOf(tool(PhotoTool.LAYERS), tool(PhotoTool.MOVE)) + masks),
        if (PhotoTool.CROP.fits(session)) tool(PhotoTool.CROP, listOf(tool(PhotoTool.CROP), tool(PhotoTool.SIZE))) else null,
        QuickItem(Icons.Undo, undo, more = listOf(QuickItem(Icons.Undo, undo, run = session::undo), QuickItem(Icons.Redo, stringResource(R.string.document_redo), run = session::redo))),
    )
}

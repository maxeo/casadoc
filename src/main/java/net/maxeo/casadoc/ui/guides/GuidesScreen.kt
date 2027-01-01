package net.maxeo.casadoc.ui.guides

import android.animation.ValueAnimator
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.Section
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.ui.AppMenu
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.ui.Loading
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.MenuAction
import net.maxeo.casadoc.ui.SearchField
import net.maxeo.casadoc.ui.OldWebView
import net.maxeo.casadoc.ui.WebEngine
import net.maxeo.casadoc.ui.files.FilesTop
import net.maxeo.casadoc.ui.settings.SettingsSearch
import kotlin.math.abs

/** «Come si fa» nel menu di uno strumento: apre la guida [id], e tornando indietro si è di nuovo lì. */
fun howTo(model: AppViewModel, id: String): MenuAction? = Guides.of(id)?.let { g -> MenuAction(Icons.Info, tr(R.string.guides_how)) { model.guides.show(g) } }

/** Lo stesso con un'icona, nella testata degli strumenti dove c'è posto. */
@Composable
fun HowToButton(model: AppViewModel, id: String) {
    val g = Guides.of(id) ?: return
    IconAction(Icons.Info, stringResource(R.string.guides_how)) { model.guides.show(g) }
}

/** Lo stesso dove le guide sono più di una: si sceglie quale da un menu. */
@Composable
fun HowToMenu(model: AppViewModel, vararg ids: String) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconAction(Icons.Info, stringResource(R.string.guides_how)) { open = true }
        AppMenu(open, { open = false }) {
            for (g in ids.mapNotNull(Guides::of)) DropdownMenuItem({ Text(stringResource(g.title), style = MaterialTheme.typography.bodyLarge) }, {
                open = false
                model.guides.show(g)
            }, leadingIcon = { Icon(g.icon, null, Modifier.size(22.dp)) })
        }
    }
}

/** La voce in evidenza in cima a Strumenti. */
@Composable
fun GuidesCard(model: AppViewModel) {
    val colors = MaterialTheme.colorScheme
    Surface({ model.guides.showList() }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = colors.secondaryContainer) {
        Row(Modifier.heightIn(min = 64.dp).padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(Icons.Play, null, Modifier.size(30.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.guides_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.guides_tools_detail), style = MaterialTheme.typography.bodyMedium)
            }
            Icon(Icons.Right, null, Modifier.size(22.dp))
        }
    }
}

/** Le guide sopra tutto il resto: l'elenco per argomento con la ricerca, o una guida. */
@Composable
fun GuidesScreen(model: AppViewModel) {
    val state = model.guides
    if (!state.open) return
    // dalla fotocamera e dal taglio di un video si apre sopra il nero
    LightSystemIcons(false)
    BackHandler { state.back() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        val guide = state.guide
        if (guide == null) GuideList(state)
        else GuidePlayer(model, guide)
    }
}

@Composable
private fun GuideList(state: GuidesState) {
    var query by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        FilesTop(stringResource(R.string.guides_title), state::back)
        val context = LocalContext.current
        val words = SettingsSearch.words(query)
        val shown = Guides.all.filter { g ->
            val text = SettingsSearch.fold(listOf(g.title, g.detail, g.topic.label).joinToString("\n") { context.getString(it) }).text
            words.all { it in text }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(horizontal = 16.dp).padding(bottom = 24.dp), Arrangement.spacedBy(8.dp)) {
            SearchField(query, { query = it }, stringResource(R.string.guides_search))
            if (shown.isEmpty()) Text(stringResource(R.string.guides_none, query.trim()), Modifier.padding(8.dp), MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyLarge)
            for (topic in GuideTopic.entries) {
                val mine = shown.filter { it.topic == topic }
                if (mine.isEmpty()) continue
                Text(stringResource(topic.label), Modifier.padding(start = 4.dp, top = 12.dp).semantics { heading() }, MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.titleSmall)
                for (g in mine) GuideRow(g) { state.show(g, fromTool = false) }
            }
        }
    }
}

@Composable
private fun GuideRow(g: Guide, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = colors.surfaceContainerLow) {
        Row(Modifier.heightIn(min = 60.dp).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(13.dp)) {
            Box(Modifier.size(42.dp).background(colors.primaryContainer, RoundedCornerShape(12.dp)), Alignment.Center) {
                Icon(g.icon, null, Modifier.size(24.dp), colors.onPrimaryContainer)
            }
            Column(Modifier.weight(1f)) {
                Text(stringResource(g.title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(stringResource(g.detail), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
            Icon(Icons.Right, null, Modifier.size(22.dp), colors.onSurfaceVariant)
        }
    }
}

/** Una guida: il telefono animato, e da parte la frase del passo e i comandi. Di traverso e sul tablet stanno uno accanto all'altro. */
@Composable
private fun GuidePlayer(model: AppViewModel, guide: Guide) {
    val state = model.guides
    val context = LocalContext.current
    if (remember { WebEngine.tooOld(context) }) return Column(Modifier.fillMaxSize()) {
        FilesTop(stringResource(guide.title), state::back)
        OldWebView()
    }
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val lang = stringResource(R.string.language_tag)
    var renewals by remember { mutableIntStateOf(0) }
    val page = remember(guide.id, lang, renewals) {
        state.page("${guide.id}/$lang") { GuidePage(context.applicationContext, guide.id, lang, dark, !ValueAnimator.areAnimatorsEnabled()) }
    }
    LaunchedEffect(page.gone) { if (page.gone) renewals++ }
    LaunchedEffect(dark) { page.paint(dark) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, page) {
        val watch = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_PAUSE) page.visible(false)
            if (e == Lifecycle.Event.ON_RESUME) page.visible(true)
        }
        owner.lifecycle.addObserver(watch)
        onDispose { owner.lifecycle.removeObserver(watch) }
    }
    val step = page.step
    Column(Modifier.fillMaxSize()) {
        FilesTop(stringResource(guide.title), state::back)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))) {
            val wide = maxWidth > maxHeight || maxWidth >= 600.dp
            val height = maxHeight
            val phone = @Composable { m: Modifier -> Phone(page, step, m) }
            val slide = remember(page) { Animatable(0f) }
            val panel = @Composable { m: Modifier -> Panel(model, guide, page, step, slide, Modifier.swipeSteps(page, step, slide).then(m)) }
            if (wide) Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                phone(Modifier.weight(1f).fillMaxHeight())
                panel(Modifier.weight(1f).heightIn(max = height).verticalScroll(rememberScrollState()))
            } else Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                phone(Modifier.weight(1f).fillMaxWidth().padding(top = 4.dp))
                // la frase non si taglia mai: con caratteri grandi questa parte scorre, e il telefono si fa più piccolo
                panel(Modifier.fillMaxWidth().heightIn(max = height * 0.6f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp))
            }
        }
    }
}

@Composable
private fun Phone(page: GuidePage, step: GuideStep?, modifier: Modifier) {
    val description = step?.let { stringResource(R.string.guides_phone, it.say) }.orEmpty()
    Box(modifier.clearAndSetSemantics {
        contentDescription = description
        role = Role.Image
    }) {
        // la prima pagina può farsi aspettare: la rotella sta dietro, e il telefono la copre appena c'è
        if (step == null) Loading()
        AndroidView({ context -> FrameLayout(context).also(page::attach) }, Modifier.fillMaxSize(), onRelease = { page.detach(it) })
    }
}

/**
 * Col dito di lato si va al passo successivo (verso sinistra) o al precedente, con la frase che segue il dito. Sul telefono finto lo
 * stesso gesto lo riconosce la pagina (assets/guides/app.js).
 */
@Composable
private fun Modifier.swipeSteps(page: GuidePage, step: GuideStep?, slide: Animatable<Float, AnimationVector1D>): Modifier {
    val scope = rememberCoroutineScope()
    val (far, fast) = with(LocalDensity.current) { 48.dp.toPx() to 400.dp.toPx() }
    return draggable(rememberDraggableState { by -> scope.launch { slide.snapTo(slide.value + by) } }, Orientation.Horizontal, enabled = step != null, onDragStopped = { speed ->
        val moved = slide.value
        val way = when {
            // un colpo veloce vale anche se corto, ma non se torna indietro
            abs(speed) > fast && speed * moved > 0 -> speed
            abs(moved) > far -> moved
            else -> 0f
        }
        val command = if (step == null) null else if (way < 0 && step.n < step.total) "next" else if (way > 0 && step.n > 0) "prev" else null
        if (command != null) {
            // la frase vecchia esce dalla parte del dito, la nuova entra dall'altra
            val out = if (way < 0) -4 * far else 4 * far
            slide.animateTo(out, tween(110))
            page.command(command)
            slide.snapTo(-out)
        }
        slide.animateTo(0f, tween(180))
    })
}

@Composable
private fun Panel(model: AppViewModel, guide: Guide, page: GuidePage, step: GuideStep?, slide: Animatable<Float, AnimationVector1D>, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (step == null) return@Column
        val main = when {
            step.mine -> stringResource(R.string.guides_your_turn)
            else -> step.say
        }
        val hint = when {
            step.mine -> stringResource(R.string.guides_resume_hint)
            step.done -> stringResource(R.string.guides_try_hint)
            step.still && step.n == 0 -> stringResource(R.string.guides_still_hint)
            else -> null
        }
        if (!step.done) Text(stringResource(R.string.guides_step, step.n + 1, step.total), color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
        val following = Modifier.graphicsLayer {
            translationX = slide.value
            alpha = (1 - abs(slide.value) / 160.dp.toPx()).coerceIn(0f, 1f)
        }
        Column(following.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(main, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            if (hint != null) Text(hint, Modifier.padding(top = 4.dp), colors.onSurfaceVariant, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
        }
        Row(Modifier.clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            for (i in 0 until step.total) {
                val on = i <= step.n
                Box(Modifier.height(7.dp).width(if (i == step.n) 22.dp else 7.dp).background(if (on) colors.primary else colors.outlineVariant, CircleShape))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            IconAction(Icons.PreviousPage, stringResource(R.string.guides_previous), enabled = step.n > 0) { page.command("prev") }
            val big = when {
                step.done -> Icons.Restore to R.string.guides_replay
                step.still -> Icons.NextPage to R.string.guides_next
                step.mine || step.paused -> Icons.Play to R.string.guides_resume
                else -> Icons.Pause to R.string.guides_pause
            }
            FilledIconButton({ page.command("play") }, Modifier.size(56.dp)) { Icon(big.first, stringResource(big.second), Modifier.size(26.dp)) }
            if (!step.still) IconAction(Icons.NextPage, stringResource(R.string.guides_next), enabled = step.n < step.total) { page.command("next") }
            else Spacer(Modifier.size(48.dp))
        }
        val tryIt = guide.tryIt
        if (step.done && tryIt != null) Button({ tryNow(model, tryIt) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.guides_try_now)) }
    }
}

/** «Provalo adesso»: chiude le guide (e le impostazioni) e apre lo strumento vero. Aperta da uno strumento, si torna lì. */
private fun tryNow(model: AppViewModel, tryIt: TryIt) {
    val state = model.guides
    val back = state.direct
    state.close()
    if (back) return
    model.settingsOpen = false
    when (tryIt) {
        is TryIt.Go -> model.widgets.section = tryIt.section
        is TryIt.Open -> {
            state.pending = tryIt.tool
            model.widgets.section = Section.TOOLS
        }
    }
}

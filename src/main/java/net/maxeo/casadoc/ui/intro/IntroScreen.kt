package net.maxeo.casadoc.ui.intro

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.Section
import net.maxeo.casadoc.ui.IconTile
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LanguageButton
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.ui.Panel
import net.maxeo.casadoc.ui.SheetRow
import net.maxeo.casadoc.ui.apps.AppsViewModel
import net.maxeo.casadoc.ui.icon

private enum class IntroPage(@StringRes val title: Int) {
    ABOUT(R.string.intro_about_title), SECTIONS(R.string.intro_sections_title), CASADOC(R.string.intro_casadoc_title), PERMISSIONS(R.string.intro_permissions_title),
    SAMPLES(R.string.samples_intro_title)
}

/** Che cos'è l'app, che permessi le servono e i file di esempio, in cinque pagine da sfogliare. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun IntroScreen(model: AppViewModel, apps: AppsViewModel, mode: IntroMode) {
    val pages = IntroPage.entries
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    fun go(page: Int) = scope.launch { pager.animateScrollToPage(page.coerceIn(0, pages.lastIndex)) }
    val page = pager.currentPage
    // al primo avvio, dalla prima pagina, indietro lo fa Android: si esce, e la prossima volta la presentazione c'è ancora
    BackHandler(page > 0 || mode == IntroMode.AGAIN) { if (page > 0) go(page - 1) else model.closeIntro() }
    LightSystemIcons(false)

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), horizontalAlignment = Alignment.CenterHorizontally) {
            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { i ->
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 20.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                    Column(Modifier.widthIn(max = 560.dp).fillMaxWidth(), Arrangement.spacedBy(if (pages[i] == IntroPage.PERMISSIONS) 10.dp else 16.dp), Alignment.CenterHorizontally) {
                        when (pages[i]) {
                            IntroPage.ABOUT -> {
                                LanguageButton()
                                About()
                                Panel(Modifier.fillMaxWidth()) { SheetRow(Icons.Restore, stringResource(R.string.backup_have_one), stringResource(R.string.backup_have_one_detail)) { model.backups.show() } }
                            }
                            IntroPage.SECTIONS -> Sections()
                            IntroPage.CASADOC -> Casadoc()
                            IntroPage.PERMISSIONS -> {
                                Title(IntroPage.PERMISSIONS, R.string.intro_permissions_text)
                                IntroPermissions(model, apps)
                            }
                            IntroPage.SAMPLES -> {
                                Title(IntroPage.SAMPLES, R.string.samples_intro_text)
                                IntroSamples(model)
                            }
                        }
                    }
                }
            }
            Dots(page, stringResource(R.string.intro_page, page + 1, pages.size, stringResource(pages[page].title)))
            // coi caratteri grandi, se non ci stanno, i pulsanti vanno uno sotto l'altro
            FlowRow(Modifier.widthIn(max = 608.dp).fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp), Arrangement.SpaceBetween) {
                if (page < pages.lastIndex) {
                    // «Salta» porta ai permessi, che contano; da lì agli esempi
                    TextButton({ go(if (page < IntroPage.PERMISSIONS.ordinal) IntroPage.PERMISSIONS.ordinal else pages.lastIndex) }, Modifier.heightIn(min = 52.dp)) { Text(stringResource(R.string.intro_skip), style = MaterialTheme.typography.titleMedium) }
                    Button({ go(page + 1) }, Modifier.heightIn(min = 52.dp)) { Text(stringResource(R.string.intro_next), style = MaterialTheme.typography.titleMedium) }
                } else if (pages[page] == IntroPage.SAMPLES && model.samplesUndecided) SampleChoices(model, mode)
                else Button(model::finishIntro, Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                    Text(stringResource(if (mode == IntroMode.FIRST) R.string.intro_start else R.string.common_close), style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

/** I puntini; [label] dice la pagina a chi non li vede, e si legge da solo quando cambia. */
@Composable
private fun Dots(page: Int, label: String) = Row(Modifier.padding(vertical = 10.dp).semantics {
    contentDescription = label
    liveRegion = LiveRegionMode.Polite
}, Arrangement.spacedBy(8.dp)) {
    for (p in IntroPage.entries) Box(Modifier.height(8.dp).width(if (p.ordinal == page) 24.dp else 8.dp)
        .background(if (p.ordinal == page) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape))
}

@Composable
private fun Title(page: IntroPage, @StringRes text: Int) {
    Text(stringResource(page.title), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
    Text(stringResource(text), Modifier.padding(bottom = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
}

@Composable
private fun About() {
    // di traverso il disegno manderebbe il testo fuori dallo schermo
    if (LocalConfiguration.current.screenHeightDp >= 480) Image(painterResource(R.drawable.empty_library), null, Modifier.size(190.dp))
    Title(IntroPage.ABOUT, R.string.intro_about_text)
}

@Composable
private fun Sections() {
    Title(IntroPage.SECTIONS, R.string.intro_sections_text)
    for (s in Section.entries) Point(s.icon, stringResource(s.label), stringResource(when (s) {
        Section.DOCUMENTS -> R.string.intro_documents_detail
        Section.PHONE -> R.string.intro_phone_detail
        Section.APPS -> R.string.intro_apps_detail
        Section.TOOLS -> R.string.tools_intro
    }))
}

@Composable
private fun Casadoc() {
    Title(IntroPage.CASADOC, R.string.intro_casadoc_text)
    Point(Icons.Notes, stringResource(R.string.library_kind_notes), stringResource(R.string.intro_notes_detail))
    Point(Icons.Todo, stringResource(R.string.intro_todos), stringResource(R.string.intro_todos_detail))
    Point(Icons.Photo, stringResource(R.string.intro_photos), stringResource(R.string.intro_photos_detail))
    Point(Icons.Mic, stringResource(R.string.common_recordings), stringResource(R.string.intro_recordings_detail))
    Point(Icons.Wave, stringResource(R.string.intro_listening), stringResource(R.string.intro_listening_detail))
}

@Composable
private fun Point(icon: ImageVector, title: String, text: String) = Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { }, Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
    IconTile(icon, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer, 48.dp)
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

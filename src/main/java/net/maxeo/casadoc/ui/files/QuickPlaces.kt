package net.maxeo.casadoc.ui.files

import android.os.Environment
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.cloud.SavedRemote
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.cloud.iconOf
import java.io.File

/**
 * Gli accessi rapidi dove mettere qualcosa, nel selettore e incollando in «Telefono»: Download, le memorie, i preferiti e i collegamenti,
 * ognuno con la sua icona. Senza l'accesso ai file restano Download, in cui si scrive con MediaStore, e i collegamenti. Bloccante.
 */
fun savePlaces(granted: Boolean, volumes: List<Volume>, primary: File, favorites: List<String>, remotes: List<SavedRemote>): List<QuickPlace> {
    val downloads = File(primary, Environment.DIRECTORY_DOWNLOADS)
    val phone = if (!granted) listOf(QuickPlace(Place.Downloads, UiText(R.string.files_downloads), Icons.Save))
    else listOfNotNull(if (downloads.isDirectory) QuickPlace(Place.Folder(downloads), UiText(R.string.files_downloads), Icons.Save) else null) +
        volumes.map { QuickPlace(Place.Folder(it.root), it.name, if (it.removable) Icons.Card else Icons.Phone) } +
        favorites.map(::File).filter { it.isDirectory }.map { QuickPlace(Place.Folder(it), UiText.plain(it.name), Icons.Star) }
    // uno a cui va ridata la password si sistema dalla sua pagina
    val cloud = remotes.filter { !it.locked }.map { QuickPlace(Place.Remote(it.account.id, listOf(Step("", it.account.name))), UiText.plain(it.account.name), iconOf(it.account.kind)) }
    return (phone + cloud).distinctBy { it.place }
}

/** La fila degli accessi rapidi, con evidenziato quello in cui ci si trova. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun QuickPlaces(places: List<QuickPlace>, place: Place, onOpen: (Place) -> Unit) {
    val current = PickTrail.current(places.map { it.place }, place)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp)) {
        for (q in places) {
            val on = q.place == current
            val view = remember { BringIntoViewRequester() }
            if (on) LaunchedEffect(Unit) { view.bringIntoView() }
            FilterChip(on, { onOpen(q.place) }, { Text(q.label.toString(), Modifier.widthIn(max = 200.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                Modifier.bringIntoViewRequester(view), leadingIcon = { Icon(q.icon, null, Modifier.size(18.dp)) })
        }
    }
}

/** Mentre si incolla in «Telefono», sopra l'elenco: gli accessi rapidi del selettore, così un collegamento è a un tocco. */
@Composable
fun PastePlaces(files: FilesViewModel) {
    if (files.clipboard == null || files.selected.isNotEmpty() || files.pastePlaces.isEmpty()) return
    Box(Modifier.padding(vertical = 4.dp)) { QuickPlaces(files.pastePlaces, files.place, files::go) }
}

/**
 * [template] con dentro [name], in [maxLines] righe: se non ci sta si accorcia il nome nel mezzo, così si vedono l'inizio, la fine e le
 * virgolette di chiusura. TalkBack legge tutto.
 */
@Composable
fun FittedName(name: String, template: (String) -> String, style: TextStyle, modifier: Modifier = Modifier, maxLines: Int = 2) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val width = constraints.maxWidth
        val text = remember(name, width, style, template(name)) {
            fun fits(n: String) = !measurer.measure(template(n), style, maxLines = maxLines, constraints = Constraints(maxWidth = width)).hasVisualOverflow
            if (fits(name)) template(name)
            else {
                // quanti caratteri del nome restano
                var low = 1
                var high = name.length - 1
                while (low < high) {
                    val middle = (low + high + 1) / 2
                    if (fits(cut(name, middle))) low = middle else high = middle - 1
                }
                template(cut(name, low))
            }
        }
        Text(text, Modifier.semantics { contentDescription = template(name) }, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}

internal fun cut(name: String, keep: Int) = name.take((keep + 1) / 2) + "…" + name.takeLast(keep / 2)

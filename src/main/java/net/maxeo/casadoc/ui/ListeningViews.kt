package net.maxeo.casadoc.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R

// Un testo che segue l'ascolto: il dialogo di una visita, o un documento letto ad alta voce.

/**
 * L'elenco dei pezzi, uno per voce: finché si ascolta tiene in vista [current], e chi scorre a mano smette di seguire finché non
 * lo richiede. [inside] è quanto si è scesi dentro il pezzo, in pixel, se è più alto dello schermo. Un [match] nuovo, trovato
 * cercando, vale come scorrere. [items] riceve come ricominciare a seguire.
 */
@Composable
fun FollowingList(list: LazyListState, current: Int, playing: Boolean, listenable: Boolean, match: Any? = null, inside: Int = 0, items: LazyListScope.(follow: () -> Unit) -> Unit) {
    var following by rememberSaveable { mutableStateOf(true) }
    val dragged by list.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(dragged) { if (dragged && listenable) following = false }
    LaunchedEffect(match) { if (match != null) following = false }
    LaunchedEffect(current, following, playing, inside) {
        if (following && playing && current >= 0) list.animateScrollToItem(current, inside - list.layoutInfo.viewportSize.height / 4)
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(12.dp, 4.dp, 12.dp, 84.dp), verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            items { following = true }
        }
        BackToPlace(!following && playing, Modifier.align(Alignment.BottomCenter)) { following = true }
    }
}

/** «Torna al punto»: compare se quello che si legge è fuori dallo schermo. */
@Composable
fun BackToPlace(visible: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) = AnimatedVisibility(visible, modifier.padding(14.dp)) {
    ExtendedFloatingActionButton(onClick, shape = CircleShape, containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
        Icon(Icons.Wave, null, Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        // dove il testo si seleziona, il pulsante no
        DisableSelection { Text(stringResource(R.string.audio_back_to_place), style = MaterialTheme.typography.titleMedium) }
    }
}

/** Un pezzo, segnato se è quello che si sente; toccandolo si ascolta da lì. */
@Composable
fun ListeningRow(color: Color, current: Boolean, listenable: Boolean, onListen: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val back = if (current) color.copy(alpha = 0.13f) else Color.Transparent
    val click = if (listenable) Modifier.clickable(onClickLabel = stringResource(R.string.audio_listen_from_here), role = Role.Button, onClick = onListen) else Modifier
    Row(Modifier.widthIn(max = 760.dp).fillMaxWidth().clip(MaterialTheme.shapes.medium).background(back).then(click).semantics(mergeDescendants = true) { selected = current }.height(IntrinsicSize.Min)) {
        Box(Modifier.padding(vertical = 10.dp).width(4.dp).fillMaxHeight().background(if (current) color else color.copy(alpha = 0.35f), CircleShape))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 10.dp), Arrangement.spacedBy(3.dp), content = content)
    }
}

/** Il riquadro in basso con i comandi; [below] sta fra quelli e il bordo dello schermo. */
@Composable
fun PlayerPanel(low: Boolean, modifier: Modifier = Modifier, flat: Boolean = false, below: @Composable () -> Unit = {}, content: @Composable () -> Unit) =
    Surface(Modifier.fillMaxWidth(), if (flat) RectangleShape else RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp), MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 8.dp) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.widthIn(max = 900.dp).then(modifier).padding(horizontal = 18.dp, vertical = if (low) 4.dp else 8.dp)) { content() }
            below()
        }
    }

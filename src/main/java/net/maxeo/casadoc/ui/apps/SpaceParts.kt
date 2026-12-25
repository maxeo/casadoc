package net.maxeo.casadoc.ui.apps

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.apps.AppSpace

/** Una parte dello spazio delle app; toccandola le app si ordinano secondo [sort]. */
class SpacePart(val label: String, val size: Long, val color: Color, val sort: AppSort)

/** App, dati e cache, sempre in quest'ordine e con gli stessi colori: tre toni di quello delle applicazioni in «Pulizia». */
@Composable
fun spaceParts(s: AppSpace): List<SpacePart> {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return listOf(
        SpacePart(stringResource(R.string.apps_code), s.code, Color(if (dark) 0xFFC9BEFC else 0xFF4A2FC0), AppSort.CODE),
        SpacePart(stringResource(R.string.apps_own_data), s.data, Color(if (dark) 0xFF8F7BEA else 0xFF8C74EE), AppSort.DATA),
        SpacePart(stringResource(R.string.apps_cache), s.cache, Color(if (dark) 0xFF5B48A6 else 0xFFC3B5F8), AppSort.CACHE),
    )
}

/** Le parti una accanto all'altra; con [whole] più grande della loro somma la barra non arriva in fondo. Le quantità le dice il testo vicino. */
@Composable
fun SpaceBar(parts: List<Pair<Long, Color>>, height: Dp, modifier: Modifier = Modifier, whole: Long = parts.sumOf { it.first }) {
    if (whole <= 0) return
    Row(modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(height / 3)).clearAndSetSemantics { }, Arrangement.spacedBy(2.dp)) {
        // sotto l'uno per cento una parte non si vedrebbe
        for ((size, color) in parts) if (size * 100 >= whole) Spacer(Modifier.weight(size.toFloat()).fillMaxHeight().background(color))
        val rest = whole - parts.sumOf { it.first }
        if (rest * 100 >= whole) Spacer(Modifier.weight(rest.toFloat()))
    }
}

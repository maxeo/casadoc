package net.maxeo.casadoc.ui.studio

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.video.Fades
import net.maxeo.casadoc.studio.VideoCommands.FADE_IN
import net.maxeo.casadoc.studio.VideoCommands.FADE_OUT
import net.maxeo.casadoc.studio.VideoCommands

/** Come comincia e come finisce il video: dal nero e nel nero, immagine e audio. */
@Composable
internal fun EndsSheet(s: EditorSession) {
    Title(stringResource(R.string.video_ends))
    val detail = stringResource(R.string.video_ends_detail)
    FadeRows(stringResource(R.string.video_fade_from_black), detail, s.project.fadeIn) { s.run(VideoCommands.ends(FADE_IN of it)) }
    FadeRows(stringResource(R.string.video_fade_to_black), detail, s.project.fadeOut) { s.run(VideoCommands.ends(FADE_OUT of it)) }
}

/** Una dissolvenza: l'interruttore e, da accesa, quanto dura; [length] 0 è spenta. */
@Composable
internal fun FadeRows(title: String, detail: String?, length: Long, change: (Long) -> Unit) {
    Switch(title, detail, length > 0) { change(if (it) Fades.DEFAULT else 0) }
    if (length <= 0) return
    Text(stringResource(R.string.studio_duration), Modifier.padding(start = 24.dp, top = 4.dp), style = MaterialTheme.typography.titleSmall)
    Segments(Fades.LENGTHS.map { stringResource(R.string.studio_seconds, Formats.decimal(it / 1_000_000.0)) }, Fades.LENGTHS.indexOf(length)) { change(Fades.LENGTHS[it]) }
}

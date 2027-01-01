package net.maxeo.casadoc.ui.studio

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.video.VideoShape
import net.maxeo.casadoc.studio.VideoCommands.SHAPE
import net.maxeo.casadoc.studio.VideoCommands.ON
import net.maxeo.casadoc.studio.VideoCommands

private val VideoShape.label get() = when (this) {
    VideoShape.VERTICAL, VideoShape.PORTRAIT -> R.string.studio_shape_vertical
    VideoShape.SQUARE -> R.string.studio_shape_square
    VideoShape.HORIZONTAL -> R.string.studio_shape_horizontal
}

/** Il formato di tutto il video, e che cosa fare di chi ha una forma diversa: starci intero o riempirlo. */
@Composable
internal fun ShapeSheet(s: EditorSession) {
    Title(stringResource(R.string.studio_shape))
    Column(Modifier.selectableGroup()) {
        Radio(stringResource(R.string.studio_shape_first), s.project.shape == null) { if (s.project.shape != null) s.run(VideoCommands.shape()) }
        // le proporzioni sono uguali in tutte le lingue
        for (shape in VideoShape.entries) Radio("${stringResource(shape.label)} · ${shape.w}:${shape.h}", s.project.shape == shape) {
            if (s.project.shape != shape) s.run(VideoCommands.shape(SHAPE of shape))
        }
    }
    Segments(listOf(stringResource(R.string.studio_shape_fit), stringResource(R.string.studio_shape_fill)), if (s.project.fill) 1 else 0) {
        if ((it == 1) != s.project.fill) s.run(VideoCommands.fill(ON of (it == 1)))
    }
}

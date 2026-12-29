package net.maxeo.casadoc.ui.studio

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.SheetRow
import net.maxeo.casadoc.video.Pose
import net.maxeo.casadoc.video.poseOf
import net.maxeo.casadoc.video.posed

/** «Modifica»: quello che si fa al pezzo scelto, di A o di un'altra traccia, una riga per funzione. Ogni tocco è un passo da annullare. */
@Composable
internal fun ClipSheet(id: String, s: EditorSession) {
    val pose = s.project.poseOf(id) ?: return
    Title(stringResource(R.string.studio_edit))
    SheetRow(Icons.Rotate, stringResource(R.string.studio_rotate), pose.turn.takeIf { it != 0 }?.let { "$it°" }) { s.step(s.project.posed(id, Pose::turned)) }
    Switch(stringResource(R.string.studio_mirror), null, pose.mirror) { s.step(s.project.posed(id, Pose::mirrored)) }
}

package net.maxeo.casadoc.ui.studio

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.ui.pairTouches
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.PairGeometry
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairTarget
import net.maxeo.casadoc.ui.PairDivider
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.drag
import net.maxeo.casadoc.video.flipViews
import net.maxeo.casadoc.video.lookAt
import net.maxeo.casadoc.video.shiftLook
import net.maxeo.casadoc.video.target
import kotlin.math.roundToInt

internal class PairAdjustment(private val session: EditorSession, private val index: Int) {
    private var before: VideoProject? = null
    private var from: PairLook? = null

    val current get(): PairLook? {
        val project = session.project
        val second = project.clips.getOrNull(index)?.second ?: return null
        return second.lookAt(Edits.fileTime(project, index, session.position))
    }

    fun apply(to: PairLook, live: Boolean = false) {
        val start = from ?: current ?: return
        val project = before ?: session.project
        val next = Edits.second(project, index) { it.shiftLook(start, to) }
        if (live) {
            before = project
            from = start
            session.live(next)
        } else {
            finish()
            session.step(next)
        }
    }

    fun flip() {
        finish()
        session.step(Edits.second(session.project, index) { it.flipViews() })
    }

    fun finish(commit: Boolean = true) {
        val project = before ?: return
        if (!commit) session.live(project)
        before = null
        from = null
        session.settle()
    }
}

@Composable
internal fun PairPreviewTouches(s: EditorSession, index: Int, sources: Sources, aspect: Float) {
    val clip = s.project.clips.getOrNull(index) ?: return
    val other = clip.second ?: return
    val adjust = remember(s, clip.id, index) { PairAdjustment(s, index) }
    val look = adjust.current ?: return
    var active by remember(adjust) { mutableStateOf<PairTarget?>(null) }
    var held by remember(adjust) { mutableStateOf(false) }
    var draft by remember(adjust) { mutableStateOf<PairLook?>(null) }
    val geometry = remember(aspect) { PairGeometry(aspect) }
    val aspects by produceState(listOf(aspect, aspect), clip.file, other.file, aspect) {
        value = withContext(Dispatchers.IO) {
            listOf(sources.aspect(clip.file) ?: aspect, sources.aspect(other.file) ?: aspect)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().pairTouches(
        hit = { point, reach -> geometry.target(look, point, reach) },
        tap = { target, _ -> if (target == PairTarget.Inset) adjust.flip() },
        press = { held = it == PairTarget.Line },
        drag = { target, step ->
            val start = draft ?: look
            val next = geometry.drag(start, target, aspects::get, step)
            if (next != start) {
                active = target
                draft = next
                adjust.apply(next, live = true)
            }
        },
        finish = { commit ->
            draft?.takeIf { commit }?.let { adjust.apply(geometry.settled(it), live = true) }
            active = null
            draft = null
            adjust.finish(commit)
        },
    )) {
        val target = active
        val rect = when (target) {
            PairTarget.Inset -> geometry.inset(look)
            is PairTarget.Shot -> geometry.slot(look, target.index)
            PairTarget.Line, null -> null
        }
        if (look.layout == PairLayout.HALVES) PairDivider(geometry, look, held)
        if (rect != null) {
            val rounding = if (target == PairTarget.Inset) (geometry.radius(look) * 50).roundToInt() else 0
            Box(Modifier.absoluteOffset(maxWidth * rect.left, maxHeight * rect.top).size(maxWidth * rect.width, maxHeight * rect.height)
                .border(1.dp, Color.White.copy(alpha = .8f), RoundedCornerShape(rounding)))
        }
    }
}

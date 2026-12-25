package net.maxeo.casadoc.ui.files

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.os.storage.StorageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.apps.AppCache
import net.maxeo.casadoc.apps.AppSpace
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.Panel
import net.maxeo.casadoc.ui.apps.AppSort
import net.maxeo.casadoc.ui.apps.AppsViewModel
import net.maxeo.casadoc.ui.apps.SpaceBar
import net.maxeo.casadoc.ui.apps.spaceParts
import net.maxeo.casadoc.ui.sizeText

/** La schermata di Android che svuota la cache di tutte le app; la conferma e l'attesa sono sue. C'è da Android 11. */
@SuppressLint("InlinedApi")
private val clearIntent = Intent(StorageManager.ACTION_CLEAR_APP_CACHE)

/** La cache di tutte le app. Android ne svuota in una volta sola solo la parte nella memoria condivisa: quanta è si dice prima, e dopo si riconta. */
@Composable
fun CacheCard(apps: AppsViewModel, onApps: (AppSort) -> Unit) = Panel(Modifier.fillMaxWidth()) {
    val context = LocalContext.current
    var available by remember { mutableStateOf(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && clearIntent.resolveActivity(context.packageManager) != null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { apps.clearingAnswered(it.resultCode) }
    val now = remember(apps.all) { apps.all?.let { AppCache.of(it) } }
    val done = apps.cleared
    // da com'era (0) a com'è (1); con le animazioni del telefono spente si vede subito com'è
    val drained = remember(done) { Animatable(if (done == null || done.shown || !ValueAnimator.areAnimatorsEnabled()) 1f else 0f) }
    LaunchedEffect(done) {
        if (done?.after != null && !done.shown) {
            drained.animateTo(1f, tween(1400, easing = FastOutSlowInEasing))
            done.shown = true
        }
    }
    Column(Modifier.padding(vertical = 14.dp)) {
        fun between(from: Long, to: Long) = if (drained.value == 1f) to else from + ((to - from) * drained.value.toDouble()).toLong()
        val size = now?.let { between(done?.before?.size ?: it.size, it.size) }
        Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Text(stringResource(R.string.files_cache_title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            if (size != null) Text(sizeText(size), style = MaterialTheme.typography.titleLarge)
        }
        Text(stringResource(R.string.files_cache_text), Modifier.padding(horizontal = 16.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        if (now == null || size == null) {
            if (apps.seesUsage) Text(stringResource(R.string.files_cache_counting), Modifier.padding(start = 16.dp, top = 12.dp), style = MaterialTheme.typography.bodyMedium)
            else OutlinedButton(apps::askUsage, Modifier.align(Alignment.End).padding(end = 16.dp, top = 8.dp)) { Text(stringResource(R.string.files_cache_give_access)) }
            return@Column
        }
        if (!available) return@Column
        val shared = now.shared?.let { between(done?.before?.shared ?: it, it) }
        if (shared != null) {
            val rest = MaterialTheme.colorScheme.outline
            val color = spaceParts(AppSpace(0, 0, 0)).first { it.sort == AppSort.CACHE }.color
            // quella che se n'è andata lascia il posto vuoto
            val gone = ((done?.before?.size ?: 0) - size).coerceAtLeast(0)
            SpaceBar(listOf(shared to color, size - shared to rest, gone to MaterialTheme.colorScheme.surfaceContainerHigh), 12.dp, Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
            Share(stringResource(R.string.files_cache_all_at_once), shared, color)
            Share(stringResource(R.string.files_cache_one_by_one), size - shared, rest) { onApps(AppSort.CACHE) }
        }
        Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp).heightIn(min = 48.dp), Alignment.CenterStart) {
            when {
                done != null -> Outcome(if (done.after == null) null else between(0, done.before.freed(done.after)), drained.value == 1f, now.shared ?: 0)
                now.shared != null && now.shared < AppCache.WORTH -> Text(stringResource(R.string.files_cache_nothing), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                else -> Button({
                    if (runCatching { launcher.launch(clearIntent) }.isSuccess) apps.clearing() else available = false
                }, Modifier.align(Alignment.CenterEnd)) { Text(stringResource(R.string.files_cache_clear)) }
            }
        }
    }
}

@Composable
private fun Share(label: String, size: Long, color: Color, onOpen: (() -> Unit)? = null) =
    Row(Modifier.fillMaxWidth().then(onOpen?.let { Modifier.clickable(onClick = it) } ?: Modifier).heightIn(min = if (onOpen != null) 48.dp else 36.dp).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).background(color, CircleShape))
        Text(label, Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.bodyLarge)
        Text(sizeText(size), style = MaterialTheme.typography.bodyLarge)
        Box(Modifier.size(48.dp, 24.dp), Alignment.Center) { if (onOpen != null) Icon(Icons.Right, null, Modifier.size(18.dp), MaterialTheme.colorScheme.outline) }
    }

/** Quanto si è liberato davvero, null finché si riconta; [left] è quello che Android doveva svuotare e invece c'è ancora. */
@Composable
private fun Outcome(freed: Long?, ended: Boolean, left: Long) = Row(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    val some = freed != null && (freed >= AppCache.WORTH || !ended)
    Box(Modifier.size(32.dp), Alignment.Center) {
        if (freed == null) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
        else androidx.compose.animation.AnimatedVisibility(ended && some, enter = scaleIn(spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium))) {
            Box(Modifier.size(32.dp).background(MaterialTheme.colorScheme.primary, CircleShape), Alignment.Center) { Icon(Icons.Check, null, Modifier.size(20.dp), MaterialTheme.colorScheme.onPrimary) }
        }
    }
    Column {
        Text(when {
            freed == null -> stringResource(R.string.files_cache_checking)
            some -> stringResource(R.string.files_cache_freed, sizeText(freed))
            else -> stringResource(R.string.files_cache_none_freed)
        }, style = MaterialTheme.typography.titleMedium)
        if (ended && freed != null && left >= AppCache.WORTH) Text(stringResource(R.string.files_cache_left, sizeText(left)), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

package net.maxeo.casadoc.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.leavesTraces
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.retouch.LocalCovered

/** Foto e video a schermo intero, da scorrere; in alto titolo e azioni della voce che si guarda. */
@Composable
fun MediaViewer(items: List<ManifestItem>, kinds: Map<String, FileKind>, first: String, file: (ManifestItem) -> Content, actions: (ManifestItem) -> List<MenuAction>, say: (UiText) -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val pager = rememberPagerState(items.indexOfFirst { it.id == first }.coerceAtLeast(0)) { items.size }
    var bars by rememberSaveable { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf<ManifestItem?>(null) }
    // le foto aperte: solo quelle si stampano
    val shapes = remember { mutableStateMapOf<String, PhotoShape>() }
    val context = LocalContext.current

    LightSystemIcons()

    Box(Modifier.fillMaxSize().background(Color.Black).clickable(remember { MutableInteractionSource() }, null) { }) {
        HorizontalPager(pager, Modifier.fillMaxSize(), key = { items.getOrNull(it)?.id ?: it }, userScrollEnabled = !zoomed) { i ->
            val item = items.getOrNull(i) ?: return@HorizontalPager
            if (kinds[item.id] == FileKind.VIDEO) VideoPlayer(file(item), item.title, pager.settledPage == i && !LocalCovered.current, bars, { bars = it }, { zoomed = it }, actions(item).firstOrNull { it.icon == Icons.Open })
            else PhotoPage(file(item), item.title, pager.settledPage == i, bars, { zoomed = it }, actions(item).firstNotNullOfOrNull { it.turned }, { photo ->
                if (photo == null) shapes.remove(item.id) else shapes[item.id] = PhotoShape(photo.width, photo.height, photo.pages)
            }) { bars = !bars }
        }
        val item = items.getOrNull(pager.currentPage)
        if (bars && item != null) Row(
            Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).windowInsetsPadding(topInsets()).padding(4.dp),
            Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
        ) {
            IconAction(Icons.Back, stringResource(R.string.common_back), tint = Color.White, onClick = onClose)
            Text(item.title, Modifier.weight(1f), Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (items.size > 1) Text(stringResource(R.string.common_position, pager.currentPage + 1, items.size), color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelLarge)
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides Color.White) {
                val read = if (kinds[item.id] == FileKind.PHOTO && file(item).leavesTraces) listOf(MenuAction(Icons.Letter, stringResource(R.string.common_recognize_text)) { reading = item }) else emptyList()
                val print = shapes[item.id]?.let { shape ->
                    file(item).takeIf { it.leavesTraces }?.file?.let { f -> listOf(MenuAction(Icons.Print, stringResource(R.string.common_print)) { if (!printPhoto(context, f, item.title, shape)) say(UiText(R.string.common_cannot_print)) }) }
                }.orEmpty()
                val (share, others) = actions(item).partition { it.icon == Icons.Share }
                share.forEach { IconAction(it.icon, it.label, onClick = it.run) }
                OverflowMenu(stringResource(R.string.common_more), read + print + others)
            }
        }
    }
    reading?.let { file(it).file?.let { photo -> PhotoTextSheet(photo, it.title) { reading = null } } }
}

/** Sopra il nero le icone di sistema vanno chiare ([light] falso: di nuovo quelle del tema, sopra una schermata normale). */
@Composable
fun LightSystemIcons(light: Boolean = true, navigation: Boolean = light) {
    val view = LocalView.current
    val dark = isSystemInDarkTheme()
    DisposableEffect(light, navigation) {
        val window = (view.context as? Activity)?.window ?: return@DisposableEffect onDispose { }
        val control = WindowCompat.getInsetsController(window, view)
        val before = control.isAppearanceLightStatusBars
        control.isAppearanceLightStatusBars = !light && !dark
        control.isAppearanceLightNavigationBars = !navigation && !dark
        onDispose {
            control.isAppearanceLightStatusBars = before
            control.isAppearanceLightNavigationBars = before
        }
    }
}

@Composable
fun topInsets() = androidx.compose.foundation.layout.WindowInsets.safeDrawing.let {
    with(androidx.compose.ui.platform.LocalDensity.current) {
        WindowInsets(it.getLeft(this, androidx.compose.ui.platform.LocalLayoutDirection.current), it.getTop(this), it.getRight(this, androidx.compose.ui.platform.LocalLayoutDirection.current), 0)
    }
}

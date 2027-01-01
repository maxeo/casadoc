package net.maxeo.casadoc.ui.window

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import net.maxeo.casadoc.web.screen.ScreenClipboard
import kotlin.math.roundToInt

/**
 * Le finestre dell'app sullo schermo mandato a un browser. Lì una Dialog di Android non si apre, perché vuole il segno di un'attività che non c'è; un
 * Popup sì, perché è una finestra figlia. Per questo finestre e fogli dal basso passano tutti da questo file, con gli stessi nomi di Material: sul
 * telefono sono quelli di Material, con gli stessi valori.
 */
internal class FlatWindows(private val clipboard: ScreenClipboard) {
    /** Quanto copre la tastiera di chi guarda, in punti dal basso. */
    var keyboard by mutableIntStateOf(0)

    /** Ogni finestra di Compose rimette gli appunti del telefono: dentro ognuna si rimettono questi. */
    @Suppress("DEPRECATION")
    @Composable
    fun Clipboards(content: @Composable () -> Unit) = CompositionLocalProvider(LocalClipboard provides clipboard, LocalClipboardManager provides clipboard, content = content)
}

/** Null sul telefono. */
internal val LocalFlatWindows = staticCompositionLocalOf<FlatWindows?> { null }

@Composable
private fun FlatWindows.Flat(dismiss: () -> Unit, properties: DialogProperties, align: Alignment, content: @Composable () -> Unit) =
    Popup(properties = PopupProperties(focusable = true, dismissOnBackPress = properties.dismissOnBackPress, dismissOnClickOutside = false, clippingEnabled = false), onDismissRequest = dismiss) {
        Clipboards {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f)).pointerInput(dismiss) { detectTapGestures { if (properties.dismissOnClickOutside) dismiss() } }
                .padding(bottom = with(LocalDensity.current) { keyboard.toDp() }), align) {
                // un tocco dentro non è un tocco fuori
                Box(Modifier.pointerInput(Unit) { detectTapGestures { } }) { content() }
            }
        }
    }

@Composable
fun Dialog(onDismissRequest: () -> Unit, properties: DialogProperties = DialogProperties(), content: @Composable () -> Unit) {
    val flat = LocalFlatWindows.current ?: return androidx.compose.ui.window.Dialog(onDismissRequest, properties, content)
    flat.Flat(onDismissRequest, properties, Alignment.Center, content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BasicAlertDialog(onDismissRequest: () -> Unit, modifier: Modifier = Modifier, properties: DialogProperties = DialogProperties(), content: @Composable () -> Unit) {
    val flat = LocalFlatWindows.current ?: return androidx.compose.material3.BasicAlertDialog(onDismissRequest, modifier, properties, content)
    flat.Flat(onDismissRequest, properties, Alignment.Center) { Box(modifier.padding(24.dp).widthIn(280.dp, 560.dp)) { content() } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AlertDialog(
    onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier = Modifier, dismissButton: @Composable (() -> Unit)? = null, icon: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null, text: @Composable (() -> Unit)? = null, properties: DialogProperties = DialogProperties(),
) {
    val flat = LocalFlatWindows.current ?: return androidx.compose.material3.AlertDialog(onDismissRequest, confirmButton, modifier, dismissButton, icon, title, text, properties = properties)
    flat.Flat(onDismissRequest, properties, Alignment.Center) {
        Surface(modifier.padding(24.dp).widthIn(280.dp, 560.dp), AlertDialogDefaults.shape, AlertDialogDefaults.containerColor, tonalElevation = AlertDialogDefaults.TonalElevation) {
            Column(Modifier.padding(24.dp), Arrangement.spacedBy(16.dp)) {
                icon?.let { Dressed(AlertDialogDefaults.iconContentColor, LocalTextStyle.current) { Box(Modifier.align(Alignment.CenterHorizontally)) { it() } } }
                title?.let { Dressed(AlertDialogDefaults.titleContentColor, MaterialTheme.typography.headlineSmall, it) }
                text?.let { Box(Modifier.weight(1f, fill = false)) { Dressed(AlertDialogDefaults.textContentColor, MaterialTheme.typography.bodyMedium, it) } }
                FlowRow(Modifier.align(Alignment.End), Arrangement.spacedBy(8.dp)) { Dressed(MaterialTheme.colorScheme.primary, MaterialTheme.typography.labelLarge) { dismissButton?.invoke(); confirmButton() } }
            }
        }
    }
}

@Composable
private fun Dressed(color: Color, style: TextStyle, content: @Composable () -> Unit) = CompositionLocalProvider(LocalContentColor provides color, LocalTextStyle provides style, content = content)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModalBottomSheet(onDismissRequest: () -> Unit, modifier: Modifier = Modifier, sheetState: SheetState = rememberModalBottomSheetState(), containerColor: Color = BottomSheetDefaults.ContainerColor, content: @Composable ColumnScope.() -> Unit) {
    val flat = LocalFlatWindows.current ?: return androidx.compose.material3.ModalBottomSheet(onDismissRequest, modifier, sheetState, containerColor = containerColor, content = content)
    flat.Flat(onDismissRequest, DialogProperties(), Alignment.BottomCenter) {
        var pulled by remember { mutableFloatStateOf(0f) }
        val enough = with(LocalDensity.current) { 72.dp.toPx() }
        Surface(modifier.widthIn(max = BottomSheetDefaults.SheetMaxWidth).fillMaxWidth().padding(top = 56.dp).offset { IntOffset(0, pulled.roundToInt()) }, BottomSheetDefaults.ExpandedShape, containerColor) {
            Column(Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                // il foglio si chiude anche tirandolo giù dalla maniglia
                Box(Modifier.fillMaxWidth().draggable(rememberDraggableState { pulled = (pulled + it).coerceAtLeast(0f) }, Orientation.Vertical, onDragStopped = { speed ->
                    if (pulled > enough || speed > 20 * enough) onDismissRequest() else pulled = 0f
                }), Alignment.Center) { BottomSheetDefaults.DragHandle() }
                content()
            }
        }
    }
}

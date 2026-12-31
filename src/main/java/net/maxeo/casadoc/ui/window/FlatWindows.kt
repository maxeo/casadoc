package net.maxeo.casadoc.ui.window

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties

/**
 * PROVA 1B. Vero sullo schermo mandato al browser: lì una Dialog di Android non si apre (vuole il segno di un'attività, che non c'è), un Popup sì, perché
 * è una finestra figlia. Le finestre dell'app passano da qui con gli stessi nomi di Material: sul telefono sono quelle di sempre.
 */
val LocalFlatWindows = staticCompositionLocalOf { false }

@Composable
private fun Flat(dismiss: () -> Unit, properties: DialogProperties, align: Alignment, content: @Composable () -> Unit) =
    Popup(properties = PopupProperties(focusable = true, dismissOnBackPress = properties.dismissOnBackPress, dismissOnClickOutside = false, clippingEnabled = false), onDismissRequest = dismiss) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f)).pointerInput(dismiss) { detectTapGestures { if (properties.dismissOnClickOutside) dismiss() } }, align) {
            // un tocco dentro non è un tocco fuori
            Box(Modifier.pointerInput(Unit) { detectTapGestures { } }) { content() }
        }
    }

@Composable
fun Dialog(onDismissRequest: () -> Unit, properties: DialogProperties = DialogProperties(), content: @Composable () -> Unit) =
    if (LocalFlatWindows.current) Flat(onDismissRequest, properties, Alignment.Center, content) else androidx.compose.ui.window.Dialog(onDismissRequest, properties, content)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BasicAlertDialog(onDismissRequest: () -> Unit, modifier: Modifier = Modifier, properties: DialogProperties = DialogProperties(), content: @Composable () -> Unit) =
    if (LocalFlatWindows.current) Flat(onDismissRequest, properties, Alignment.Center) { Box(modifier.padding(24.dp).widthIn(280.dp, 560.dp)) { content() } }
    else androidx.compose.material3.BasicAlertDialog(onDismissRequest, modifier, properties, content)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AlertDialog(
    onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier = Modifier, dismissButton: @Composable (() -> Unit)? = null, icon: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null, text: @Composable (() -> Unit)? = null, properties: DialogProperties = DialogProperties(),
) {
    if (!LocalFlatWindows.current) return androidx.compose.material3.AlertDialog(onDismissRequest, confirmButton, modifier, dismissButton, icon, title, text, properties = properties)
    Flat(onDismissRequest, properties, Alignment.Center) {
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
    if (!LocalFlatWindows.current) return androidx.compose.material3.ModalBottomSheet(onDismissRequest, modifier, sheetState, containerColor = containerColor, content = content)
    Flat(onDismissRequest, DialogProperties(), Alignment.BottomCenter) {
        Surface(modifier.widthIn(max = BottomSheetDefaults.SheetMaxWidth).fillMaxWidth().padding(top = 56.dp), BottomSheetDefaults.ExpandedShape, containerColor) {
            Column(Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Box(Modifier.align(Alignment.CenterHorizontally)) { BottomSheetDefaults.DragHandle() }
                content()
            }
        }
    }
}

package net.maxeo.casadoc.widget

import android.appwidget.AppWidgetManager
import android.os.Bundle
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import net.maxeo.casadoc.ui.window.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.SheetRow

private val WidgetKind.icon: ImageVector get() = when (this) {
    WidgetKind.RECORD -> Icons.Mic
    WidgetKind.NEW -> Icons.Add
    WidgetKind.RECENT -> Icons.Clock
    WidgetKind.NOTE -> Icons.Notes
    WidgetKind.TODO -> Icons.Todo
    WidgetKind.SPACE -> Icons.Weight
    WidgetKind.FOLDER -> Icons.Folder
    WidgetKind.SEARCH -> Icons.Search
    WidgetKind.LISTEN -> Icons.Wave
}

/** I widget da aggiungere: toccandone uno la schermata iniziale chiede conferma e lo mette. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WidgetSheet(onDismiss: () -> Unit) {
    val app = LocalContext.current.applicationContext as CasadocApp
    val manager = remember { AppWidgetManager.getInstance(app) }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text(stringResource(R.string.widget_title), Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            if (manager?.isRequestPinAppWidgetSupported != true) {
                Text(stringResource(R.string.widget_title_by_hand), Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyLarge)
                return@Column
            }
            for (k in WidgetKind.entries) SheetRow(k.icon, stringResource(k.label), stringResource(k.detail)) {
                val preview = Bundle().apply { putParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW, WidgetDrawing(app, app.widgets, k, 0).sample()) }
                manager.requestPinAppWidget(k.component(app), preview, null)
            }
        }
    }
}

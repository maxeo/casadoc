package net.maxeo.casadoc.ui.edit

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.BarButton
import net.maxeo.casadoc.ui.ConfirmDialog
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.ui.Note
import net.maxeo.casadoc.ui.Panel
import net.maxeo.casadoc.ui.rememberPicture
import java.io.File
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.ui.files.rememberFilePicker

/** Le foto di un PDF da creare: si aggiungono, si mettono in ordine, si tolgono. */
@Composable
fun PhotoPdfScreen(model: AppViewModel) {
    val making = model.photoPdf
    val context = LocalContext.current
    var leaving by rememberSaveable { mutableStateOf(false) }
    val gallery = rememberFilePicker(PickKind.PHOTOS, limit = 50) { making.add(it) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { making.addShot(it) }
    fun attempt(block: () -> Unit) = try {
        block()
    } catch (e: ActivityNotFoundException) {
        model.say(UiText(R.string.document_no_app))
    }
    val leave = { if (making.photos.isEmpty()) making.close() else leaving = true }
    LightSystemIcons(false)
    TopBackHandler(model) { leave() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))) {
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 4.dp, end = 8.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                IconAction(Icons.Back, stringResource(R.string.common_close), onClick = leave)
                Text(making.name.orEmpty(), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Button(model::makePhotoPdf, Modifier.heightIn(min = 48.dp), enabled = making.photos.isNotEmpty() && !making.adding && model.work == null) { Text(stringResource(R.string.edit_create_pdf)) }
            }
            if (making.adding) LinearProgressIndicator(Modifier.fillMaxWidth())
            Box(Modifier.weight(1f)) {
                if (making.photos.isEmpty()) { if (!making.adding) Note(stringResource(R.string.edit_add_photos)) }
                else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp, 4.dp, 12.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(making.photos, { _, photo -> photo.path }) { i, photo ->
                        PhotoRow(photo, i, making.photos.size, Modifier.animateItem(), { making.move(photo, it) }) { making.remove(photo) }
                    }
                }
            }
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding()) {
                    BarButton(Icons.Photo, stringResource(R.string.edit_take)) { attempt { camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.files", making.shot())) } }
                    BarButton(Icons.Gallery, stringResource(R.string.edit_gallery)) { attempt(gallery) }
                }
            }
        }
    }
    if (leaving) ConfirmDialog(stringResource(R.string.edit_leave_pdf_title), stringResource(R.string.edit_leave_pdf_text), stringResource(R.string.edit_leave_pdf), danger = true, { leaving = false }) { making.close() }
}

@Composable
private fun PhotoRow(photo: File, index: Int, count: Int, modifier: Modifier, onMove: (Int) -> Unit, onRemove: () -> Unit) = Panel(modifier.fillMaxWidth()) {
    val picture by rememberPicture(photo, 300)
    Row(Modifier.padding(10.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        Box(Modifier.size(84.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHigh), Alignment.Center) {
            val bitmap = picture?.bitmap
            if (bitmap != null) Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            else if (picture != null) Icon(Icons.Warning, stringResource(R.string.edit_photo_unreadable), Modifier.size(28.dp), MaterialTheme.colorScheme.error)
        }
        Text(stringResource(R.string.edit_page, index + 1), Modifier.weight(1f).padding(start = 10.dp), style = MaterialTheme.typography.titleMedium)
        IconAction(Icons.Up, stringResource(R.string.edit_page_earlier, index + 1), enabled = index > 0) { onMove(-1) }
        IconAction(Icons.Down, stringResource(R.string.edit_page_later, index + 1), enabled = index < count - 1) { onMove(1) }
        IconAction(Icons.Trash, stringResource(R.string.edit_page_remove, index + 1), tint = MaterialTheme.colorScheme.error, onClick = onRemove)
    }
}

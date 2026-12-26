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
import androidx.compose.ui.draw.rotate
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
import net.maxeo.casadoc.ui.rememberExternalCamera
import net.maxeo.casadoc.ui.rememberPicture
import net.maxeo.casadoc.edit.PagesGoal
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.pdf.PhotoPage
import net.maxeo.casadoc.scan.GoogleScanner
import net.maxeo.casadoc.ui.files.rememberFilePicker
import net.maxeo.casadoc.ui.guides.HowToButton

/** Le pagine da preparare, foto o scansioni: si aggiungono, si mettono in ordine, si girano, si tolgono. */
@Composable
fun PhotoPdfScreen(model: AppViewModel) {
    val making = model.photoPdf
    val context = LocalContext.current
    var leaving by rememberSaveable { mutableStateOf(false) }
    var saving by rememberSaveable { mutableStateOf(false) }
    val appending = making.goal is PagesGoal.Append
    val (scanner, scan) = rememberScanner(making)
    val gallery = rememberFilePicker(PickKind.PHOTOS, limit = 50) { making.add(it) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { making.addShot(it) }
    val takePhoto = rememberExternalCamera(model, { making.addShot(false) }) {
        camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.files", making.shot()))
    }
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
                Text(if (appending) stringResource(R.string.scan_add_pages) else making.name.orEmpty(), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (making.scan) HowToButton(model, "scan")
                Button({ if (making.scan && !appending) saving = true else model.pages.save() }, Modifier.heightIn(min = 48.dp), enabled = making.photos.isNotEmpty() && !making.adding && model.work == null) { Text(stringResource(if (making.scan) R.string.common_save else R.string.edit_create_pdf)) }
            }
            if (making.scan) ScannerNotice(scanner) { if (making.photos.isEmpty()) making.close() }
            if (making.adding) LinearProgressIndicator(Modifier.fillMaxWidth())
            Box(Modifier.weight(1f)) {
                if (making.photos.isEmpty()) { if (!making.adding) Note(stringResource(if (making.scan) R.string.scan_empty else R.string.edit_add_photos)) }
                else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp, 4.dp, 12.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(making.photos, { _, photo -> photo.file.path }) { i, photo ->
                        PhotoRow(photo, i, making.photos.size, Modifier.animateItem(), { making.move(photo, it) }, { making.turn(photo) }) { making.remove(photo) }
                    }
                }
            }
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding()) {
                    if (making.scan) BarButton(ScanIcon, stringResource(R.string.scan_scan), scanner.state !is GoogleScanner.State.Loading, onClick = scan)
                    BarButton(Icons.Photo, stringResource(R.string.edit_take), onClick = takePhoto)
                    BarButton(Icons.Gallery, stringResource(R.string.edit_gallery)) { attempt(gallery) }
                }
            }
        }
    }
    if (saving) SaveScanDialog(making.name.orEmpty(), { saving = false }) { name, images -> model.pages.save(name, images) }
    if (leaving) ConfirmDialog(stringResource(if (making.scan) R.string.scan_leave_title else R.string.edit_leave_pdf_title), stringResource(if (making.scan) R.string.scan_leave_text else R.string.edit_leave_pdf_text), stringResource(R.string.edit_leave_pdf), danger = true, { leaving = false }) { making.close() }
}

@Composable
private fun PhotoRow(photo: PhotoPage, index: Int, count: Int, modifier: Modifier, onMove: (Int) -> Unit, onTurn: () -> Unit, onRemove: () -> Unit) = Panel(modifier.fillMaxWidth()) {
    val picture by rememberPicture(photo.file, 300)
    Row(Modifier.padding(10.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        Box(Modifier.size(84.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHigh), Alignment.Center) {
            val bitmap = picture?.bitmap
            if (bitmap != null) Image(bitmap, null, Modifier.fillMaxSize().rotate(photo.turn.toFloat()), contentScale = ContentScale.Fit)
            else if (picture != null) Icon(Icons.Warning, stringResource(R.string.edit_photo_unreadable), Modifier.size(28.dp), MaterialTheme.colorScheme.error)
        }
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.edit_page, index + 1), Modifier.padding(start = 12.dp), style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                IconAction(Icons.Up, stringResource(R.string.edit_page_earlier, index + 1), enabled = index > 0) { onMove(-1) }
                IconAction(Icons.Down, stringResource(R.string.edit_page_later, index + 1), enabled = index < count - 1) { onMove(1) }
                IconAction(Icons.Rotate, stringResource(R.string.scan_turn, index + 1), onClick = onTurn)
                IconAction(Icons.Trash, stringResource(R.string.edit_page_remove, index + 1), tint = MaterialTheme.colorScheme.error, onClick = onRemove)
            }
        }
    }
}

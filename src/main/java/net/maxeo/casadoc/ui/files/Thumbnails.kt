package net.maxeo.casadoc.ui.files

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.files.Category
import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.photo.Thumbnails
import net.maxeo.casadoc.ui.Icons

private const val SIDE = 320

private val PICTURED = setOf(Category.PHOTOS, Category.VIDEOS, Category.AUDIO)

fun hasThumbnail(e: FileEntry) = e.category in PICTURED || FileTypes.extensionOf(e.name) in setOf("pdf", "apk")

/** Chi dà le miniature di file che non sono sul telefono, come quelli dei collegamenti. */
interface ThumbnailSource {
    fun wants(e: FileEntry): Boolean

    /** Quella già in memoria, per mostrarla subito. */
    fun ready(e: FileEntry): ImageBitmap?

    /** Si annulla se la riga non si vede più. */
    suspend fun load(e: FileEntry): ImageBitmap?
}

/** Dove le righe non sono file del telefono, le miniature le dà questo. */
val LocalThumbnailSource = staticCompositionLocalOf<ThumbnailSource?> { null }

/** L'immagine piccola di un file; null se non ne ha o non è ancora pronta. */
@Composable
private fun rememberThumbnail(e: FileEntry): ImageBitmap? {
    val source = LocalThumbnailSource.current
    if (source != null) {
        if (!source.wants(e)) return null
        val image by produceState(source.ready(e), source, e.path, e.modified, e.size) { if (value == null) value = source.load(e) }
        return image
    }
    if (!hasThumbnail(e)) return null
    val context = LocalContext.current
    val image by produceState<ImageBitmap?>(null, e.path, e.modified, e.size) {
        value = Thumbnails.of(context, e.file, SIDE)?.asImageBitmap()
    }
    return image
}

fun iconOf(e: FileEntry): ImageVector = if (e.folder) Icons.Folder else iconOf(e.category)

fun iconOf(c: Category?): ImageVector = when (c) {
    Category.PHOTOS -> Icons.Gallery
    Category.VIDEOS -> Icons.Film
    Category.AUDIO -> Icons.Music
    Category.DOCUMENTS -> Icons.Document
    Category.ARCHIVES -> Icons.Archive
    Category.APPS -> Icons.App
    null -> Icons.File
}

@Composable
fun colorsOf(c: Category?, folder: Boolean = false): Pair<Color, Color> = with(MaterialTheme.colorScheme) {
    when {
        folder || c == Category.DOCUMENTS -> primaryContainer to onPrimaryContainer
        c == Category.AUDIO || c == Category.APPS -> secondaryContainer to onSecondaryContainer
        c == null -> surfaceVariant to onSurfaceVariant
        else -> tertiaryContainer to onTertiaryContainer
    }
}

/** La miniatura di un file, o l'icona del suo tipo; riempie lo spazio che le si dà. */
@Composable
fun Thumbnail(e: FileEntry, modifier: Modifier, icon: androidx.compose.ui.unit.Dp) {
    val image = rememberThumbnail(e)
    val (container, content) = colorsOf(e.category, e.folder)
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(if (image != null) MaterialTheme.colorScheme.surfaceVariant else container), Alignment.Center) {
        if (image == null) Icon(iconOf(e), null, Modifier.size(icon), content)
        else {
            val app = e.category == Category.APPS
            Image(image, null, Modifier.fillMaxSize().padding(if (app) 5.dp else 0.dp), contentScale = if (app) ContentScale.Fit else ContentScale.Crop)
            if (e.category == Category.VIDEOS) Icon(Icons.Play, null, Modifier.background(Color.Black.copy(alpha = 0.55f), CircleShape).padding(5.dp).size(icon / 2), Color.White)
        }
    }
}

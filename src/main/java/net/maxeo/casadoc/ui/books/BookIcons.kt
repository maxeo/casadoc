package net.maxeo.casadoc.ui.books

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.ui.Icons

// Le icone e la copertina dei libri: l'aspetto sta qui, separato dalla logica dello scaffale e del lettore.

object BookIcons {
    val Book = Icons.stroke("Book", "M12 6q-3-2-8-2v14q5 0 8 2 3-2 8-2V4q-5 0-8 2zM12 6v14")
    val Ear = Icons.stroke("Ear", "M4 15v-3a8 8 0 0 1 16 0v3M4 15q0-2 2-2h1v7H6q-2 0-2-2zM20 15q0-2-2-2h-1v7h1q2 0 2-2z")
    val Mark = Icons.stroke("Mark", "M7 3h10q1 0 1 1v17l-6-4-6 4V4q0-1 1-1z")
    val Marked = Icons.solid("Marked", "M7 2.100h10q1.900 0 1.900 1.900v18.700l-6.900-4.600-6.900 4.600V4q0-1.900 1.900-1.900z")
}

/** I colori delle copertine disegnate: scelti dal titolo, sempre uguali per lo stesso libro. */
private val COVERS = listOf(0xFFA33B2E, 0xFF22506B, 0xFF7A2E58, 0xFF1E6B4B, 0xFF5B4A1F, 0xFF1D3F7A, 0xFF6B3A1E, 0xFF35505A).map(::Color)

/**
 * La copertina di un libro: quella vera, già piccola nella cache ([cover]), o una disegnata con titolo e autore. [badges] mostra se si
 * legge, si ascolta o tutt'e due. [large] per quella grande del libro solo da ascoltare.
 */
@Composable
fun BookCover(title: String, author: String, cover: String?, modifier: Modifier = Modifier, badges: Pair<Boolean, Boolean>? = null, large: Boolean = false) {
    val picture by produceState<ImageBitmap?>(null, cover) {
        value = cover?.let { path -> withContext(Dispatchers.IO) { runCatching { android.graphics.BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull() } }
    }
    val shape = RoundedCornerShape(if (large) 12.dp else 8.dp)
    Box(modifier.aspectRatio(2f / 3f).clip(shape).clearAndSetSemantics { }) {
        val shown = picture
        if (shown != null) Image(shown, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else {
            val color = COVERS[Math.floorMod(title.hashCode(), COVERS.size)]
            Column(
                Modifier.fillMaxSize().background(Brush.linearGradient(listOf(color, lerp(color, Color.Black, 0.4f)), Offset.Zero, Offset(300f, 600f)))
                    .drawBehind { drawRect(Color.Black.copy(alpha = 0.2f), size = Size(5.dp.toPx(), size.height)) }
                    .padding(start = if (large) 22.dp else 12.dp, end = 8.dp, top = 9.dp, bottom = 8.dp),
                Arrangement.SpaceBetween,
            ) {
                Text(title, color = Color.White, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontSize = if (large) 22.sp else 12.5.sp, lineHeight = if (large) 26.sp else 15.sp,
                    maxLines = if (large) 6 else 5, overflow = TextOverflow.Ellipsis)
                if (author.isNotBlank() && (large || badges == null)) Text(author, color = Color.White.copy(alpha = 0.9f), fontSize = if (large) 13.sp else 9.5.sp, lineHeight = if (large) 16.sp else 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (badges != null) Row(Modifier.align(Alignment.BottomEnd).padding(5.dp), Arrangement.spacedBy(3.dp)) {
            if (badges.first) Badge(BookIcons.Book)
            if (badges.second) Badge(BookIcons.Ear)
        }
    }
}

@Composable
private fun Badge(icon: androidx.compose.ui.graphics.vector.ImageVector) = Box(Modifier.size(24.dp, 22.dp).background(Color.Black.copy(alpha = 0.67f), RoundedCornerShape(8.dp)), Alignment.Center) {
    Icon(icon, null, Modifier.size(14.dp), Color.White)
}

private fun lerp(a: Color, b: Color, t: Float) = Color(a.red + (b.red - a.red) * t, a.green + (b.green - a.green) * t, a.blue + (b.blue - a.blue) * t, 1f)


/** «12 %» come si scrive nella lingua dell'app, senza arrotondare per eccesso: 99,6 % non è finito. */
fun bookPercent(x: Double): String = java.text.NumberFormat.getPercentInstance(net.maxeo.casadoc.l10n.Formats.locale).format(kotlin.math.floor(x.coerceIn(0.0, 1.0) * 100) / 100)

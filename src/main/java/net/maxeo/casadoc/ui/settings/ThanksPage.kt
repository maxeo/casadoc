package net.maxeo.casadoc.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.ui.files.FilesTop

/** I programmi da cui abbiamo preso spunto, e per che cosa. */
@Composable
fun Reserved.ThanksPage(onBack: () -> Unit) {
    FilesTop(stringResource(R.string.thanks_title), onBack)
    val bottom = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = bottom + 32.dp), Arrangement.spacedBy(20.dp)) {
            Text(stringResource(R.string.thanks_about), style = MaterialTheme.typography.bodyLarge)
            Thanks("ArtCraft", stringResource(R.string.thanks_artcraft))
            Thanks(stringResource(R.string.thanks_yourec_name), stringResource(R.string.thanks_yourec))
            Thanks(stringResource(R.string.thanks_video_name), stringResource(R.string.thanks_video))
            Thanks(stringResource(R.string.thanks_photos_name), stringResource(R.string.thanks_photos))
            Thanks("Ubuntu", stringResource(R.string.thanks_ubuntu))
            Text(stringResource(R.string.thanks_names), Modifier.padding(top = 4.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Reserved.Thanks(name: String, what: String) = Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, Arrangement.spacedBy(2.dp)) {
    Text(name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
    Text(what, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}

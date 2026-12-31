package net.maxeo.casadoc.ui.web

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.camera.frameLens
import net.maxeo.casadoc.code.CodeFormat
import net.maxeo.casadoc.code.FoundCode
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.ui.code.CodeCamera
import net.maxeo.casadoc.ui.code.Viewing
import net.maxeo.casadoc.ui.files.FilesTop
import net.maxeo.casadoc.web.Access

/** Il lettore di codici con cui «Dal computer» fa entrare un browser. Vede solo i codici di quella pagina: gli altri è come se non ci fossero. */
internal object CodeReader {
    fun scans(context: Context) = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

    fun ours(code: FoundCode) = code.format == CodeFormat.QR && Access.isCode(code.text)
}

/** A tutto schermo; [found] riceve il testo di un codice nostro, che può essere scaduto. */
@Composable
internal fun ScanScreen(reserved: Reserved, found: (String) -> Unit, close: () -> Unit) {
    BackHandler(onBack = close)
    val context = LocalContext.current
    val manager = remember { context.getSystemService(CameraManager::class.java) }
    val lens = remember { frameLens(manager) }
    var broken by remember { mutableStateOf(false) }
    var allowed by remember { mutableStateOf(false) }
    var round by remember { mutableIntStateOf(0) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            FilesTop(stringResource(R.string.web_scan), close) {}
            Viewing(Modifier.weight(1f).fillMaxWidth(), lens != null, broken, { allowed = it }, R.string.web_camera_failed) {
                key(round) {
                    CodeCamera(reserved, lens!!, manager, 1f, false, Modifier.fillMaxSize(), { broken = true }, CodeReader::ours) { _, codes ->
                        // due schermi insieme: non si sceglie a caso chi entra, si inquadra di nuovo
                        codes.singleOrNull()?.let { found(it.text) } ?: round++
                    }
                }
            }
            if (lens != null && !broken && allowed) Text(stringResource(R.string.web_entry_code_note), Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

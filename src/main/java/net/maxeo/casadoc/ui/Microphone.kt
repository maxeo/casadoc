package net.maxeo.casadoc.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText

/** Quello che si dà chiede il microfono, e col permesso fa [onGranted]. Da un browser il microfono del telefono non si usa. */
@Composable
fun rememberMicrophone(model: AppViewModel, onGranted: (Reserved) -> Unit): () -> Unit {
    val reserved = LocalReserved.current ?: return { model.viewer?.refused() }
    val context = LocalContext.current
    var denied by rememberSaveable { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (it[Manifest.permission.RECORD_AUDIO] == true) onGranted(reserved) else denied = true
    }
    if (denied) ConfirmDialog(stringResource(R.string.document_microphone_needed), stringResource(R.string.document_microphone_text),
        stringResource(R.string.common_open_settings), danger = false, { denied = false }) {
        try {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
        } catch (e: ActivityNotFoundException) {
            model.say(UiText(R.string.document_no_app))
        }
    }
    return { request.launch(listOfNotNull(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU }).toTypedArray()) }
}

package net.maxeo.casadoc.ui.edit

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText

/** Apre la fotocamera per «Foto» e «Video». Sta sempre nella schermata: se intanto Android chiude l'app, è qui che arriva la risposta. */
@Composable
fun CameraLauncher(model: AppViewModel) {
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { model.camera.finish(it) }
    val video = rememberLauncherForActivityResult(ActivityResultContracts.CaptureVideo()) { model.camera.finish(it) }
    LaunchedEffect(Unit) {
        model.camera.shots.collect {
            try {
                (if (it.video) video else photo).launch(it.uri)
            } catch (e: ActivityNotFoundException) {
                model.camera.finish(false)
                model.say(UiText(R.string.document_no_app))
            }
        }
    }
}

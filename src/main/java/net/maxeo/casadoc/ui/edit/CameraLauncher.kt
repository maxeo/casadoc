package net.maxeo.casadoc.ui.edit

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.ui.rememberExternalCamera

/** Apre la fotocamera per «Foto» e «Video». Sta sempre nella schermata: se intanto Android chiude l'app, è qui che arriva la risposta. */
@Composable
fun CameraLauncher(model: AppViewModel) {
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { model.camera.finish(it) }
    val video = rememberLauncherForActivityResult(ActivityResultContracts.CaptureVideo()) { model.camera.finish(it) }
    var uri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var recording by rememberSaveable { mutableStateOf(false) }
    val open = rememberExternalCamera(model, {
        uri = null
        model.camera.finish(false)
    }) {
        uri?.let { (if (recording) video else photo).launch(it) }
        uri = null
    }
    LaunchedEffect(Unit) {
        model.camera.shots.collect {
            uri = it.uri
            recording = it.video
            open()
        }
    }
}

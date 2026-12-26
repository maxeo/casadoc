package net.maxeo.casadoc.ui.edit

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.CameraTarget
import net.maxeo.casadoc.ShareOptions
import net.maxeo.casadoc.camera.CameraStep
import net.maxeo.casadoc.ui.rememberExternalCamera

/** I risultati della fotocamera di sistema seguono la richiesta salvata, da qualsiasi schermata. */
@Composable
internal fun CameraLauncher(model: AppViewModel) {
    val making = model.camera
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture(), making::externalResult)
    val video = rememberLauncherForActivityResult(ActivityResultContracts.CaptureVideo(), making::externalResult)
    val open = rememberExternalCamera(model, { making.externalResult(false) }) {
        making.launchFallback()?.let { request ->
            val uri = ShareOptions.uri(model.app, request.file, request.file.name)
            (if (request.target is CameraTarget.Video) video else photo).launch(uri)
        }
    }
    val step = making.request?.step
    LaunchedEffect(step) { if (step == CameraStep.FALLBACK) open() }
}

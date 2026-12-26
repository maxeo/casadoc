package net.maxeo.casadoc.ui.files

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/** Apre il selettore quando [FilesViewModel.move] chiede dove spostare. Sta dove c'è sempre: la risposta arriva anche se la schermata si è rifatta. */
@Composable
fun MovePicker(files: FilesViewModel) {
    val context = LocalContext.current
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        files.moveTo(SavePlace.decode(chosen))
        chosen = null
    }
    val pick = rememberSavePlace(SaveAction.MOVE) { place ->
        // la notifica con l'avanzamento serve qui, come incollando; senza si sposta lo stesso
        if (place != null && askNotifications(context)) {
            chosen = place.encode()
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else files.moveTo(place)
    }
    if (files.movePicking) LaunchedEffect(Unit) {
        files.movePicking = false
        pick()
    }
}

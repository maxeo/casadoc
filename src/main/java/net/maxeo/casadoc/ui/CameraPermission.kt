package net.maxeo.casadoc.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText

private fun Context.canUseCamera() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

internal fun Context.openCameraSettings() {
    try {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(this, R.string.document_no_app, Toast.LENGTH_LONG).show()
    }
}

/** Il permesso può cambiare nelle impostazioni, anche con la schermata ancora aperta. */
@Composable
internal fun CameraPermission(content: @Composable () -> Unit) {
    RequirePermission(Manifest.permission.CAMERA, R.string.files_camera, R.string.document_camera_needed) {
        // Su Android 10 CasaDoc usa l’accesso tradizionale per riaprire i file tramite percorso.
        if (Build.VERSION.SDK_INT == 29 && Environment.isExternalStorageLegacy()) {
            RequirePermission(Manifest.permission.WRITE_EXTERNAL_STORAGE, R.string.tools_record_video, R.string.capture_storage, content)
        } else content()
    }
}

@Composable
private fun RequirePermission(permission: String, title: Int, detail: Int, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    fun canAsk() = activity?.shouldShowRequestPermissionRationale(permission) == true
    var retry by remember { mutableStateOf(canAsk()) }
    var granted by remember { mutableStateOf(context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) }
    var asked by rememberSaveable { mutableStateOf(false) }
    var waiting by rememberSaveable { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        waiting = false
        granted = it
        retry = canAsk()
    }
    LifecycleResumeEffect(Unit) {
        granted = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        retry = canAsk()
        onPauseOrDispose { }
    }
    if (granted) {
        content()
        return
    }
    LaunchedEffect(Unit) {
        if (!asked) {
            asked = true
            waiting = true
            request.launch(permission)
        }
    }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Text(stringResource(title), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(detail))
            if (waiting || !asked) return@Column
            if (retry)
                Button({ request.launch(permission) }) { Text(stringResource(R.string.intro_allow)) }
            else Button({ context.openCameraSettings() }) { Text(stringResource(R.string.common_open_settings)) }
            TextButton({ back?.onBackPressed() }) { Text(stringResource(R.string.common_close)) }
        }
    }
}

/** Anche la fotocamera esterna richiede il permesso da quando è dichiarato nel manifesto. */
@Composable
internal fun rememberExternalCamera(model: AppViewModel, cancel: () -> Unit = {}, open: () -> Unit): () -> Unit {
    val context = LocalContext.current
    var denied by rememberSaveable { mutableStateOf(false) }
    fun launch() {
        try {
            open()
        } catch (e: SecurityException) {
            cancel()
            denied = true
        } catch (e: ActivityNotFoundException) {
            cancel()
            model.say(UiText(R.string.document_no_app))
        }
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) launch() else {
            cancel()
            denied = true
        }
    }
    if (denied) ConfirmDialog(stringResource(R.string.files_camera), stringResource(R.string.document_camera_needed),
        stringResource(R.string.common_open_settings), danger = false, { denied = false }) { context.openCameraSettings() }
    return { if (context.canUseCamera()) launch() else request.launch(Manifest.permission.CAMERA) }
}

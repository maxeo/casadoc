package net.maxeo.casadoc.ui.intro

import android.Manifest
import android.content.Context
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.apps.InstalledApps
import net.maxeo.casadoc.ui.IconTile
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.apps.AppsViewModel
import net.maxeo.casadoc.ui.files.PhoneStorage
import net.maxeo.casadoc.ui.files.rememberAccessRequest
import net.maxeo.casadoc.ui.permissionIcon

/** I permessi, tutti facoltativi: a che servono, se ci sono già e il pulsante per darli. Niente si chiede da solo. */
@Composable
internal fun IntroPermissions(model: AppViewModel, apps: AppsViewModel) {
    val context = LocalContext.current
    var files by remember { mutableStateOf(PhoneStorage(context).granted()) }
    val camera = remember { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
    fun cameraGranted() = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(cameraGranted()) }
    var usage by remember { mutableStateOf(InstalledApps(context).seesUsage()) }
    // quelli delle impostazioni si danno fuori di qui: si riguardano a ogni ritorno
    LifecycleResumeEffect(Unit) {
        files = PhoneStorage(context).granted()
        granted = cameraGranted()
        usage = InstalledApps(context).seesUsage()
        onPauseOrDispose { }
    }
    fun state(given: Boolean) = if (given) PermissionState.GIVEN else PermissionState.ASKABLE

    PermissionCard(Icons.Folder, stringResource(R.string.intro_files), stringResource(R.string.intro_files_detail), state(files), main = true, onAsk = rememberAccessRequest(model::say))
    PermissionCard(permissionIcon(Manifest.permission.PACKAGE_USAGE_STATS), stringResource(R.string.intro_usage), stringResource(R.string.intro_usage_detail), state(usage),
        note = if (!usage && remember { usageRestricted(context) }) stringResource(R.string.intro_usage_restricted) else null, onAsk = apps::askUsage)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
        RequestCard(model, apps, Manifest.permission.POST_NOTIFICATIONS, stringResource(R.string.intro_notifications), stringResource(R.string.intro_notifications_detail))
    // La fotocamera si chiede solo aprendola.
    if (camera) PermissionCard(Icons.Photo, stringResource(R.string.files_camera), stringResource(R.string.intro_camera_detail), state(granted), onAsk = null)
    RequestCard(model, apps, Manifest.permission.RECORD_AUDIO, stringResource(R.string.intro_microphone), stringResource(R.string.intro_microphone_detail))
}

/** Da Android 15 chi installa l'app da un apk deve prima togliere una limitazione; che ci sia Android non lo dice, da dove viene l'app sì. */
private fun usageRestricted(context: Context): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM && runCatching {
    context.packageManager.getInstallSourceInfo(context.packageName).packageSource in listOf(PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE, PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE)
}.getOrDefault(false)

/** Un permesso normale, che Android chiede con una finestra; negato per sempre, il pulsante apre la pagina dell'app nelle impostazioni. */
@Composable
private fun RequestCard(model: AppViewModel, apps: AppsViewModel, permission: String, name: String, detail: String) {
    val activity = LocalActivity.current ?: return
    val settings = model.app.settings
    fun explain() = activity.shouldShowRequestPermissionRationale(permission)
    fun read(): PermissionState {
        val given = activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        val explain = explain()
        // Android vuole che si spieghi solo dopo un rifiuto: è il momento di segnarselo
        if (given || explain) settings.refused(permission, !given)
        return permissionState(given, explain, settings.refused(permission))
    }
    var state by remember { mutableStateOf(read()) }
    var before by remember { mutableStateOf(true) }
    var asked by remember { mutableLongStateOf(0) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { given ->
        if (!given && refusedUnseen(before, explain(), SystemClock.elapsedRealtime() - asked)) {
            settings.refused(permission, true)
            apps.systemPage(activity.packageName)
        }
        state = read()
    }
    LifecycleResumeEffect(Unit) {
        state = read()
        onPauseOrDispose { }
    }
    PermissionCard(permissionIcon(permission), name, detail, state) {
        if (state == PermissionState.BLOCKED) apps.systemPage(activity.packageName)
        else {
            before = explain()
            asked = SystemClock.elapsedRealtime()
            request.launch(permission)
        }
    }
}

/** [main] è quello che conta di più, in evidenza. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PermissionCard(icon: ImageVector, name: String, detail: String, state: PermissionState, main: Boolean = false, note: String? = null, onAsk: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    val given = state == PermissionState.GIVEN
    val status = stringResource(when (state) {
        PermissionState.GIVEN -> R.string.intro_state_given
        PermissionState.ASKABLE -> R.string.intro_state_missing
        PermissionState.BLOCKED -> R.string.intro_state_blocked
    })
    Surface(Modifier.fillMaxWidth(), MaterialTheme.shapes.medium, if (main) colors.primaryContainer else colors.surfaceContainerLow, if (main) colors.onPrimaryContainer else colors.onSurface) {
        Column(Modifier.padding(start = 14.dp, top = 12.dp, end = 14.dp, bottom = if (given) 12.dp else 6.dp), Arrangement.spacedBy(6.dp)) {
            // lo stato si legge insieme al nome, non da solo più sotto
            Row(Modifier.semantics(mergeDescendants = true) { stateDescription = status }, Arrangement.spacedBy(14.dp)) {
                IconTile(icon, if (main) colors.primary else colors.secondaryContainer, if (main) colors.onPrimary else colors.onSecondaryContainer)
                Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                    Text(name, style = MaterialTheme.typography.titleMedium)
                    Text(detail, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (note != null) Text(note, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                val shade = if (given) colors.secondary else if (main) colors.onPrimaryContainer else colors.onSurfaceVariant
                Row(Modifier.clearAndSetSemantics { }.padding(vertical = 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    Icon(if (given) Icons.Check else Icons.Minus, null, Modifier.size(18.dp), shade)
                    Text(status, style = MaterialTheme.typography.labelLarge, color = shade)
                }
                if (!given && onAsk != null) {
                    val label = stringResource(if (state == PermissionState.BLOCKED) R.string.common_open_settings else R.string.intro_allow)
                    // i pulsanti hanno tutti lo stesso nome: a chi non vede la scheda si dice di che cosa è
                    val modifier = Modifier.semantics { contentDescription = "$label: $name" }
                    if (main) Button(onAsk, modifier) { Text(label) } else OutlinedButton(onAsk, modifier) { Text(label) }
                }
            }
        }
    }
}

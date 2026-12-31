package net.maxeo.casadoc.ui.code

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.ChoiceSheet
import net.maxeo.casadoc.ui.ConfirmDialog
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.openCameraSettings

/** Una rete Wi-Fi che il telefono sente; [current] è quella a cui è collegato. */
internal data class NearbyNetwork(val name: String, val open: Boolean, val current: Boolean, val level: Int)

/** Come Android descrive la protezione di una rete: con una di queste sigle serve una password. */
private val LOCKED = listOf("WPA", "RSN", "WEP", "PSK", "SAE")

/** Le reti aziendali vogliono anche un nome utente, che nel codice non ci sta. Le altre una volta sola, prima quella di adesso e poi le più forti. */
internal fun networks(seen: List<Triple<String, String, Int>>, current: String?): List<NearbyNetwork> =
    seen.filter { (name, protection) -> name.isNotBlank() && ("EAP" !in protection || "PSK" in protection || "SAE" in protection) }
        .map { (name, protection, level) -> NearbyNetwork(name, LOCKED.none { it in protection }, name == current, level) }
        .sortedByDescending { it.level }.distinctBy { it.name }.sortedByDescending { it.current }

private fun Context.canSeeNetworks() = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

@Suppress("DEPRECATION")
@SuppressLint("MissingPermission")
private fun WifiManager.nearby(): List<NearbyNetwork> = try {
    val current = connectionInfo?.ssid?.takeIf { it.length > 2 && it.startsWith('"') && it.endsWith('"') }?.let { it.substring(1, it.length - 1) }
    networks(scanResults.map { Triple(it.SSID.orEmpty(), it.capabilities.orEmpty(), it.level) }, current)
} catch (_: SecurityException) {
    // il permesso si può togliere anche mentre l'elenco è aperto
    emptyList()
}

/**
 * Le reti salvate Android non le dà alle app, ma quelle che il telefono sente sì: vuole il permesso della posizione, che si chiede solo
 * toccando qui, e la posizione accesa. La password resta da scrivere.
 */
@Composable
internal fun PickNetwork(model: AppViewModel, draft: CodeDraft) {
    val context = LocalContext.current
    var ask by remember { mutableStateOf(Ask.NOTHING) }
    fun open() {
        ask = if (context.getSystemService(LocationManager::class.java).isLocationEnabled) Ask.NETWORK else Ask.LOCATION
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (it[Manifest.permission.ACCESS_FINE_LOCATION] == true) open() else ask = Ask.SETTINGS
    }
    Action(Icons.Search, R.string.codes_pick_network) { if (context.canSeeNetworks()) open() else ask = Ask.PERMISSION }
    val close = { ask = Ask.NOTHING }
    when (ask) {
        Ask.NOTHING -> Unit
        Ask.PERMISSION -> ConfirmDialog(stringResource(R.string.codes_pick_network), stringResource(R.string.codes_location_needed),
            stringResource(R.string.intro_allow), danger = false, close) {
            // da Android 12 quella precisa si può chiedere solo insieme a quella approssimativa
            request.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
        Ask.SETTINGS -> ConfirmDialog(stringResource(R.string.codes_pick_network), stringResource(R.string.codes_location_needed),
            stringResource(R.string.common_open_settings), danger = false, close) { context.openCameraSettings() }
        Ask.LOCATION -> ConfirmDialog(stringResource(R.string.codes_pick_network), stringResource(R.string.codes_location_off),
            stringResource(R.string.common_open_settings), danger = false, close) {
            try {
                context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                model.say(UiText(R.string.document_no_app))
            }
        }
        Ask.NETWORK -> Networks(close) {
            // la password di prima era di un'altra rete
            if (it.name != draft.network) draft.password = ""
            draft.network = it.name
            draft.openNetwork = it.open
            draft.hiddenNetwork = false
        }
    }
}

private enum class Ask { NOTHING, PERMISSION, SETTINGS, LOCATION, NETWORK }

@Composable
private fun Networks(onDismiss: () -> Unit, onChoose: (NearbyNetwork) -> Unit) {
    val context = LocalContext.current
    val wifi = remember { context.applicationContext.getSystemService(WifiManager::class.java) }
    var found by remember { mutableStateOf(wifi.nearby()) }
    var searching by remember { mutableStateOf(true) }
    DisposableEffect(Unit) {
        val heard = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                found = wifi.nearby()
                searching = false
            }
        }
        ContextCompat.registerReceiver(context, heard, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION), ContextCompat.RECEIVER_EXPORTED)
        // Android può dire di no se si cerca troppo spesso: restano le reti sentite poco fa
        @Suppress("DEPRECATION")
        if (!wifi.startScan()) searching = false
        onDispose { context.unregisterReceiver(heard) }
    }
    LaunchedEffect(Unit) {
        delay(10_000)
        searching = false
    }
    ChoiceSheet(stringResource(R.string.codes_pick_network), found, null, onDismiss, { it?.let(onChoose) }, {
        if (searching) Row(Modifier.padding(horizontal = 24.dp, vertical = 12.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(24.dp))
            Text(stringResource(R.string.codes_searching_networks))
        } else if (found.isEmpty()) Text(stringResource(R.string.codes_no_networks), Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp))
    }) {
        if (it != null) {
            Text(it.name, style = MaterialTheme.typography.bodyLarge)
            val detail = listOfNotNull(stringResource(R.string.codes_current_network).takeIf { _ -> it.current }, stringResource(R.string.codes_open_network).takeIf { _ -> it.open })
            if (detail.isNotEmpty()) Text(detail.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

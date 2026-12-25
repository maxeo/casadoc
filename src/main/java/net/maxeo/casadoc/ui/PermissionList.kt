package net.maxeo.casadoc.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.apps.AppPermission

/** Un elenco di autorizzazioni, ognuna con la sua icona; quelle delicate hanno l'icona colorata. */
@Composable
fun PermissionList(all: List<AppPermission>, modifier: Modifier = Modifier) = Column(modifier, Arrangement.spacedBy(12.dp)) {
    for (p in all) Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(permissionIcon(p.id), null, Modifier.size(22.dp), if (p.sensitive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Text(p.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    }
}

/** L'icona si sceglie dalle parole del nome: le autorizzazioni sono centinaia e ogni Android ne aggiunge. Vale la prima riga che va bene. */
private val ICONS: List<Pair<ImageVector, List<String>>> = listOf(
    PermissionIcons.Internal to listOf("DYNAMIC_RECEIVER"),
    PermissionIcons.Battery to listOf("BATTERY", "WAKE_LOCK", "DEVICE_POWER"),
    PermissionIcons.Bell to listOf("NOTIFICATION", "FULL_SCREEN_INTENT"),
    Icons.Photo to listOf("CAMERA", "FLASHLIGHT"),
    Icons.Mic to listOf("RECORD_AUDIO", "MICROPHONE", "CAPTURE_AUDIO"),
    PermissionIcons.Place to listOf("LOCATION"),
    PermissionIcons.Bluetooth to listOf("BLUETOOTH", "UWB"),
    PermissionIcons.Contactless to listOf("NFC"),
    PermissionIcons.Wifi to listOf("WIFI", "NEARBY", "LOCAL_NETWORK", "MULTICAST"),
    PermissionIcons.Globe to listOf("INTERNET", "NETWORK"),
    Icons.Person to listOf("CONTACTS", "ACCOUNTS", "PROFILE", "CREDENTIALS"),
    PermissionIcons.Calendar to listOf("CALENDAR"),
    Icons.Chat to listOf("SMS", "MMS", "WAP_PUSH"),
    PermissionIcons.Call to listOf("CALL", "PHONE", "SIP", "VOICEMAIL"),
    PermissionIcons.Fingerprint to listOf("BIOMETRIC", "FINGERPRINT"),
    PermissionIcons.Heart to listOf("SENSORS", "HEALTH", "ACTIVITY_RECOGNITION", "HEART"),
    Icons.Gallery to listOf("MEDIA_IMAGES", "MEDIA_VIDEO", "MEDIA_VISUAL", "WALLPAPER"),
    Icons.Music to listOf("AUDIO", "MEDIA_PLAYBACK"),
    Icons.Folder to listOf("STORAGE", "DOCUMENTS", "MEDIA"),
    Icons.Save to listOf("INSTALL", "DOWNLOAD", "UPDATE_PACKAGES"),
    Icons.Trash to listOf("DELETE"),
    Icons.App to listOf("PACKAGES", "SHORTCUT", "USAGE_STATS", "GET_TASKS"),
    Icons.Clock to listOf("ALARM", "TIME"),
    Icons.Restore to listOf("BOOT_COMPLETED"),
    PermissionIcons.Vibrate to listOf("VIBRATE", "HAPTIC"),
    Icons.Copy to listOf("ALERT_WINDOW", "OVERLAY"),
    Icons.Lock to listOf("KEYGUARD", "LOCK"),
    PermissionIcons.Card to listOf("BILLING", "PAYMENT"),
    Icons.Eye to listOf("AD_ID", "ADSERVICES", "ATTRIBUTION"),
    PermissionIcons.Cloud to listOf("C2DM", "SYNC", "FIREBASE"),
    Icons.Tool to listOf("SETTINGS", "CONFIG"),
    Icons.Play to listOf("FOREGROUND_SERVICE"),
)

fun permissionIcon(id: String): ImageVector {
    val name = id.uppercase()
    return ICONS.firstOrNull { (_, words) -> words.any { it in name } }?.first ?: PermissionIcons.Shield
}

/** Le icone che servono solo per le autorizzazioni, a tratto come le altre. */
private object PermissionIcons {
    val Shield = Icons.stroke("Shield", "M12 3l8 3v6q0 6-8 9-8-3-8-9V6zM9 12l2 2 4-4")
    val Internal = Icons.stroke("Internal", "M4 5h16v14H4zM8 10l-2 2 2 2M16 10l2 2-2 2M13 9l-2 6")
    val Battery = Icons.stroke("Battery", "M4 7h13q1 0 1 1v8q0 1-1 1H4q-1 0-1-1V8q0-1 1-1zM21 10.500v3M7 10.500v3M11 10.500v3")
    val Bell = Icons.stroke("Bell", "M6 10a6 6 0 0 1 12 0q0 5 2 7H4q2-2 2-7M10 20.500h4")
    val Place = Icons.stroke("Place", "M12 21.500q-7-7-7-12a7 7 0 0 1 14 0q0 5-7 12zM14.500 9.500a2.500 2.500 0 1 1-5 0 2.500 2.500 0 1 1 5 0")
    val Bluetooth = Icons.stroke("Bluetooth", "M7 8l10 8-5 5V3l5 5L7 16")
    val Contactless = Icons.stroke("Contactless", "M6 9q1.500 3 0 6M10 7q2.500 5 0 10M14 5q3.500 7 0 14")
    val Wifi = Icons.stroke("Wifi", "M2.500 9q9.500-8 19 0M6 13q6-5 12 0M9.500 16.500q2.500-2 5 0M12 20v.1")
    val Globe = Icons.stroke("Globe", "M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0M3 12h18M12 3q-8 9 0 18M12 3q8 9 0 18")
    val Calendar = Icons.stroke("Calendar", "M5 5h14q1 0 1 1v13q0 1-1 1H5q-1 0-1-1V6q0-1 1-1zM4 10h16M8 3v4M16 3v4")
    val Call = Icons.stroke("Call", "M5 3h4l2 5-2.500 1.500a11 11 0 0 0 6 6L16 13l5 2v4q0 2-2 2Q3 20 3 5q0-2 2-2z")
    val Fingerprint = Icons.stroke("Fingerprint", "M5 11a7 7 0 0 1 14 0v3M8.500 19Q9 16 8.500 11a3.500 3.500 0 0 1 7 0q.5 5-.5 9M12 11q.5 6-.5 10M5 15v1")
    val Heart = Icons.stroke("Heart", "M12 20.500Q3 14 3 8.500a4.500 4.500 0 0 1 9-1.500 4.500 4.500 0 0 1 9 1.500Q21 14 12 20.500z")
    val Vibrate = Icons.stroke("Vibrate", "M9 4h6q1 0 1 1v14q0 1-1 1H9q-1 0-1-1V5q0-1 1-1zM4.500 9v6M19.500 9v6")
    val Card = Icons.stroke("Card", "M4 5h16q1 0 1 1v12q0 1-1 1H4q-1 0-1-1V6q0-1 1-1zM3 10h18M7 15h4")
    val Cloud = Icons.stroke("Cloud", "M7 19a4.500 4.500 0 0 1-.5-9 6 6 0 0 1 11.500 1.500A3.800 3.800 0 0 1 17.500 19z")
}

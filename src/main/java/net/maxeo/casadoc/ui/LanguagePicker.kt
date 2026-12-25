package net.maxeo.casadoc.ui

import android.app.Activity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.AppLanguage
import java.util.Locale

/** La riga delle impostazioni che apre la scelta della lingua: il simbolo la fa trovare anche a chi non capisce quella di adesso. */
@Composable
fun LanguageRow() = Picker { chosen, system, open ->
    Panel(Modifier.fillMaxWidth()) {
        SheetRow(Icons.Language, stringResource(R.string.settings_language), if (chosen == null) "${stringResource(R.string.settings_language_system)} · ${AppLanguage.name(system)}" else AppLanguage.name(chosen), open)
    }
}

/** La stessa scelta nella presentazione, col nome della lingua di adesso. */
@Composable
fun LanguageButton() = Picker { chosen, system, open ->
    val label = stringResource(R.string.settings_language)
    OutlinedButton(open, Modifier.heightIn(min = 48.dp)) {
        Icon(Icons.Language, label, Modifier.padding(end = 8.dp).size(20.dp))
        Text(AppLanguage.name(chosen ?: system))
    }
}

/** Scelta la lingua la schermata si rifà: basta rileggerla ogni volta. */
@Composable
private fun Picker(content: @Composable (chosen: Locale?, system: Locale, open: () -> Unit) -> Unit) {
    val activity = LocalActivity.current ?: return
    var open by rememberSaveable { mutableStateOf(false) }
    content(AppLanguage.chosen(activity), AppLanguage.system(activity)) { open = true }
    if (open) LanguageSheet(activity) { open = false }
}

@Composable
private fun LanguageSheet(activity: Activity, onDismiss: () -> Unit) =
    ChoiceSheet(stringResource(R.string.settings_language), listOf(null) + AppLanguage.all, AppLanguage.chosen(activity), onDismiss, { AppLanguage.choose(activity, it) }) { l ->
        if (l == null) {
            Text(stringResource(R.string.settings_language_system), style = MaterialTheme.typography.bodyLarge)
            Name(AppLanguage.system(activity), MaterialTheme.typography.bodyMedium, MaterialTheme.colorScheme.onSurfaceVariant)
        } else Name(l, MaterialTheme.typography.bodyLarge)
    }

/** Il nome coi caratteri della sua lingua: giapponese e cinese scrivono in modo diverso lo stesso segno. */
@Composable
private fun Name(l: Locale, style: TextStyle, color: Color = Color.Unspecified) = Text(AppLanguage.name(l), color = color, style = style.copy(localeList = LocaleList(l.toLanguageTag())))

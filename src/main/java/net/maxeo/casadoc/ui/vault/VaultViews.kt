package net.maxeo.casadoc.ui.vault

import android.view.inputmethod.EditorInfo
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.VaultFlow
import net.maxeo.casadoc.ui.Banner
import net.maxeo.casadoc.ui.IconTile
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.Panel
import net.maxeo.casadoc.ui.SecretField
import net.maxeo.casadoc.ui.files.FilesTop
import net.maxeo.casadoc.ui.hyphenated
import net.maxeo.casadoc.vault.CodeMistake
import net.maxeo.casadoc.vault.PasswordDraft
import net.maxeo.casadoc.vault.RecoveryCode
import net.maxeo.casadoc.vault.VaultLevel

/**
 * Una pagina della Cassaforte: il contenuto scorre e i pulsanti di [foot] restano sotto; con poco posto, o a caratteri grandi, scorrono anche
 * loro. Senza [title] non c'è la barra in alto. Il perché di un errore sta appena sopra i pulsanti.
 */
@Composable
internal fun Reserved.VaultPage(flow: VaultFlow, title: String?, foot: (@Composable ColumnScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) = PrivateKeyboard {
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), Alignment.TopCenter) {
        val low = maxHeight < with(LocalDensity.current) { 576.sp.toDp() }
        val buttons: @Composable () -> Unit = {
            Column(Modifier.widthIn(max = WIDE.dp).fillMaxWidth().padding(16.dp, 12.dp, 16.dp, 16.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                flow.problem?.let { Banner(Icons.Warning, it.toString(), Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                foot?.invoke(this)
            }
        }
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            // la stessa colonna nei due casi: aprendo la tastiera il campo non perde il cursore
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                if (title != null) FilesTop(title, flow::back, lines = 4)
                Column(Modifier.widthIn(max = WIDE.dp).fillMaxWidth().padding(16.dp, 8.dp, 16.dp, 16.dp), Arrangement.spacedBy(12.dp), content = content)
                if (low) buttons()
            }
            if (!low) buttons()
        }
    }
}

private const val WIDE = 640

/** La tastiera non impara quello che si scrive qui, e non lo propone altrove. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun Reserved.PrivateKeyboard(content: @Composable () -> Unit) = InterceptPlatformTextInput({ request, next ->
    next.startInputMethod(PlatformTextInputMethodRequest { info ->
        request.createInputConnection(info).also { info.imeOptions = info.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING }
    })
}, content)

@Composable
internal fun Reserved.MainButton(label: String, icon: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 54.dp), enabled) { ButtonLabel(label, icon) }

@Composable
internal fun Reserved.LineButton(label: String, icon: ImageVector? = null, modifier: Modifier = Modifier.fillMaxWidth(), enabled: Boolean = true, onClick: () -> Unit) =
    OutlinedButton(onClick, modifier.heightIn(min = 54.dp), enabled) { ButtonLabel(label, icon) }

@Composable
internal fun Reserved.QuietButton(label: String, enabled: Boolean = true, onClick: () -> Unit) =
    TextButton(onClick, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled) { ButtonLabel(label, null) }

@Composable
private fun Reserved.ButtonLabel(label: String, icon: ImageVector?) = Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
    if (icon != null) Icon(icon, null, Modifier.size(22.dp))
    Text(label, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
}

@Composable
internal fun Reserved.Lead(text: String, modifier: Modifier = Modifier, align: TextAlign? = null) =
    Text(text, modifier, MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge, textAlign = align)

/** Una cosa da sapere: icona, titolo e una riga. */
@Composable
internal fun Reserved.Fact(icon: ImageVector, title: String, detail: String, warn: Boolean = false) = Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).semantics(mergeDescendants = true) { }, Arrangement.spacedBy(16.dp)) {
    val colors = MaterialTheme.colorScheme
    IconTile(icon, if (warn) colors.tertiaryContainer else colors.primaryContainer, if (warn) colors.onTertiaryContainer else colors.onPrimaryContainer)
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium.hyphenated())
        Text(detail, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Il segno grande delle pagine con una cosa sola da dire. */
@Composable
internal fun Reserved.BigMark(icon: ImageVector, title: String, text: String) = Column(Modifier.fillMaxWidth().padding(top = 24.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
    Box(Modifier.size(72.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(22.dp)), Alignment.Center) { Icon(icon, null, Modifier.size(42.dp), MaterialTheme.colorScheme.onPrimaryContainer) }
    Text(title, Modifier.padding(top = 6.dp).semantics { heading() }, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
    Lead(text, align = TextAlign.Center)
}

/** «Come funziona»: chi vuole apre e legge i particolari. [parts] sono titolo e testo. */
@Composable
internal fun Reserved.HowItWorks(parts: List<Pair<Int, Int>>) {
    var open by remember { mutableStateOf(false) }
    val flip = { open = !open }
    Panel(Modifier.fillMaxWidth()) {
        Column {
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = flip).semantics {
                if (open) collapse { flip(); true } else expand { flip(); true }
            }.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Icon(Icons.Info, null, Modifier.size(24.dp), MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.vault_how), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Icon(Icons.Down, null, Modifier.size(22.dp).rotate(if (open) 180f else 0f))
            }
            if (open) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), Arrangement.spacedBy(12.dp)) {
                for ((title, text) in parts) Column(Modifier.semantics(mergeDescendants = true) { }, Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(text), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

internal val HOW_FILES = listOf(R.string.vault_how_files to R.string.vault_how_files_text, R.string.vault_how_key to R.string.vault_how_key_text,
    R.string.vault_how_shots to R.string.vault_how_shots_text,
    R.string.vault_how_limits to R.string.vault_how_limits_text, R.string.vault_how_copies to R.string.vault_how_copies_text, R.string.vault_how_lock to R.string.vault_how_lock_text)
internal val HOW_LEVELS = listOf(R.string.vault_how_levels to R.string.vault_how_levels_text, R.string.vault_how_biometric to R.string.vault_how_biometric_text,
    R.string.vault_level_maximum to R.string.vault_how_maximum_text, R.string.vault_how_pin to R.string.vault_how_pin_text)
internal val HOW_CODE = listOf(R.string.vault_how_code to R.string.vault_how_code_text, R.string.vault_how_code_opens to R.string.vault_how_code_opens_text,
    R.string.vault_how_code_lost to R.string.vault_how_code_lost_text, R.string.vault_how_uninstall to R.string.vault_how_uninstall_text)

@StringRes
internal fun nameOf(level: VaultLevel) = when (level) {
    VaultLevel.EASY -> R.string.vault_level_easy
    VaultLevel.RECOMMENDED -> R.string.vault_level_recommended
    VaultLevel.MAXIMUM -> R.string.vault_level_maximum
}

/** I tre livelli: il pregio e il prezzo di ognuno, a parole e non solo col colore. */
@Composable
internal fun Reserved.LevelChoice(chosen: VaultLevel, enabled: Boolean = true, onChoose: (VaultLevel) -> Unit) = Column(Modifier.selectableGroup(), Arrangement.spacedBy(10.dp)) {
    val colors = MaterialTheme.colorScheme
    for (x in VaultLevel.entries) {
        val on = x == chosen
        Surface(Modifier.fillMaxWidth(), MaterialTheme.shapes.medium, colors.surfaceContainerLow, border = BorderStroke(2.dp, if (on) colors.primary else colors.outlineVariant)) {
            Column(Modifier.selectable(on, enabled, Role.RadioButton) { onChoose(x) }.padding(14.dp), Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    IconTile(when (x) {
                        VaultLevel.EASY -> Icons.Clock
                        VaultLevel.RECOMMENDED -> Icons.Lock
                        VaultLevel.MAXIMUM -> Icons.Key
                    }, if (on) colors.primary else colors.primaryContainer, if (on) colors.onPrimary else colors.onPrimaryContainer)
                    Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                        Text(stringResource(nameOf(x)), style = MaterialTheme.typography.titleMedium)
                        if (x == VaultLevel.RECOMMENDED) Text(stringResource(R.string.vault_level_tag), Modifier.background(colors.secondaryContainer, RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
                            colors.onSecondaryContainer, style = MaterialTheme.typography.labelMedium)
                    }
                    RadioButton(on, null, enabled = enabled)
                }
                val (pro, con) = when (x) {
                    VaultLevel.EASY -> R.string.vault_level_easy_pro to R.string.vault_level_easy_con
                    VaultLevel.RECOMMENDED -> R.string.vault_level_recommended_pro to R.string.vault_level_recommended_con
                    VaultLevel.MAXIMUM -> R.string.vault_level_maximum_pro to R.string.vault_level_maximum_con
                }
                for ((icon, text, color) in listOf(Triple(Icons.Shield, pro, colors.primary), Triple(Icons.Minus, con, colors.tertiary))) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(icon, null, Modifier.padding(top = 1.dp).size(19.dp), color)
                    Text(stringResource(text), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** Le due caselle di una password nuova. */
@Composable
internal fun Reserved.NewPasswordFields(draft: PasswordDraft, onDone: () -> Unit) {
    SecretField(draft.first, stringResource(R.string.vault_password), if (draft.problem == PasswordDraft.Problem.SHORT) stringResource(R.string.vault_password_short, PasswordDraft.MIN) else null, onDone = onDone) { draft.write(first = it) }
    SecretField(draft.again, stringResource(R.string.vault_password_again), if (draft.problem == PasswordDraft.Problem.DIFFERENT) stringResource(R.string.vault_password_different) else null, onDone = onDone) { draft.write(again = it) }
    Banner(Icons.Warning, stringResource(R.string.vault_password_note))
}

@Composable
internal fun Reserved.mistakeText(m: CodeMistake?): String? = when (m) {
    null -> null
    is CodeMistake.Length -> stringResource(R.string.vault_code_length, RecoveryCode.LENGTH, m.written)
    CodeMistake.Typo -> stringResource(R.string.vault_code_typo)
    CodeMistake.Other -> stringResource(R.string.vault_code_other)
}

/** Un pezzo del codice da scrivere: si vede in maiuscolo, comunque lo si scriva. Nascosto non serve, e la tastiera delle password non suggerisce. */
@Composable
internal fun Reserved.CodeField(value: String, label: String, problem: String?, hint: String? = null, singleLine: Boolean = true, onDone: () -> Unit = {}, onChange: (String) -> Unit) = OutlinedTextField(value, onChange, Modifier.fillMaxWidth(),
    label = { Text(label) }, placeholder = hint?.let { { Text(it, fontFamily = FontFamily.Monospace) } }, singleLine = singleLine, shape = MaterialTheme.shapes.small,
    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace, letterSpacing = 1.sp), isError = problem != null, supportingText = problem?.let { { Text(it) } },
    visualTransformation = VisualTransformation { t -> TransformedText(AnnotatedString(String(CharArray(t.length) { t[it].uppercaseChar() })), OffsetMapping.Identity) },
    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, KeyboardType.Password, ImeAction.Done), keyboardActions = KeyboardActions { onDone() })

/** Il codice da copiare: sette gruppi numerati, che TalkBack legge una lettera alla volta. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Reserved.CodeGroups(code: String) = FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
    code.split("-").forEachIndexed { i, group ->
        val spoken = stringResource(R.string.vault_code_group, i + 1) + ": " + group.toList().joinToString(", ")
        Column(Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 8.dp).clearAndSetSemantics { contentDescription = spoken }, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${i + 1}", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
            Text(group, style = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace, letterSpacing = 1.sp))
        }
    }
}

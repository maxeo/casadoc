package net.maxeo.casadoc.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import net.maxeo.casadoc.R

/** Una password: nascosta, ma con l'occhio si guarda se è scritta bene. */
@Composable
internal fun SecretField(value: String, label: String, problem: String?, modifier: Modifier = Modifier, onDone: () -> Unit = {}, onChange: (String) -> Unit) {
    var shown by remember { mutableStateOf(false) }
    // ruotando il telefono il cursore resta dov'era; quello che si è scritto sta in chi chiama, e qui non si salva
    var from by rememberSaveable { mutableIntStateOf(value.length) }
    var to by rememberSaveable { mutableIntStateOf(value.length) }
    var composition by remember { mutableStateOf<TextRange?>(null) }
    OutlinedTextField(TextFieldValue(value, TextRange(from, to), composition), {
        from = it.selection.start
        to = it.selection.end
        composition = it.composition
        onChange(it.text)
    }, modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, shape = MaterialTheme.shapes.small,
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        isError = problem != null, supportingText = problem?.let { { Text(it) } },
        trailingIcon = { IconAction(Icons.Eye, stringResource(if (shown) R.string.common_password_hide else R.string.common_password_show), tint = if (shown) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) { shown = !shown } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { onDone() })
}

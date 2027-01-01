package net.maxeo.casadoc.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import net.maxeo.casadoc.ui.window.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.pdf.Content

/** Una firma copiata; [width] è quanto era larga in parti della pagina, null se viene da un campo del modulo. */
class CopiedSignature(val ink: Content.Ink, val width: Float?)

/** Che cosa si può fare con uno spazio per la firma tenuto premuto: [onCopy] null se è vuoto, [onPaste] null se non c'è niente da incollare. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignatureSheet(onCopy: (() -> Unit)?, onPaste: (() -> Unit)?, onDismiss: () -> Unit) =
    ModalBottomSheet(onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            if (onCopy != null) SheetRow(Icons.Copy, stringResource(R.string.document_copy_signature), stringResource(R.string.document_copy_signature_detail)) {
                onDismiss()
                onCopy()
            }
            if (onPaste != null) SheetRow(Icons.Sign, stringResource(R.string.document_paste_signature), if (onCopy != null) stringResource(R.string.document_paste_signature_detail) else null) {
                onDismiss()
                onPaste()
            }
        }
    }

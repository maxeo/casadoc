package net.maxeo.casadoc.ui.files

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ShareOptions
import net.maxeo.casadoc.l10n.AppLanguage
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.CasadocTheme
import net.maxeo.casadoc.ui.lock.WindowGate
import java.io.File

/**
 * Il selettore di file, aperto da [PickFiles]. È una finestra a sé: la scelta torna a chi l'ha chiesta anche se intanto Android l'ha
 * chiusa e rifatta.
 */
class FilePickerActivity : ComponentActivity() {
    private val request by lazy { PickRequest.of(intent) }
    private val files: FilesViewModel by viewModels {
        viewModelFactory {
            initializer {
                val saved = createSavedStateHandle()
                val app = this[APPLICATION_KEY]!!
                FilesViewModel(app, saved, Choosing(app, saved, request))
            }
        }
    }
    private val others = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uris = r.data?.takeIf { r.resultCode == RESULT_OK }?.let(PickFiles::read).orEmpty()
        // il permesso di leggerli l'ha avuto questa finestra: passa a chi li ha chiesti
        if (uris.isNotEmpty()) finish(PickFiles.answer(uris).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val choice = files.choice!!
        setContent {
            CasadocTheme {
                LifecycleResumeEffect(Unit) {
                    files.resumed()
                    onPauseOrDispose { }
                }
                LaunchedEffect(choice.notice) {
                    choice.notice?.let(::say)
                    choice.notice = null
                }
                WindowGate(application as CasadocApp) { if (files.granted) PickerScreen(files, choice, ::finish, { attempt { others.launch(PickFiles.documents(this, request)) } }, ::choose)
                else if (request.tool != null) AccessScreen(getString(net.maxeo.casadoc.R.string.files_access_title), getString(net.maxeo.casadoc.R.string.files_access_text), ::say)
                else {
                    LaunchedEffect(Unit) { PickFiles.offer(this@FilePickerActivity) }
                    PickerAccess(::say) {
                        attempt {
                            startActivity(PickFiles.system(this, request).addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT))
                            finish()
                        }
                    }
                } }
            }
        }
    }

    private fun choose(chosen: List<File>) {
        if (request.copy != null) {
            val folder = chosen.single()
            if (!folder.isDirectory) return say(UiText(R.string.files_target_gone))
            files.choice?.remember(files.place)
            return finish(Intent().putExtra("folder", folder.path))
        }
        val there = chosen.filter { it.isFile }
        if (there.isEmpty()) return say(UiText(R.string.common_file_gone))
        if (request.tool == null) files.choice?.remember(files.place)
        finish(PickFiles.answer(there.map<File, Uri> { ShareOptions.uri(this, it, it.name) }))
    }

    private fun finish(answer: Intent) {
        setResult(RESULT_OK, answer)
        finish()
    }

    private fun attempt(open: () -> Unit) = try {
        open()
    } catch (e: ActivityNotFoundException) {
        say(UiText(R.string.document_no_app))
    }

    private fun say(text: UiText) = Toast.makeText(this, text.toString(), Toast.LENGTH_LONG).show()
}

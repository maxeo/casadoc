package net.maxeo.casadoc.ui.apps

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.apps.AppDetails
import net.maxeo.casadoc.apps.AppPermission
import net.maxeo.casadoc.apps.AppSpace
import net.maxeo.casadoc.apps.InstalledApp
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.Panel
import net.maxeo.casadoc.ui.PermissionList
import net.maxeo.casadoc.ui.SectionTitle
import net.maxeo.casadoc.ui.SheetRow
import net.maxeo.casadoc.ui.androidRelease
import net.maxeo.casadoc.ui.files.FilesTop
import net.maxeo.casadoc.ui.files.copyText
import net.maxeo.casadoc.ui.relativeDay
import net.maxeo.casadoc.ui.sizeText

/** Un'app installata: quanto occupa, che cosa ci si può fare, che cosa può usare, da dove viene. */
@Composable
fun AppDetailScreen(model: AppViewModel, apps: AppsViewModel, a: InstalledApp, onTrash: () -> Unit) = Column(Modifier.fillMaxSize()) {
    val d = apps.details
    FilesTop(a.name, { apps.show(null) })
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), Arrangement.spacedBy(10.dp)) {
        Row(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            AppIcon(a, 64.dp)
            Column(Modifier.weight(1f)) {
                Text(if (a.archived != null) stringResource(R.string.apps_archived_on, relativeDay(a.archived)) else stringResource(R.string.apps_version, a.version), style = MaterialTheme.typography.titleMedium)
                Text(if (a.archived != null) stringResource(R.string.apps_archived_detail) else listOfNotNull(sizeText(a.size), if (a.system) stringResource(R.string.apps_system) else null, if (a.enabled) null else stringResource(R.string.apps_disabled)).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Space(model, apps, a, onTrash)
        Panel(Modifier.fillMaxWidth().padding(top = 12.dp)) {
            if (a.archived != null) Column(Modifier.padding(vertical = 6.dp)) {
                SheetRow(Icons.Restore, stringResource(R.string.files_restore), stringResource(R.string.apps_restore_detail)) { apps.restore(listOf(a)) }
                SheetRow(Icons.Trash, stringResource(R.string.apps_uninstall), stringResource(R.string.apps_uninstall_archived_detail)) { apps.uninstall(listOf(a.id)) }
            } else Column(Modifier.padding(vertical = 6.dp)) {
                if (d?.opens == true) SheetRow(Icons.Open, stringResource(R.string.common_open)) { apps.launch(a.id) }
                if (d?.store != null) SheetRow(Icons.Store, stringResource(R.string.apps_open_in_store), d.installer) { apps.openStore(a.id, d.store) }
                SheetRow(Icons.Save, stringResource(R.string.apps_extract), if (a.parts.size > 1) pluralStringResource(R.plurals.apps_extract_parts, a.parts.size, a.parts.size) else stringResource(R.string.archive_in_downloads)) { apps.extract(listOf(a)) }
                SheetRow(Icons.Share, stringResource(R.string.apps_share_apk)) { shareApps(model, apps, listOf(a)) }
                SheetRow(Icons.Tool, stringResource(R.string.apps_manage), stringResource(R.string.apps_manage_detail)) { apps.systemPage(a.id) }
                // disattivare un'altra app è permesso solo ad Android, che lo offre per quelle di sistema
                if (!a.enabled || a.system) SheetRow(Icons.Power, if (a.enabled) stringResource(R.string.apps_disable) else stringResource(R.string.apps_enable), stringResource(R.string.apps_disable_detail)) { apps.systemPage(a.id) }
                if (a.archivable) SheetRow(Icons.Archive, stringResource(R.string.apps_archive), stringResource(R.string.apps_archive_detail)) { apps.archive(listOf(a)) }
                if (!a.system) SheetRow(Icons.Trash, stringResource(R.string.apps_uninstall)) { apps.uninstall(listOf(a.id)) }
            }
        }
        if (d != null) {
            Permissions(d.permissions)
            Origin(model, a, d)
        }
    }
}

@Composable
private fun Space(model: AppViewModel, apps: AppsViewModel, a: InstalledApp, onTrash: () -> Unit) {
    SectionTitle(stringResource(R.string.apps_space_and_use), Modifier.padding(start = 4.dp))
    val u = a.usage
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 6.dp)) {
            if (u != null && a.archived != null) Fact(stringResource(R.string.apps_data_left), sizeText(u.data))
            else if (u != null) {
                val parts = spaceParts(AppSpace(u.code, u.own, u.cache))
                SpaceBar(parts.map { it.size to it.color }, 12.dp, Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
                // di Casadoc si sa anche quanto prendono i documenti eliminati: stanno fra i suoi dati
                val bin = if (a.id == model.app.packageName) trashedDocuments(model) else 0
                for (p in parts) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 36.dp).padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).background(p.color, CircleShape))
                        Text(p.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        Text(sizeText(p.size), style = MaterialTheme.typography.bodyLarge)
                    }
                    if (p.sort == AppSort.DATA && bin > 0) Row(Modifier.fillMaxWidth().clickable(onClick = onTrash).heightIn(min = 48.dp).padding(start = 40.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.apps_in_trash, sizeText(bin)), Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                        Icon(Icons.Right, null, Modifier.size(18.dp), MaterialTheme.colorScheme.outline)
                    }
                }
                Fact(stringResource(R.string.apps_last_used), u.opened?.let(::relativeDay) ?: stringResource(R.string.apps_not_in_a_year))
            } else {
                Fact(if (a.archived == null) "APK" else stringResource(R.string.apps_data_left), if (a.archived == null) sizeText(a.apkSize) else stringResource(R.string.apps_data_unknown))
                if (!apps.seesUsage) SheetRow(Icons.Weight, stringResource(R.string.apps_show_usage), stringResource(R.string.apps_usage_access_needed), apps::askUsage)
            }
        }
    }
}

/** Quanto occupano i documenti nel cestino, nello spazio privato dell'app; 0 finché non si sa. */
@Composable
private fun trashedDocuments(model: AppViewModel): Long {
    val revision by model.app.revision.collectAsState()
    val size by produceState(0L, revision) { value = withContext(Dispatchers.IO) { runCatching { model.app.library.trashed().sumOf { it.size } }.getOrDefault(0) } }
    return size
}

@Composable
private fun Permissions(all: List<AppPermission>) {
    val sensitive = all.filter { it.sensitive }
    SectionTitle(stringResource(R.string.apps_permissions), Modifier.padding(start = 4.dp, top = 12.dp))
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 6.dp)) {
            if (all.isEmpty()) return@Column Fact(stringResource(R.string.apps_asks_none), null)
            Several(stringResource(R.string.apps_can_use), sensitive.filter { it.granted }, stringResource(R.string.apps_nothing_sensitive), true)
            Several(stringResource(R.string.apps_asks_but_cannot), sensitive.filter { !it.granted }, null, false)
            Several(stringResource(R.string.apps_automatic_permissions), all.filter { !it.sensitive }, null, false)
        }
    }
}

@Composable
private fun Several(title: String, all: List<AppPermission>, none: String?, openFirst: Boolean) {
    if (all.isEmpty()) {
        if (none != null) Fact(title, none)
        return
    }
    var open by rememberSaveable(title) { mutableStateOf(openFirst) }
    Row(Modifier.fillMaxWidth().clickable { open = !open }.heightIn(min = 48.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("$title (${all.size})", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Icon(if (open) Icons.Up else Icons.Down, if (open) stringResource(R.string.common_close) else stringResource(R.string.common_show), Modifier.size(24.dp))
    }
    if (open) PermissionList(all, Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp))
}

@Composable
private fun Origin(model: AppViewModel, a: InstalledApp, d: AppDetails) {
    fun copy(@StringRes copied: Int, text: String): () -> Unit = {
        copyText(model.app, text)
        model.say(UiText(copied))
    }
    SectionTitle(stringResource(R.string.apps_origin), Modifier.padding(start = 4.dp, top = 12.dp))
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 6.dp)) {
            Fact(stringResource(R.string.apps_installed_by), d.installer ?: if (a.system) stringResource(R.string.apps_by_manufacturer) else stringResource(R.string.apps_by_file))
            Fact(stringResource(R.string.apps_installed_on), relativeDay(a.installed))
            Fact(stringResource(R.string.apps_updated_on), relativeDay(a.updated))
            Fact(stringResource(R.string.apps_made_for), stringResource(R.string.apps_made_for_android, androidRelease(d.target), androidRelease(d.oldest)))
            Fact(stringResource(R.string.apps_package), a.id, copy(R.string.apps_package_name_copied, a.id))
            Fact(stringResource(R.string.common_path), a.parts.first().path, copy(R.string.common_path_copied, a.parts.first().path))
            d.signature?.let { Fact(stringResource(R.string.apps_signature), it, copy(R.string.apps_signature_code_copied, it)) }
        }
    }
}

@Composable
private fun Fact(name: String, value: String?, onCopy: (() -> Unit)? = null) =
    Column(Modifier.fillMaxWidth().then(if (onCopy != null) Modifier.clickable(onClickLabel = stringResource(R.string.common_copy), onClick = onCopy) else Modifier).padding(horizontal = 16.dp, vertical = 7.dp)) {
        Text(name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (value != null) Text(value, style = MaterialTheme.typography.bodyLarge, maxLines = 4, overflow = TextOverflow.Ellipsis)
    }

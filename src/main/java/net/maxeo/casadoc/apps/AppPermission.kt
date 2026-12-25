package net.maxeo.casadoc.apps

import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr

/** Un'autorizzazione chiesta da un'app; [sensitive] se Android la fa concedere a chi usa il telefono. */
class AppPermission(val id: String, val label: String, val sensitive: Boolean, val granted: Boolean) {
    companion object {
        /** Quelle con [ids], in ordine: prima le delicate. Lo stesso nome può valere per più autorizzazioni: se ne tiene una, concessa se lo è una qualunque. */
        fun read(manager: PackageManager, ids: List<String>, granted: (Int) -> Boolean = { false }): List<AppPermission> = ids.mapIndexed { i, id ->
            val info = runCatching { manager.getPermissionInfo(id, 0) }.getOrNull()
            AppPermission(id, label(id, info?.loadLabel(manager)?.toString()), info?.protection == PermissionInfo.PROTECTION_DANGEROUS, granted(i))
        }.groupBy { it.label }.map { (label, all) -> AppPermission(all[0].id, label, all.any { it.sensitive }, all.any { it.granted }) }
            .sortedWith(compareBy({ !it.sensitive }, { it.label }))

        /** [known] è il nome che dà Android; senza, si fa leggibile l'ultimo pezzo di [id]. */
        fun label(id: String, known: String?): String = when {
            id.endsWith(".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION") -> tr(R.string.apps_permission_internal)
            known != null && known != id -> known
            else -> id.substringAfterLast('.').replace('_', ' ').lowercase()
        }.replaceFirstChar(Char::uppercase)
    }
}

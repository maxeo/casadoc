package net.maxeo.casadoc.ui

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.graphics.drawable.toBitmap
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.apps.AppPermission
import net.maxeo.casadoc.archive.Archive
import net.maxeo.casadoc.archive.ArchiveEntry
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import java.io.File
import java.util.UUID

private val RELEASES = mapOf(24 to "7.0", 25 to "7.1", 26 to "8.0", 27 to "8.1", 28 to "9", 29 to "10", 30 to "11", 31 to "12", 32 to "12L", 33 to "13", 34 to "14", 35 to "15", 36 to "16", 37 to "17")

/** La versione di Android di un livello delle API. */
internal fun androidRelease(level: Int) = RELEASES[level] ?: if (level < 24) tr(R.string.apps_android_old) else tr(R.string.apps_android_level, level)

/** Un'app da installare: un apk, o un archivio (apks, xapk, apkm) con l'apk di base e le sue [parts]. */
internal class AppPackage private constructor(
    private val context: Context, private val file: File, private val archive: Archive, private val parts: List<ArchiveEntry>,
    private val info: PackageInfo, val name: String, val icon: ImageBitmap?, val permissions: List<AppPermission>,
) {
    val id: String = info.packageName
    val version = versionOf(info)
    val android = info.applicationInfo!!.minSdkVersion.let(::androidRelease)
    val installedText: String = try {
        val now = context.packageManager.getPackageInfo(id, 0)
        val (mine, its) = PackageInfoCompat.getLongVersionCode(info) to PackageInfoCompat.getLongVersionCode(now)
        when {
            its == mine -> tr(R.string.apps_same_version)
            its < mine -> tr(R.string.apps_newer_version, versionOf(now))
            else -> tr(R.string.apps_older_version, versionOf(now))
        }
    } catch (e: PackageManager.NameNotFoundException) {
        tr(R.string.apps_not_installed)
    }

    /**
     * Passa l'app all'installatore di Android, che chiede conferma. Con una sessione anche per un apk solo: un'app in più pezzi si può
     * installare solo consegnandoli tutti insieme, e con «Apri con» Android proporrebbe anche Casadoc.
     */
    fun install(model: AppViewModel) = model.runWork(UiText(R.string.apps_preparing)) { progress ->
        deliver(model, progress)
        null
    }

    private fun deliver(model: AppViewModel, progress: Progress) {
        val app = context.applicationContext
        val installer = app.packageManager.packageInstaller
        val session = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(id) })
        val temp = File(app.cacheDir, "extract/${UUID.randomUUID()}.apk").also { it.parentFile!!.mkdirs() }
        try {
            installer.openSession(session).use { s ->
                if (parts.isEmpty()) write(s, "base.apk", file) else {
                    val total = parts.sumOf { it.size }
                    var done = 0L
                    for ((i, p) in parts.withIndex()) {
                        progress.step(done, total, p.name)
                        archive.extract(p, temp)
                        write(s, "$i.apk", temp)
                        done += p.size
                    }
                }
                // da qui non si annulla più
                progress.step(1, 1, "")
                s.commit(answer(app, session, model))
            }
        } catch (e: Throwable) {
            runCatching { installer.abandonSession(session) }
            throw e
        } finally {
            temp.delete()
        }
    }

    private fun write(session: PackageInstaller.Session, name: String, apk: File) = session.openWrite(name, 0, apk.length()).use { out ->
        apk.inputStream().use { it.copyTo(out, 64 * 1024) }
        session.fsync(out)
    }

    private fun answer(app: Context, session: Int, model: AppViewModel): android.content.IntentSender {
        val action = "${app.packageName}.INSTALL.$session"
        ContextCompat.registerReceiver(app, object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)?.let { app.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        return
                    }
                    PackageInstaller.STATUS_SUCCESS -> model.say(UiText(R.string.apps_installed_named, name))
                    PackageInstaller.STATUS_FAILURE_ABORTED -> Unit
                    PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> model.say(UiText(R.string.apps_incompatible, name))
                    PackageInstaller.STATUS_FAILURE_CONFLICT -> model.say(UiText(R.string.apps_conflict, name))
                    PackageInstaller.STATUS_FAILURE_STORAGE -> model.say(UiText(R.string.common_no_space_on_phone))
                    else -> model.say(UiText(R.string.apps_install_failed, name))
                }
                app.unregisterReceiver(this)
            }
        }, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(app, session, Intent(action).setPackage(app.packageName), flags).intentSender
    }

    companion object {
        val EXTENSIONS = setOf("apk", "apks", "xapk", "apkm")

        private fun versionOf(p: PackageInfo) = p.versionName?.takeIf { it.isNotBlank() } ?: PackageInfoCompat.getLongVersionCode(p).toString()

        /** null se Android non ci riconosce un'app. */
        fun read(context: Context, item: ManifestItem, file: File, archive: Archive): AppPackage? {
            if (FileTypes.extensionOf(item.file) == "apk") return describe(context, file, file, archive, emptyList())
            val all = archive.files().filter { FileTypes.extensionOf(it.name) == "apk" }
            // bundletool ci mette anche le versioni intere per i telefoni vecchi
            val parts = all.filter { it.path.startsWith("splits/") }.ifEmpty { all }
            val base = parts.firstOrNull { it.name == "base.apk" || it.name == "base-master.apk" } ?: parts.maxByOrNull { it.size } ?: return null
            val temp = File(context.cacheDir, "extract/${UUID.randomUUID()}.apk").also { it.parentFile!!.mkdirs() }
            return try {
                archive.extract(base, temp)
                describe(context, file, temp, archive, parts)
            } catch (e: CasadocException) {
                null
            } catch (e: java.io.IOException) {
                null
            } finally {
                temp.delete()
            }
        }

        private fun describe(context: Context, file: File, apk: File, archive: Archive, parts: List<ArchiveEntry>): AppPackage? {
            val manager = context.packageManager
            val info = manager.getPackageArchiveInfo(apk.path, PackageManager.GET_PERMISSIONS) ?: return null
            // nome e icona stanno nell'apk, non in un'app installata
            val app = (info.applicationInfo ?: return null).apply {
                sourceDir = apk.path
                publicSourceDir = apk.path
            }
            val permissions = AppPermission.read(manager, info.requestedPermissions.orEmpty().toList())
            val icon = runCatching { app.loadIcon(manager).toBitmap(192, 192).asImageBitmap() }.getOrNull()
            return AppPackage(context, file, archive, parts, info, runCatching { app.loadLabel(manager).toString() }.getOrDefault(info.packageName), icon, permissions)
        }
    }
}

package net.maxeo.casadoc.apps

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.text.format.DateUtils
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.RequiresApi
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.security.MessageDigest

/** Un'app installata; [parts] sono i suoi apk, quello di base per primo. */
class InstalledApp(
    val id: String, val name: String, val version: String, val system: Boolean, val enabled: Boolean,
    val parts: List<File>, val installed: Long, val updated: Long, val usage: AppUsage?,
    /** Android la può archiviare. */
    val archivable: Boolean = false,
    /** Quando è stata archiviata: restano solo i suoi dati. null se è installata. */
    val archived: Long? = null,
) {
    val apkSize = parts.sumOf { it.length() }

    /** Quanto occupa: tutto, se Android lo dice, se no solo gli apk; di un'archiviata i dati rimasti. */
    val size get() = usage?.let { if (archived != null) it.data else it.code + it.data } ?: apkSize

    /** Quanto dei suoi apk sta nelle partizioni di Android, fuori dalla memoria del telefono: li ha di serie e non sono mai stati aggiornati. */
    val builtIn = parts.filterNot { it.invariantSeparatorsPath.startsWith("/data/") }.sumOf { it.length() }

    /** Quanto occupa nella memoria del telefono: gli apk di serie Android non li conta in [usage], e qui nemmeno. */
    val stored get() = if (usage != null) size else apkSize - builtIn

    /** Installata da chi usa il telefono e mai aperta negli ultimi [days] giorni; falso se Android non dice quando si è aperta. */
    fun unused(now: Long, days: Int = UNUSED_DAYS) = !system && usage != null && maxOf(usage.opened ?: 0, installed) < now - days * DateUtils.DAY_IN_MILLIS

    fun with(usage: AppUsage?) = InstalledApp(id, name, version, system, enabled, parts, installed, updated, usage, archivable, archived)

    companion object {
        const val UNUSED_DAYS = 30
    }
}

/**
 * Quanto occupa un'app ([data] comprende la cache) e quando si è aperta l'ultima volta (null se non di recente).
 * [shared] è la cache che sta nella memoria condivisa; null prima di Android 12, che non lo dice.
 */
class AppUsage(val code: Long, data: Long, cache: Long, val opened: Long?, val shared: Long? = null) {
    // qualche volta Android conta più cache che dati, o dati sotto zero: le parti devono tornare col totale
    val data = data.coerceAtLeast(0)
    val cache = cache.coerceIn(0, this.data)

    /** I dati veri e propri, senza la cache. */
    val own get() = data - cache
}

/** Quanto occupano più app insieme, diviso fra le app, i loro dati e la cache. */
class AppSpace(val code: Long, val data: Long, val cache: Long) {
    companion object {
        /** null se di nessuna si sa altro che gli apk; [apk] dice quanto contano quelli di un'app di cui non si sa altro. */
        fun of(all: List<InstalledApp>, apk: (InstalledApp) -> Long = { it.apkSize }): AppSpace? = if (all.none { it.usage != null }) null
        else AppSpace(all.sumOf { it.usage?.code ?: apk(it) }, all.sumOf { it.usage?.own ?: 0 }, all.sumOf { it.usage?.cache ?: 0 })
    }
}

/** La cache di più app: [size] in tutto, [shared] quella che Android svuota in una volta sola (null se non dice quanta è). */
class AppCache(val size: Long, val shared: Long?) {
    /** Quanto se n'è andato arrivando ad [after]. */
    fun freed(after: AppCache) = (if (shared != null && after.shared != null) shared - after.shared else size - after.size).coerceAtLeast(0)

    companion object {
        /** Sotto non vale la pena: anche le cartelle vuote occupano qualcosa. */
        const val WORTH = 1_000_000L

        /** null se di nessuna app si sa quanto occupa. */
        fun of(all: List<InstalledApp>): AppCache? {
            val known = all.mapNotNull { it.usage }.ifEmpty { return null }
            return AppCache(known.sumOf { it.cache }, if (known.any { it.shared == null }) null else known.sumOf { it.shared!!.coerceAtMost(it.cache) })
        }
    }
}

class AppDetails(
    val target: Int, val oldest: Int, val installer: String?, val signature: String?, val permissions: List<AppPermission>, val opens: Boolean,
    /** Il pacchetto dello store in cui si può aprire la sua pagina. */
    val store: String?,
)

/** Le app del telefono, come le racconta Android. Tutto bloccante. */
class InstalledApps(private val context: Context) {
    private val manager: PackageManager = context.packageManager

    /** L'accesso ai dati di utilizzo: senza, Android non dice quanto occupano le altre app né quando si sono aperte. */
    fun seesUsage(): Boolean = context.getSystemService(AppOpsManager::class.java)
        .unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED

    /** Senza [usage] è molto più rapido. */
    fun list(usage: Boolean = true): List<InstalledApp> {
        val opened = if (usage && seesUsage()) opened() else null
        return manager.getInstalledPackages(0).mapNotNull { p -> p.applicationInfo?.let { read(p, it, opened) } }
    }

    /** Quelle archiviate, a parte: non sono installate. Da Android 15. */
    fun archived(): List<InstalledApp> {
        if (!ARCHIVES) return emptyList()
        val opened = if (seesUsage()) opened() else null
        return manager.getInstalledPackages(PackageManager.PackageInfoFlags.of(PackageManager.MATCH_ARCHIVED_PACKAGES)).mapNotNull { p ->
            // la data c'è già mentre Android chiede conferma, con l'app ancora installata
            p.applicationInfo?.takeIf { p.archiveTimeMillis > 0 && it.flags and ApplicationInfo.FLAG_INSTALLED == 0 }?.let { read(p, it, opened, p.archiveTimeMillis) }
        }
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    private fun archivable(a: ApplicationInfo) = a.flags and ApplicationInfo.FLAG_SYSTEM == 0 && a.packageName != context.packageName &&
        runCatching { manager.isAppArchivable(a.packageName) }.getOrDefault(false)

    private fun read(p: PackageInfo, a: ApplicationInfo, opened: Map<String, Long>?, archived: Long? = null) = InstalledApp(
        p.packageName, a.loadLabel(manager).toString(), p.versionName?.takeIf { it.isNotBlank() } ?: PackageInfoCompat.getLongVersionCode(p).toString(),
        a.flags and ApplicationInfo.FLAG_SYSTEM != 0, a.enabled,
        (listOf(a.sourceDir) + a.splitSourceDirs.orEmpty()).filterNotNull().map(::File), p.firstInstallTime, p.lastUpdateTime,
        opened?.let { usage(a, it[p.packageName]) }, ARCHIVES && archived == null && archivable(a), archived,
    )

    private fun opened(): Map<String, Long> {
        val now = System.currentTimeMillis()
        return context.getSystemService(UsageStatsManager::class.java).queryAndAggregateUsageStats(now - DateUtils.YEAR_IN_MILLIS, now)
            .mapNotNull { (id, s) -> s.lastTimeUsed.takeIf { it > 0 }?.let { id to it } }.toMap()
    }

    private fun usage(a: ApplicationInfo, opened: Long?): AppUsage? = runCatching {
        val s = context.getSystemService(StorageStatsManager::class.java).queryStatsForPackage(a.storageUuid, a.packageName, Process.myUserHandle())
        AppUsage(s.appBytes, s.dataBytes, s.cacheBytes, opened, if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) s.externalCacheBytes else null)
    }.getOrNull()

    /** [a] con lo spazio che occupa adesso. */
    fun measured(a: InstalledApp): InstalledApp = runCatching { a.with(usage(manager.getApplicationInfo(a.id, 0), a.usage?.opened)) }.getOrDefault(a)

    /** null se intanto è stata tolta. */
    fun details(id: String): AppDetails? {
        val p = try {
            manager.getPackageInfo(id, PackageManager.GET_PERMISSIONS or PackageManager.GET_SIGNING_CERTIFICATES)
        } catch (e: PackageManager.NameNotFoundException) {
            return null
        }
        val app = p.applicationInfo ?: return null
        val permissions = AppPermission.read(manager, p.requestedPermissions.orEmpty().toList()) { i -> (p.requestedPermissionsFlags?.getOrNull(i) ?: 0) and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0 }
        val signature = p.signingInfo?.apkContentsSigners?.firstOrNull()?.let { s ->
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString(":") { "%02X".format(it) }
        }
        val by = installer(id)
        return AppDetails(app.targetSdkVersion, app.minSdkVersion, by?.let(::nameOf), signature, permissions, manager.getLaunchIntentForPackage(id) != null,
            AppStore.of(by) { storePage(id, it).resolveActivity(manager) != null })
    }

    @Suppress("DEPRECATION")
    private fun installer(id: String): String? = runCatching { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) manager.getInstallSourceInfo(id).installingPackageName else manager.getInstallerPackageName(id) }.getOrNull()

    private fun nameOf(id: String) = runCatching { manager.getApplicationInfo(id, 0).loadLabel(manager).toString() }.getOrDefault(id)

    /** La pagina di [id] in [store]. */
    fun storePage(id: String, store: String): Intent = Intent(Intent.ACTION_VIEW, Uri.parse(AppStore.address(id))).setPackage(store)

    companion object {
        /** Archiviare le app si può da Android 15. */
        @get:ChecksSdkIntAtLeast(api = Build.VERSION_CODES.VANILLA_ICE_CREAM)
        val ARCHIVES get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM
    }
}

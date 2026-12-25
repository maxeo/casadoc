package net.maxeo.casadoc.apps

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.IntentSender
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import java.io.IOException

/** Archivia e ripristina le app, una per volta: chiede conferma Android, e a riscaricarle è lo store che le ha installate. */
class AppArchiver(private val context: Context) {
    private var receiver: BroadcastReceiver? = null
    private var count = 0

    /** [answer] ha uno `STATUS_*` di [PackageInstaller]. */
    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    fun archive(id: String, answer: (Int) -> Unit) = ask(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE, answer) {
        context.packageManager.packageInstaller.requestArchive(id, it)
    }

    /** [answer] ha un `UNARCHIVAL_*` di [PackageInstaller]: se va bene lo store ha solo cominciato. Dicendo di no ad Android non arriva niente. */
    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    fun restore(id: String, answer: (Int) -> Unit) = ask(PackageInstaller.EXTRA_UNARCHIVE_STATUS, PackageInstaller.UNARCHIVAL_GENERIC_ERROR, answer) {
        context.packageManager.packageInstaller.requestUnarchive(id, it)
    }

    private fun ask(extra: String, failure: Int, answer: (Int) -> Unit, request: (IntentSender) -> Unit) {
        close()
        val action = "${context.packageName}.ARCHIVE.${++count}"
        val own = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                val status = intent.getIntExtra(extra, failure)
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    val shown = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                        ?.let { runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess }
                    if (shown == true) return
                }
                close()
                answer(if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) failure else status)
            }
        }
        receiver = own
        ContextCompat.registerReceiver(context, own, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        val sender = PendingIntent.getBroadcast(context, count, Intent(action).setPackage(context.packageName), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE).intentSender
        try {
            request(sender)
        } catch (e: PackageManager.NameNotFoundException) {
            close()
            answer(failure)
        } catch (e: IOException) {
            close()
            answer(failure)
        } catch (e: RuntimeException) {
            close()
            answer(failure)
        }
    }

    /** Non aspetta più risposte. */
    fun close() {
        receiver?.let(context::unregisterReceiver)
        receiver = null
    }
}

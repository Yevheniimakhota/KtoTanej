package pl.ktotaniej.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.content.IntentCompat
import pl.ktotaniej.App

/** Wynik sesji instalacji ([UpdateInstaller]). Nie jest eksportowany – wywołuje go tylko PendingIntent aplikacji. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != UpdateInstaller.ACTION_RESULT) return
        val controller = (context.applicationContext as? App)?.updates
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // systemowe okno „Zaktualizować tę aplikację?”
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(confirm) }
                        .onFailure { controller?.onInstallResult(status, it.message) }
                }
            }
            // po udanej aktualizacji system zamyka aplikację; „Zaktualizowano do …” pokaże następny start
            PackageInstaller.STATUS_SUCCESS -> controller?.onInstallResult(status, null)
            else -> controller?.onInstallResult(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
        }
    }
}

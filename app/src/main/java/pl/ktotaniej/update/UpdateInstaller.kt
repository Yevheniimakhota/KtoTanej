package pl.ktotaniej.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Instalacja przez PackageInstaller (sesja), a nie przestarzałe ACTION_INSTALL_PACKAGE. Wynik przychodzi
 * do [InstallReceiver]; okno potwierdzenia systemu otwiera on sam (STATUS_PENDING_USER_ACTION).
 */
object UpdateInstaller {
    const val ACTION_RESULT = "pl.ktotaniej.update.INSTALL_RESULT"

    /** Android pozwala tej aplikacji instalować pakiety („Zezwalaj z tego źródła”). */
    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    /** Ustawienia systemu „Instalowanie nieznanych aplikacji” dla KtoTaniej. */
    fun permissionIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))

    suspend fun install(context: Context, file: File) = withContext(Dispatchers.IO) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
            // aktualizacja aplikacji, która sama zainstalowała poprzednią wersję – bez dodatkowego okna;
            // w innym przypadku system i tak zapyta
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val sessionId = installer.createSession(params)
        try {
            installer.openSession(sessionId).use { session ->
                session.openWrite("KtoTaniej.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val intent = Intent(context, InstallReceiver::class.java).setAction(ACTION_RESULT)
                // instalator dopisuje do intencji status – na Androidzie 12+ potrzebna zmienna PendingIntent
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val pending = PendingIntent.getBroadcast(context, sessionId, intent, flags)
                session.commit(pending.intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(sessionId) }
            throw e
        }
    }
}

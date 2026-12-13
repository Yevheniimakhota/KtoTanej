package pl.ktotaniej.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import pl.ktotaniej.App
import pl.ktotaniej.MainActivity
import pl.ktotaniej.R
import java.io.IOException

/** Sprawdzanie nowej wersji raz na dobę w tle; powiadomienie, jeśli użytkownik je włączył. */
class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? App ?: return Result.success()
        val controller = app.updates ?: return Result.success()
        val settings = app.repo.data.value.settings
        if (!settings.autoUpdateCheck) return Result.success()
        val info = try {
            controller.updater.check(force = false)
        } catch (e: IOException) {
            return Result.retry()
        }
        if (info != null && settings.updateNotifications && info.versionCode != settings.skippedUpdate &&
            controller.store.notifiedVersion != info.versionCode
        ) {
            if (UpdateNotifications.show(applicationContext, info)) controller.store.notifiedVersion = info.versionCode
        }
        return Result.success()
    }
}

object UpdateNotifications {
    private const val CHANNEL = "updates"
    private const val ID = 1001

    fun allowed(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** false – brak zgody na powiadomienia. */
    fun show(context: Context, info: UpdateInfo): Boolean {
        if (!allowed(context)) return false
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) return false
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.update_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_update)
            .setContentTitle(context.getString(R.string.update_available, info.versionName))
            .setContentText(context.getString(R.string.update_notification_text))
            .setStyle(NotificationCompat.BigTextStyle().bigText(info.notes.ifBlank { context.getString(R.string.update_notification_text) }))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        return try {
            nm.notify(ID, notification)
            true
        } catch (e: SecurityException) {
            false
        }
    }
}

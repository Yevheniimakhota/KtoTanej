package pl.ktotaniej.update

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.content.edit
import androidx.core.content.pm.PackageInfoCompat
import java.io.File

/** Pakiet i podpis z PackageManager: pobranego APK i zainstalowanej aplikacji. */
class AndroidApkInspector(private val context: Context) : ApkInspector {
    private val pm: PackageManager get() = context.packageManager

    override fun inspect(file: File): ApkMeta? {
        val info = archiveInfo(file.absolutePath) ?: return null
        return ApkMeta(info.packageName, PackageInfoCompat.getLongVersionCode(info), certs(info))
    }

    override fun installedCertSha256(): Set<String> = certs(installedInfo())

    @Suppress("DEPRECATION")
    @SuppressLint("PackageManagerGetSignatures")
    private fun archiveInfo(path: String): PackageInfo? = when {
        Build.VERSION.SDK_INT >= 33 ->
            pm.getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
        Build.VERSION.SDK_INT >= 28 -> pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES)
        else -> pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNATURES)
    }

    @Suppress("DEPRECATION")
    @SuppressLint("PackageManagerGetSignatures")
    private fun installedInfo(): PackageInfo = when {
        Build.VERSION.SDK_INT >= 33 ->
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
        Build.VERSION.SDK_INT >= 28 -> pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        else -> pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
    }

    /**
     * Certyfikaty, którymi podpisano zawartość pakietu (bez wcześniejszych kluczy z rotacji) – porównujemy
     * zbiory: aktualizacja musi mieć dokładnie ten sam podpis co zainstalowana aplikacja.
     */
    @Suppress("DEPRECATION")
    private fun certs(info: PackageInfo): Set<String> {
        val signatures: Array<Signature>? = if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.let { s -> if (s.hasMultipleSigners()) s.apkContentsSigners else s.signingCertificateHistory?.takeLast(1)?.toTypedArray() }
        } else info.signatures
        return signatures.orEmpty().map { AppUpdater.sha256(it.toByteArray()) }.toSet()
    }
}

/** Stan aktualizacji w SharedPreferences („updates”). */
class PrefsUpdateStore(context: Context) : UpdateStore {
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

    override var lastCheck: Long
        get() = prefs.getLong("lastCheck", 0)
        set(v) = prefs.edit { putLong("lastCheck", v) }
    override var cachedInfo: String?
        get() = prefs.getString("cachedInfo", null)
        set(v) = prefs.edit { putString("cachedInfo", v) }
    override var lastRunVersion: Int
        get() = prefs.getInt("lastRunVersion", 0)
        set(v) = prefs.edit { putInt("lastRunVersion", v) }
    override var notifiedVersion: Int
        get() = prefs.getInt("notifiedVersion", 0)
        set(v) = prefs.edit { putInt("notifiedVersion", v) }
}

/** Sieć bez limitu danych (zwykle Wi-Fi) – dla ustawienia „Pobieraj tylko przez Wi-Fi”. */
fun Context.isUnmeteredNetwork(): Boolean {
    val cm = getSystemService(ConnectivityManager::class.java) ?: return false
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
}

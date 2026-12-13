package pl.ktotaniej.update

import android.content.Context
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import pl.ktotaniej.BuildConfig
import pl.ktotaniej.data.Repository
import java.io.File
import java.util.concurrent.TimeUnit

/** Aktualizacje w aplikacji (null – wyłączone: wersja debug albo przyszła wersja z Google Play). */
val LocalUpdates = staticCompositionLocalOf<UpdateController?> { null }

/**
 * Aktualizacje aplikacji z GitHub Releases: sprawdzanie przy starcie i w tle, pobieranie, instalacja.
 * Tworzy go [pl.ktotaniej.App], gdy BuildConfig.SELF_UPDATE.
 */
class UpdateController(private val context: Context, client: OkHttpClient, private val repo: Repository) {
    val store = PrefsUpdateStore(context)
    val updater = AppUpdater(
        client = client,
        url = BuildConfig.UPDATE_URL,
        store = store,
        inspector = AndroidApkInspector(context),
        dir = File(context.cacheDir, "updates"),
        packageName = context.packageName,
        versionCode = BuildConfig.VERSION_CODE,
        sdk = Build.VERSION.SDK_INT,
        unmetered = { context.isUnmeteredNetwork() },
    )
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var downloadJob: Job? = null

    /** „Później”: ta wersja (versionCode) jest schowana do następnego uruchomienia aplikacji. */
    private val _postponed = MutableStateFlow(0)
    val postponed: StateFlow<Int> = _postponed.asStateFlow()

    /** Lista zmian wersji, do której właśnie zaktualizowano aplikację – pokazujemy raz. */
    private val _justUpdated = MutableStateFlow(updater.onAppStart())
    val justUpdated: StateFlow<String?> = _justUpdated.asStateFlow()

    private val _installing = MutableStateFlow(false)
    val installing: StateFlow<Boolean> = _installing.asStateFlow()

    /** Komunikat systemu po nieudanej instalacji. */
    private val _installError = MutableStateFlow<String?>(null)
    val installError: StateFlow<String?> = _installError.asStateFlow()

    /** Sprawdzanie raz na dobę w tle (WorkManager), tylko z połączeniem z siecią. */
    fun schedule(enabled: Boolean) {
        val wm = WorkManager.getInstance(context)
        if (!enabled) {
            wm.cancelUniqueWork(WORK)
            return
        }
        val request = PeriodicWorkRequestBuilder<UpdateWorker>(1, TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Start i powrót do aplikacji: po ~3 s, nie częściej niż co 6 godzin, bez blokowania interfejsu. */
    fun checkInBackground() {
        if (!repo.data.value.settings.autoUpdateCheck) return
        scope.launch {
            delay(START_DELAY_MS)
            runCatching { updater.check(force = false) }
        }
    }

    /** „Sprawdź teraz”: zawsze pobiera version.json; nowa wersja wraca na baner, nawet pominięta. */
    suspend fun checkNow(): Result<UpdateInfo?> = runCatching { updater.check(force = true) }.onSuccess { info ->
        if (info != null) {
            _postponed.value = 0
            if (repo.data.value.settings.skippedUpdate == info.versionCode) repo.updateSettings { it.copy(skippedUpdate = 0) }
        }
    }

    fun startDownload(info: UpdateInfo) {
        downloadJob?.cancel()
        _installError.value = null
        downloadJob = scope.launch { updater.download(info, repo.data.value.settings.updateWifiOnly) }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
    }

    fun postpone(info: UpdateInfo) {
        _postponed.value = info.versionCode
    }

    fun skip(info: UpdateInfo) = repo.updateSettings { it.copy(skippedUpdate = info.versionCode) }

    fun retry() = updater.resetDownload()

    fun install(file: File) {
        if (_installing.value) return
        _installing.value = true
        _installError.value = null
        scope.launch {
            runCatching { UpdateInstaller.install(context, file) }.onFailure {
                _installing.value = false
                _installError.value = it.message ?: it.javaClass.simpleName
            }
        }
    }

    /** Z [InstallReceiver]. Anulowanie przez użytkownika to nie błąd – plik zostaje, można zainstalować później. */
    fun onInstallResult(status: Int, message: String?) {
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION && message == null) return
        _installing.value = false
        if (status != PackageInstaller.STATUS_SUCCESS && status != PackageInstaller.STATUS_FAILURE_ABORTED) {
            _installError.value = message ?: "status $status"
        }
    }

    fun dismissInstallError() {
        _installError.value = null
    }

    fun dismissJustUpdated() {
        _justUpdated.value = null
    }

    companion object {
        const val WORK = "update-check"
        const val START_DELAY_MS = 3_000L
    }
}

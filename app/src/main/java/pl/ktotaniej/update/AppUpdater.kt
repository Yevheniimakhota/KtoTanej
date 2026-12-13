package pl.ktotaniej.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext
import pl.ktotaniej.util.AppClock

/** Stan aktualizacji zapisany między uruchomieniami (SharedPreferences, w testach – pamięć). */
interface UpdateStore {
    /** Kiedy ostatnio pobraliśmy version.json (ms). */
    var lastCheck: Long
    /** Treść ostatniego version.json – lista zmian po aktualizacji i baner bez ponownego pobierania. */
    var cachedInfo: String?
    /** versionCode przy poprzednim uruchomieniu – „Zaktualizowano do …” po aktualizacji. */
    var lastRunVersion: Int
    /** Wersja, o której już wysłaliśmy powiadomienie. */
    var notifiedVersion: Int
}

/** Dane pakietu APK potrzebne przed instalacją. */
data class ApkMeta(val packageName: String, val versionCode: Long, val certSha256: Set<String>)

/** Odczyt pakietu i podpisu (PackageManager; w testach – podróbka). */
interface ApkInspector {
    fun inspect(file: File): ApkMeta?

    /** SHA-256 certyfikatów podpisu zainstalowanej aplikacji. */
    fun installedCertSha256(): Set<String>
}

/** Serwer przysłał inny plik niż opisany w version.json (np. większy). */
private class BadFileException(message: String) : IOException(message)

/** Dlaczego aktualizacji nie da się pobrać albo zainstalować. */
enum class UpdateProblem { NETWORK, WIFI_ONLY, BAD_FILE, WRONG_PACKAGE, NOT_NEWER, WRONG_SIGNATURE }

sealed interface DownloadState {
    data object Idle : DownloadState
    /** [progress] 0..1 */
    data class Running(val info: UpdateInfo, val progress: Float) : DownloadState
    /** Plik sprawdzony: rozmiar, SHA-256, pakiet, wersja i podpis. */
    data class Ready(val info: UpdateInfo, val file: File) : DownloadState
    data class Failed(val info: UpdateInfo, val problem: UpdateProblem) : DownloadState
}

/**
 * Sprawdzanie, pobieranie i weryfikacja nowej wersji z GitHub Releases. Bez zależności od Androida
 * (PackageManager i sieć są wstrzykiwane), więc da się to przetestować bez telefonu i bez internetu.
 * Instalacja – [UpdateInstaller].
 */
class AppUpdater(
    private val client: OkHttpClient,
    private val url: String,
    private val store: UpdateStore,
    private val inspector: ApkInspector,
    /** cacheDir/updates – pobrane APK. */
    val dir: File,
    private val packageName: String,
    private val versionCode: Int,
    private val sdk: Int,
    private val clock: () -> Long = AppClock::millis,
    /** Czy połączenie jest bez limitu (Wi-Fi) – dla ustawienia „tylko przez Wi-Fi”. */
    private val unmetered: () -> Boolean = { true },
) {
    private val _available = MutableStateFlow(cached()?.takeIf { it.isNewerThan(versionCode, sdk) })

    /** Nowsza wersja niż zainstalowana (bez uwzględnienia „pomiń tę wersję”). */
    val available: StateFlow<UpdateInfo?> = _available.asStateFlow()

    private val _download = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val download: StateFlow<DownloadState> = _download.asStateFlow()

    private fun cached(): UpdateInfo? = store.cachedInfo?.let(UpdateInfo::parse)

    /**
     * Pobiera version.json – nie częściej niż co [CHECK_INTERVAL_MS], chyba że [force] („Sprawdź teraz”).
     * Zwraca nowszą wersję albo null. Błąd sieci – wyjątek [IOException].
     */
    suspend fun check(force: Boolean = false): UpdateInfo? {
        val now = clock()
        if (!force && store.lastCheck > 0 && now - store.lastCheck in 0 until CHECK_INTERVAL_MS) return _available.value
        val text = get(url)
        val info = UpdateInfo.parse(text) ?: throw IOException("Nieprawidłowy plik version.json")
        store.lastCheck = now
        store.cachedInfo = text
        _available.value = info.takeIf { it.isNewerThan(versionCode, sdk) }
        return _available.value
    }

    /** Baner: nowa wersja, której użytkownik nie pominął. */
    fun shouldOffer(info: UpdateInfo?, skipped: Int): Boolean =
        info != null && info.isNewerThan(versionCode, sdk) && info.versionCode != skipped

    /**
     * false – version.json podaje inny certyfikat niż zainstalowanej aplikacji: aktualizacja się nie zainstaluje
     * (od razu mówimy, co zrobić, zamiast pobierać plik). null – nie wiadomo.
     */
    fun signatureMatches(info: UpdateInfo): Boolean? {
        val expected = info.certSha256 ?: return null
        val installed = runCatching { inspector.installedCertSha256() }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        return expected in installed
    }

    /** Pobiera i sprawdza APK. Anulowanie korutyny przerywa pobieranie i usuwa niepełny plik. */
    suspend fun download(info: UpdateInfo, wifiOnly: Boolean): DownloadState {
        if (wifiOnly && !unmetered()) return fail(info, UpdateProblem.WIFI_ONLY)
        if (signatureMatches(info) == false) return fail(info, UpdateProblem.WRONG_SIGNATURE)
        val file = File(dir, "KtoTaniej-${info.versionCode}.apk")
        // już pobrany wcześniej (np. „Później” po pobraniu) – tylko sprawdzamy
        if (file.isFile && file.length() == info.size) {
            val problem = verify(file, info)
            if (problem == null) return DownloadState.Ready(info, file).also { _download.value = it }
        }
        _download.value = DownloadState.Running(info, 0f)
        val part = File(dir, file.name + ".part")
        try {
            withContext(Dispatchers.IO) {
                dir.mkdirs()
                client.newCall(Request.Builder().url(info.apkUrl).build()).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                    val body = response.body ?: throw IOException("Pusta odpowiedź")
                    body.byteStream().use { input ->
                        part.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var total = 0L
                            var shown = -1
                            while (true) {
                                coroutineContext.ensureActive()
                                val n = input.read(buffer)
                                if (n < 0) break
                                output.write(buffer, 0, n)
                                total += n
                                if (total > info.size) throw BadFileException("Plik większy niż w version.json")
                                val percent = (total * 100 / info.size).toInt()
                                if (percent != shown) {
                                    shown = percent
                                    _download.value = DownloadState.Running(info, percent / 100f)
                                }
                            }
                        }
                    }
                }
                if (!part.renameTo(file)) {
                    file.delete()
                    if (!part.renameTo(file)) throw IOException("Nie udało się zapisać pliku")
                }
            }
        } catch (e: CancellationException) {
            part.delete()
            _download.value = DownloadState.Idle
            throw e
        } catch (e: BadFileException) {
            part.delete()
            return fail(info, UpdateProblem.BAD_FILE)
        } catch (e: IOException) {
            part.delete()
            return fail(info, UpdateProblem.NETWORK)
        }
        val problem = withContext(Dispatchers.IO) { verify(file, info) }
        return if (problem == null) DownloadState.Ready(info, file).also { _download.value = it } else fail(info, problem)
    }

    /**
     * Wszystkie warunki przed instalacją: rozmiar i SHA-256 z version.json, ten sam pakiet, wyższa wersja,
     * ten sam certyfikat podpisu co zainstalowanej aplikacji. Przy błędzie plik jest usuwany.
     */
    fun verify(file: File, info: UpdateInfo): UpdateProblem? {
        val problem = when {
            !file.isFile || file.length() != info.size -> UpdateProblem.BAD_FILE
            sha256(file) != info.sha256 -> UpdateProblem.BAD_FILE
            else -> {
                val meta = runCatching { inspector.inspect(file) }.getOrNull()
                val installed = runCatching { inspector.installedCertSha256() }.getOrNull().orEmpty()
                when {
                    meta == null -> UpdateProblem.BAD_FILE
                    meta.packageName != packageName -> UpdateProblem.WRONG_PACKAGE
                    meta.versionCode <= versionCode -> UpdateProblem.NOT_NEWER
                    installed.isEmpty() || meta.certSha256 != installed -> UpdateProblem.WRONG_SIGNATURE
                    else -> null
                }
            }
        }
        if (problem != null) file.delete()
        return problem
    }

    /** Instalacja się nie udała albo użytkownik ją anulował – plik zostaje, można spróbować jeszcze raz. */
    fun resetDownload() {
        val state = _download.value
        if (state is DownloadState.Failed) _download.value = DownloadState.Idle
    }

    private fun fail(info: UpdateInfo, problem: UpdateProblem): DownloadState =
        DownloadState.Failed(info, problem).also { _download.value = it }

    /**
     * Przy starcie: jeśli wersja wzrosła od poprzedniego uruchomienia – usuwa pobrane pliki i zwraca listę
     * zmian tej wersji („” – nieznana), raz. Pierwsze uruchomienie po instalacji i zwykły start – null.
     */
    fun onAppStart(): String? {
        val previous = store.lastRunVersion
        if (previous == versionCode) return null
        store.lastRunVersion = versionCode
        if (previous == 0 || previous > versionCode) return null
        dir.deleteRecursively()
        _download.value = DownloadState.Idle
        return cached()?.takeIf { it.versionCode == versionCode }?.notes.orEmpty()
    }

    private suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        client.newCall(Request.Builder().url(url).header("Cache-Control", "no-cache").build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            r.body?.string() ?: throw IOException("Pusta odpowiedź")
        }
    }

    companion object {
        /** Przy starcie i powrocie do aplikacji – nie częściej niż co 6 godzin. */
        const val CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L

        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}

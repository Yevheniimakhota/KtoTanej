package pl.ktotaniej.data

import androidx.core.util.AtomicFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.io.File

/** Dane użytkownika w jednym pliku JSON (ceny z gazetek, porównanie, ustawienia). */
class LocalStore(private val file: File, private val scope: CoroutineScope) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }
    private val mutex = Mutex()

    /** Katalog z plikiem danych – obok trzymamy zdjęcia produktów. */
    val dir: File get() = file.absoluteFile.parentFile!!
    private val _loadFailed = MutableStateFlow(false)

    /**
     * Plik danych był uszkodzony: jego kopia leży w `data.json.broken`, a dane zaczynają się od zera.
     * Ekran główny pokazuje o tym jeden komunikat i woła [loadFailureShown].
     */
    val loadFailed: StateFlow<Boolean> = _loadFailed.asStateFlow()

    private val _data = MutableStateFlow(load())
    val data: StateFlow<AppData> = _data.asStateFlow()

    private fun load(): AppData {
        val text = try {
            file.readAtomically() ?: return AppData()
        } catch (e: Exception) {
            null
        }
        return try {
            json.decodeFromString<AppData>(text ?: error("nie da się odczytać ${file.name}"))
        } catch (e: Exception) {
            // uszkodzony plik – odkładamy go jako data.json.broken (przeniesienie nie potrzebuje miejsca na dysku,
            // w razie czego kopia) i zaczynamy od zera; przy następnym starcie komunikat już się nie pojawi
            val broken = File(file.parentFile, file.name + BROKEN_SUFFIX)
            runCatching {
                broken.delete()
                if (!file.renameTo(broken)) file.copyTo(broken, overwrite = true)
            }
            _loadFailed.value = true
            AppData()
        }
    }

    fun loadFailureShown() {
        _loadFailed.value = false
    }

    fun update(transform: (AppData) -> AppData) {
        _data.update(transform)
        scope.launch(Dispatchers.IO) { save() }
    }

    private suspend fun save() = mutex.withLock {
        file.writeAtomically(json.encodeToString(AppData.serializer(), _data.value))
    }

    companion object {
        const val BROKEN_SUFFIX = ".broken"
    }
}

/**
 * Zapis całego pliku przez [AtomicFile]: nowa treść trafia do `<plik>.new` (z fsync), potem jednym `rename`
 * zastępuje stary plik. Przerwany zapis (brak miejsca, zabicie procesu) zostawia poprzednią wersję w całości.
 */
internal fun File.writeAtomically(text: String) {
    parentFile?.mkdirs()
    val atomic = AtomicFile(this)
    val out = atomic.startWrite()
    try {
        out.write(text.toByteArray(Charsets.UTF_8))
        atomic.finishWrite(out)
    } catch (e: Throwable) {
        atomic.failWrite(out)
        throw e
    }
}

/** Odczyt pliku zapisanego przez [writeAtomically] (porzuca niedokończony zapis); null, gdy pliku nie ma. */
internal fun File.readAtomically(): String? = if (exists()) AtomicFile(this).readFully().toString(Charsets.UTF_8) else null

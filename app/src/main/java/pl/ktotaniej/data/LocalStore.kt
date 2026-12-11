package pl.ktotaniej.data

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
    private val _data = MutableStateFlow(load())
    val data: StateFlow<AppData> = _data.asStateFlow()

    private fun load(): AppData = try {
        if (file.exists()) json.decodeFromString<AppData>(file.readText()) else AppData()
    } catch (e: Exception) {
        // uszkodzony plik – zachowujemy kopię i zaczynamy od zera
        runCatching { file.copyTo(File(file.parentFile, file.name + ".broken"), overwrite = true) }
        AppData()
    }

    fun update(transform: (AppData) -> AppData) {
        _data.update(transform)
        scope.launch(Dispatchers.IO) { save() }
    }

    private suspend fun save() = mutex.withLock {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.encodeToString(AppData.serializer(), _data.value))
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }
}

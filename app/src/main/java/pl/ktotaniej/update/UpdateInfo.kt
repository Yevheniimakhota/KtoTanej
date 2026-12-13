package pl.ktotaniej.update

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Opis wydania z pliku version.json dołączanego przez CI do każdego wydania w GitHub Releases
 * (.github/workflows/build.yml). Nieznane pola pomijamy, brakujące nieobowiązkowe mają wartości domyślne.
 */
@Serializable
data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    /** SHA-256 pliku APK (małe litery, bez dwukropków). */
    val sha256: String,
    /** Rozmiar pliku APK w bajtach. */
    val size: Long,
    val minSdk: Int = 1,
    /** SHA-256 certyfikatu podpisu (z apksigner) – wcześniejsze ostrzeżenie o innym kluczu. */
    val certSha256: String? = null,
    /** Lista zmian („- Poprawka …”, jedna na wiersz). */
    val notes: String = "",
) {
    /** Nowsza od zainstalowanej wersji [installed] i działa na tym Androidzie ([sdk]). */
    fun isNewerThan(installed: Int, sdk: Int): Boolean = versionCode > installed && minSdk <= sdk

    companion object {
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
        private val HEX64 = Regex("[0-9a-f]{64}")

        /** null, gdy plik jest uszkodzony albo brakuje w nim pól potrzebnych do bezpiecznej instalacji. */
        fun parse(text: String): UpdateInfo? {
            val info = runCatching { json.decodeFromString(serializer(), text) }.getOrNull() ?: return null
            val normalized = info.copy(
                sha256 = info.sha256.normalizedHex(),
                certSha256 = info.certSha256?.normalizedHex()?.takeIf { it.isNotEmpty() },
                notes = info.notes.trim(),
            )
            return normalized.takeIf {
                it.versionCode > 0 && it.versionName.isNotBlank() && it.apkUrl.startsWith("https://") &&
                    HEX64.matches(it.sha256) && it.size > 0 && (it.certSha256 == null || HEX64.matches(it.certSha256))
            }
        }

        /** „AB:CD:…” z apksigner i „abcd…” z sha256sum – ten sam zapis. */
        fun String.normalizedHex(): String = lowercase().filter { it.isLetterOrDigit() }
    }
}

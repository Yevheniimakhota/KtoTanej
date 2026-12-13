package pl.ktotaniej.data

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Zdjęcia produktów zrobione przez użytkownika: pliki w katalogu images/ i wpisy w [AppData.productImages]. */
class ProductImages(private val local: LocalStore) {
    val files = ImageFiles(File(local.dir, "images"))

    /** Plik ze zdjęciem zrobionym przez użytkownika (ma pierwszeństwo przed zdjęciem z bazy). */
    fun userImage(key: String, d: AppData = local.data.value): File? = d.productImages[key]?.let(files::file)

    suspend fun set(key: String, bitmap: Bitmap) {
        val name = files.save(bitmap)
        val old = local.data.value.productImages[key]
        local.update { d -> d.copy(productImages = d.productImages + (key to name)) }
        if (old != null && old != name) withContext(Dispatchers.IO) { files.delete(old) }
    }

    fun remove(key: String) {
        val old = local.data.value.productImages[key] ?: return
        local.update { d -> d.copy(productImages = d.productImages - key) }
        files.delete(old)
    }

    /** Sprzątanie przy starcie: pliki bez wpisu w danych. */
    fun cleanup() = files.deleteAllExcept(local.data.value.productImages.values.toSet())
}

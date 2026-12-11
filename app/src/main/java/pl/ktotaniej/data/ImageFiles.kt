package pl.ktotaniej.data

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import pl.ktotaniej.util.Images
import java.io.File
import java.util.UUID

/** Zdjęcia produktów zrobione przez użytkownika – pliki JPEG w jednym katalogu. */
class ImageFiles(val dir: File) {

    fun file(name: String): File = File(dir, name)

    /** Zapisuje zdjęcie (zmniejszone do [MAX_SIDE]) pod nową, unikalną nazwą i ją zwraca. */
    suspend fun save(bitmap: Bitmap): String = withContext(Dispatchers.IO) {
        dir.mkdirs()
        val name = "p_" + UUID.randomUUID().toString().replace("-", "").take(16) + ".jpg"
        val tmp = File(dir, "$name.tmp")
        tmp.outputStream().use { Images.scaleDown(bitmap, MAX_SIDE).compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }
        if (!tmp.renameTo(File(dir, name))) {
            tmp.delete()
            error("Cannot save image")
        }
        name
    }

    fun delete(name: String) {
        File(dir, name).delete()
    }

    /** Usuwa pliki, do których nic już nie prowadzi (np. zdjęcie dodane, a cena niezapisana). */
    fun deleteAllExcept(keep: Set<String>) {
        dir.listFiles()?.forEach { if (it.name !in keep) it.delete() }
    }

    companion object {
        const val MAX_SIDE = 800
        private const val QUALITY = 88
    }
}

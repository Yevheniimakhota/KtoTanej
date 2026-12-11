package pl.ktotaniej.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import pl.ktotaniej.util.Images
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class OcrBlock(val text: String, val box: Rect)

data class OcrResult(val bitmap: Bitmap, val blocks: List<OcrBlock>) {
    val fullText: String get() = blocks.joinToString("\n") { it.text }
}

/** Rozpoznawanie tekstu ze zdjęcia gazetki (ML Kit, działa offline). */
object TextRecognizer {

    private const val MAX_SIDE = 2400

    suspend fun recognize(context: Context, uri: Uri): OcrResult {
        val bitmap = withContext(Dispatchers.IO) { Images.decode(context, uri, MAX_SIDE) }
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val text = recognizer.process(InputImage.fromBitmap(bitmap, 0)).await()
            val blocks = text.textBlocks.mapNotNull { b -> b.boundingBox?.let { OcrBlock(b.text, it) } }
            return OcrResult(bitmap, blocks)
        } finally {
            recognizer.close()
        }
    }
}

suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { cont.resume(it) }
    addOnFailureListener { cont.resumeWithException(it) }
    addOnCanceledListener { cont.cancel() }
}

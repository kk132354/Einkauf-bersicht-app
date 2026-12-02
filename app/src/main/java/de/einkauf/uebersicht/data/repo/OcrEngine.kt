package de.einkauf.uebersicht.data.repo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** OCR mit ML Kit (Text-Erkennung läuft vollständig auf dem Gerät, keine Datenübertragung). PDFs werden seitenweise gerendert. */
class MlKitTextEngine(private val context: Context) : TextExtractionEngine {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    private suspend fun recognize(bitmap: Bitmap): Pair<String, List<Float>> = suspendCancellableCoroutine { cont ->
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { t ->
                val confs = t.textBlocks.flatMap { b -> b.lines.map { it.confidence } }
                cont.resume(t.text to confs)
            }
            .addOnFailureListener { cont.resumeWithException(it) }
    }

    private fun decode(file: File, maxSide: Int = 2600): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSide) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    override suspend fun extract(file: File, mime: String): OcrOutput = withContext(Dispatchers.Default) {
        when {
            mime.startsWith("text/") -> OcrOutput(file.readText(), null)
            mime.startsWith("image/") -> {
                val bmp = decode(file) ?: return@withContext OcrOutput("", null)
                val (t, c) = recognize(bmp)
                bmp.recycle()
                OcrOutput(t, c.takeIf { it.isNotEmpty() }?.average()?.toFloat())
            }
            mime == "application/pdf" || file.extension.equals("pdf", true) -> {
                val texts = mutableListOf<String>(); val confs = mutableListOf<Float>()
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { r ->
                        for (i in 0 until minOf(r.pageCount, 10)) {
                            r.openPage(i).use { page ->
                                val scale = 1600f / page.width
                                val bmp = Bitmap.createBitmap(1600, (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                                Canvas(bmp).drawColor(Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                val (t, c) = recognize(bmp)
                                texts += t; confs += c; bmp.recycle()
                            }
                        }
                    }
                }
                OcrOutput(texts.joinToString("\n"), confs.takeIf { it.isNotEmpty() }?.average()?.toFloat())
            }
            else -> OcrOutput("", null)
        }
    }
}

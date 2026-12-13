package com.sigmoid1723.bookreader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.MlKit
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.File
import java.io.IOException
import java.util.concurrent.ExecutionException
import kotlin.math.ceil

internal object PdfOcr {
    // Imported file paths are content-addressed. Share recent results between narration and the reader.
    private val pages = LruCache<Pair<File, Int>, PdfPageText>(8)
    // Reuse one on-device recognizer across pages instead of reloading the native pipeline per page.
    private var recognizer: TextRecognizer? = null

    // Runs on the IO dispatcher. Serialize recognition to keep only one OCR bitmap in memory.
    @Synchronized
    fun layout(context: Context, file: File, pdf: PDDocument, index: Int): PdfPageText {
        val key = file to index
        pages.get(key)?.let { return it }
        val client = recognizer ?: run {
            MlKit.initialize(context.applicationContext)
            TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also { recognizer = it }
        }
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = try {
            PdfRenderer(descriptor)
        } catch (e: Exception) {
            descriptor.close()
            throw e
        }
        val bitmap = renderer.use { r ->
            r.openPage(index).use { page ->
                val scale = minOf(2.5f, 2048f / maxOf(page.width, page.height).coerceAtLeast(1))
                val width = ceil(page.width * scale).toInt().coerceAtLeast(1)
                val height = ceil(page.height * scale).toInt().coerceAtLeast(1)
                Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
                    eraseColor(Color.WHITE)
                    val transform = Matrix().apply { setScale(scale, scale) }
                    page.render(this, null, transform, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }
        try {
            val result = Tasks.await(client.process(InputImage.fromBitmap(bitmap, 0)))
            return pageText(result, bitmap.width, bitmap.height, pdf.documentCatalog.language)
                .also { pages.put(key, it) }
        } catch (e: ExecutionException) {
            throw IOException("Could not recognize text on PDF page ${index + 1}.", e.cause)
        } finally {
            bitmap.recycle()
        }
    }

    private fun pageText(result: Text, width: Int, height: Int, language: String?): PdfPageText {
        val text = StringBuilder()
        val bounds = mutableListOf<Pair<IntRange, RectF>>()
        for (block in result.textBlocks) {
            for ((index, line) in block.lines.withIndex()) {
                if (index > 0) text.append(' ')
                val start = text.length
                text.append(line.text)
                var offset = 0
                for (word in line.elements) {
                    val found = line.text.indexOf(word.text, offset)
                    if (found < 0) continue
                    offset = found + word.text.length
                    word.boundingBox?.let { box ->
                        bounds.add((start + found until start + offset) to RectF(
                            box.left.toFloat() / width, box.top.toFloat() / height,
                            box.right.toFloat() / width, box.bottom.toFloat() / height
                        ))
                    }
                }
            }
            text.append('\n')
        }
        return PdfPageText(text.toString(), bounds, language)
    }
}

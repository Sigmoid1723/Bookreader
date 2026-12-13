package com.sigmoid1723.bookreader

import android.content.ContextWrapper
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlin.system.measureNanoTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** Reproducible local benchmark. Timings are informational, never a pass/fail threshold. */
class ImportBenchmark {
    @Test fun importComic() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext
        val root = File(app.cacheDir, "benchmark-${System.nanoTime()}").apply { mkdirs() }
        val context = object : ContextWrapper(app) {
            override fun getFilesDir() = root
            override fun getCacheDir() = root
        }
        val db = Room.inMemoryDatabaseBuilder(app, LibraryDatabase::class.java).build()
        try {
            val library = Library(context, db.books(), db)
            val random = Random(42)
            val bitmap = Bitmap.createBitmap(IntArray(384 * 512) { random.nextInt() or 0xff000000.toInt() },
                384, 512, Bitmap.Config.ARGB_8888)
            val page = ByteArrayOutputStream().apply {
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 80, this))
            }.toByteArray()
            bitmap.recycle()
            val source = File(root, "fixture.cbz")
            ZipOutputStream(source.outputStream().buffered()).use { zip ->
                zip.setLevel(0)
                repeat(100) {
                    zip.putNextEntry(ZipEntry("page$it.jpg"))
                    zip.write(page)
                    zip.closeEntry()
                }
            }
            val times = mutableListOf<Long>()
            repeat(8) { trial ->
                // A different ZIP trailer bypasses duplicate detection without changing the pages.
                source.appendBytes(byteArrayOf(trial.toByte()))
                lateinit var entry: Book
                val elapsed = measureNanoTime { entry = library.import(Uri.fromFile(source)) }
                assertEquals("CBZ", entry.format)
                if (trial > 0) times.add(elapsed / 1_000_000)
                library.file(entry).delete()
                library.publicationFile(entry).delete()
            }
            instrumentation.sendStatus(2, Bundle().apply {
                putString("stream", "100 pages, ${source.length()} bytes. Import ms $times, median ${times.sorted()[3]}\n")
            })
        } finally {
            db.close()
            root.deleteRecursively()
        }
    }
}

package com.sigmoid1723.bookreader

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PlainTextTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BookreaderApp

    @Test fun readsUtf16WithEitherByteOrder() {
        val text = "夜の本 😀"
        for (charset in listOf(Charsets.UTF_16LE, Charsets.UTF_16BE)) {
            val source = File.createTempFile("text-", ".TXT", app.cacheDir)
            val rendered = File.createTempFile("rendered-", ".epub", app.cacheDir)
            try {
                source.writeBytes(("\uFEFF" + text).toByteArray(charset))
                PlainText.writePublication(source, rendered, Book("sample", "Sample", "", "TXT", 0))
                ZipFile(rendered).use { epub ->
                    val page = epub.getInputStream(epub.getEntry("part1.xhtml")).bufferedReader().use { it.readText() }
                    assertTrue(page.contains("<p>$text</p>"))
                }
            } finally {
                source.delete()
                rendered.delete()
            }
        }
    }

    @Test fun rejectsBlankBinaryAndMalformedText() {
        val source = File.createTempFile("unreadable-", ".txt", app.cacheDir)
        try {
            for (bytes in listOf("  \n".toByteArray(), byteArrayOf(65, 0, 66), byteArrayOf(65, 0xc3.toByte()))) {
                source.writeBytes(bytes)
                assertThrows(IOException::class.java) { runBlocking { app.library.import(Uri.fromFile(source)) } }
            }
        } finally {
            source.delete()
        }
    }
}

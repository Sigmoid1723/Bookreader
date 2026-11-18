package com.sigmoid1723.bookreader

import android.content.*
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

@SdkSuppress(minSdkVersion = 29)
class StreamImportTest {
    @Test fun nonSeekablePdfWithNoNameCanBeReadOffline() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BookreaderApp
        val bytes = ByteArrayOutputStream()
        val document = PdfDocument()
        try {
            val page = document.startPage(PdfDocument.PageInfo.Builder(320, 480, 1).create())
            page.canvas.drawText("Stream ${System.nanoTime()}", 15f, 60f, Paint())
            document.finishPage(page)
            document.writeTo(bytes)
        } finally {
            document.close()
        }

        val provider = object : ContentProvider() {
            override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
                val (read, write) = ParcelFileDescriptor.createPipe()
                thread { ParcelFileDescriptor.AutoCloseOutputStream(write).use { bytes.writeTo(it) } }
                return read
            }
            override fun onCreate() = true
            override fun getType(uri: Uri) = "application/pdf"
            override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?,
                sortOrder: String?): Cursor = throw UnsupportedOperationException()
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
        }
        val authority = "bookreader.test.stream"
        provider.attachInfo(app, ProviderInfo().apply { this.authority = authority })
        val wrapped = ContentResolver.wrap(provider)
        val context = object : ContextWrapper(app) {
            override fun getContentResolver() = wrapped
        }
        val library = Library(context, app.library.books)
        runBlocking {
            val book = library.import(Uri.parse("content://$authority/1"))
            assertEquals("Untitled", book.title)
            val offline = app.library.open(app.library.file(book))
            try {
                assertEquals(1, offline.metadata.numberOfPages)
            } finally {
                offline.close()
            }
        }
    }
}

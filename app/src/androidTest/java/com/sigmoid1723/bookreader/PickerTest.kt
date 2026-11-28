package com.sigmoid1723.bookreader

import android.content.ContentValues
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject
import androidx.test.uiautomator.UiSelector
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class PickerTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)

    @Test fun pickScannedPdfAndResumeFromOfflineShelf() {
        val name = "Bookreader-scan-${System.nanoTime()}.pdf"
        val resolver = instrumentation.targetContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val source = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
        try {
            instrumentation.context.assets.open("scan.pdf").use { input ->
                requireNotNull(resolver.openOutputStream(source)).use { input.copyTo(it) }
            }
            resolver.update(source, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)

            ActivityScenario.launch(MainActivity::class.java).use {
                pickDownload(name)

                // Re-importing this fixture on a phone can restore an earlier test's saved page.
                check(device.findObject(UiSelector().descriptionStartsWith("PDF page ")).waitForExists(15_000))
                revealReaderControls(device)
                val pageCounter = device.findObject(UiSelector().textMatches("[1-3] / 3"))
                check(pageCounter.waitForExists(15_000)) { "The scanned PDF did not open." }
                pageCounter.click()
                val field = device.findObject(UiSelector().className("android.widget.EditText"))
                assertTrue(field.setText("3"))
                text("Go").click()
                text("3 / 3")
                val percentage = UiSelector().packageName(instrumentation.targetContext.packageName).text("100%")
                assertTrue(device.findObject(percentage).waitForExists(10_000))
                assertFalse(device.findObject(UiSelector().text("Previous")).exists())
                assertFalse(device.findObject(UiSelector().text("Next")).exists())
                device.pressBack()
                text("Import book")
                assertTrue(resolver.delete(source, null, null) > 0)
                openShelfBook("Scanned sample")
                check(device.findObject(UiSelector().descriptionStartsWith("PDF page ")).waitForExists(15_000))
                revealReaderControls(device)
                text("3 / 3")
                device.pressBack()
            }
        } finally {
            resolver.delete(source, null, null)
        }
    }

    @Test fun pickPlainTextAndResumeAfterSourceDeletion() {
        val app = instrumentation.targetContext.applicationContext as BookreaderApp
        val title = "Walking notes ${System.nanoTime()}"
        val name = "$title.txt"
        val firstLine = "Café <map> & नदी"
        val lastLine = "The trail ends here."
        val contents = buildString {
            append("\uFEFF$firstLine\r\n$title\r\n\r\n")
            while (length < 33_000) append("Along the trail, the river bends. ")
            append("\r\n$lastLine")
        }.toByteArray()
        val id = MessageDigest.getInstance("SHA-256").digest(contents).joinToString("") { "%02x".format(it) }
        val resolver = app.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val source = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
        try {
            requireNotNull(resolver.openOutputStream(source)).use { it.write(contents) }
            resolver.update(source, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            ActivityScenario.launch(MainActivity::class.java).use {
                pickDownload(name)
                text(firstLine)
                val book = requireNotNull(runBlocking { app.library.books.find(id) })
                assertEquals("TXT", book.format)
                assertEquals(title, book.title)
                assertArrayEquals(contents, app.library.file(book).readBytes())
                revealReaderControls(device)
                text("Chapters").click()
                text("Section 2").click()
                text(lastLine)
                device.pressBack()
                text("Import book")
                assertTrue(resolver.delete(source, null, null) > 0)
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                openShelfBook(title)
                text(lastLine)
                revealReaderControls(device)
                device.pressBack()
            }
        } finally {
            resolver.delete(source, null, null)
            runBlocking { app.library.removeFromShelf(setOf(id)) }
        }
    }

    private fun pickDownload(name: String) {
        text("Import book").click()
        val recent = device.findObject(UiSelector().text(name))
        if (recent.waitForExists(4_000)) {
            recent.click()
        } else {
            device.findObject(UiSelector().description("Show roots")).click()
            device.waitForIdle()
            val downloads = device.findObject(UiSelector().textMatches("Downloads?"))
            check(downloads.waitForExists(15_000)) { "The system picker's download folder was unavailable." }
            downloads.click()
            text(name).click()
        }
    }

    private fun openShelfBook(title: String) {
        fun findRow(node: AccessibilityNodeInfo?, row: AccessibilityNodeInfo? = null): AccessibilityNodeInfo? {
            if (node == null) return null
            val clickable = if (node.isClickable) node else row
            if (node.text?.toString() == title) return clickable
            for (index in 0 until node.childCount) {
                findRow(node.getChild(index), clickable)?.let { return it }
            }
            return null
        }
        val shelf = device.findObject(UiSelector().scrollable(true))
        val deadline = SystemClock.elapsedRealtime() + 30_000
        do {
            val row = findRow(instrumentation.uiAutomation.rootInActiveWindow)
            if (row?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return
            val area = shelf.visibleBounds
            device.swipe(area.centerX(), area.bottom - area.height() / 5,
                area.centerX(), area.top + area.height() / 5, 85)
            device.waitForIdle()
        } while (SystemClock.elapsedRealtime() < deadline)
        error("Could not open '$title' on the library shelf.")
    }

    private fun text(label: String): UiObject {
        val target = device.findObject(UiSelector().text(label))
        check(target.waitForExists(15_000)) { "Could not find '$label' in ${device.currentPackageName}." }
        return target
    }
}

package com.sigmoid1723.bookreader

import android.content.ContentValues
import android.os.Environment
import android.provider.MediaStore
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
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
                text("Import book").click()
                val recent = device.wait(Until.findObject(By.text(name)), 4_000)
                if (recent != null) {
                    recent.click()
                } else {
                    requireNotNull(device.wait(Until.findObject(By.desc("Show roots")), 10_000)).click()
                    text("Downloads").click()
                    text(name).click()
                }

                text("1 / 3").click()
                val field = requireNotNull(device.wait(Until.findObject(By.clazz("android.widget.EditText")), 10_000))
                field.text = "3"
                text("Go").click()
                text("3 / 3")
                text("Previous").click()
                text("2 / 3")
                text("Next").click()
                text("3 / 3")
                text("Library").click()
                text("Import book")
                assertTrue(resolver.delete(source, null, null) > 0)
                text("Scanned sample").click()
                text("3 / 3")
                text("Library").click()
            }
        } finally {
            resolver.delete(source, null, null)
        }
    }

    private fun text(label: String): UiObject2 =
        requireNotNull(device.wait(Until.findObject(By.text(label)), 15_000)) {
            "Could not find '$label' in ${device.currentPackageName}."
        }
}

package com.sigmoid1723.bookreader

import android.graphics.Rect
import android.os.SystemClock
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertTrue

internal fun revealReaderControls(device: UiDevice) {
    val controls = By.desc("Read aloud")
    if (device.hasObject(controls)) return
    device.wait(Until.findObject(By.text("Got it")), 2_000)?.click()
    device.pressBack()
    assertTrue(device.wait(Until.hasObject(controls), 10_000))
}

private fun openAppearanceDialog(device: UiDevice) {
    revealReaderControls(device)
    requireNotNull(device.wait(Until.findObject(By.text("Appearance")), 15_000)).click()
    requireNotNull(device.wait(Until.findObject(By.text("Apply")), 15_000)) {
        "Appearance dialog did not open"
    }
}

internal fun findInAppearance(device: UiDevice, label: String, longSwipe: Boolean = false): UiObject2 =
    findInAppearance(device, By.text(label), longSwipe)

private fun appearanceScrollBounds(device: UiDevice): Rect {
    fun find(): UiObject2? {
        device.findObject(By.scrollable(true).hasDescendant(By.text("Theme")))?.let { return it }
        val scrollables = device.findObjects(By.scrollable(true))
            .filter { runCatching { it.className }.getOrNull() != "android.webkit.WebView" }
        val displayWidth = device.displayWidth
        return scrollables.firstOrNull { node ->
            runCatching { node.visibleBounds }.getOrNull()
                ?.let { b -> b.left > 0 && b.right < displayWidth && b.height() > 0 } == true
        } ?: scrollables.firstOrNull()
    }
    val deadline = SystemClock.elapsedRealtime() + 10_000
    while (true) {
        find()?.let { node ->
            runCatching { node.visibleBounds }.getOrNull()?.takeIf { it.height() > 0 }?.let { return it }
        }
        if (SystemClock.elapsedRealtime() >= deadline) {
            error("Missing scrollable Appearance container")
        }
        SystemClock.sleep(100)
    }
}

internal fun findInAppearance(device: UiDevice, target: BySelector, longSwipe: Boolean = false): UiObject2 {
    device.findObject(target)?.let { return it }
    val bounds = appearanceScrollBounds(device)
    val cx = bounds.centerX()
    // Overlap consecutive drags so narrow controls (e.g. 42dp segmented rows) cannot be skipped.
    val lowY = bounds.top + (bounds.height() * 0.72f).toInt()
    val highY = bounds.top + (bounds.height() * 0.38f).toInt()
    for ((from, to) in listOf(lowY to highY, highY to lowY)) {
        repeat(16) {
            device.drag(cx, from, cx, to, 45)
            device.waitForIdle(1_000)
            device.findObject(target)?.let { return it }
        }
    }
    return requireNotNull(device.wait(Until.findObject(target), 15_000)) { "Missing $target" }
}

internal fun selectReadingFont(device: UiDevice, font: ReadingFont) {
    openAppearanceDialog(device)
    findInAppearance(device, font.label).click()
    requireNotNull(device.wait(Until.findObject(By.text("Apply")), 15_000)).click()
}

internal fun selectPageTone(device: UiDevice, tone: PageTone) {
    openAppearanceDialog(device)
    findInAppearance(device, By.desc("Page tone: ${tone.label}")).click()
    requireNotNull(device.wait(Until.findObject(By.text("Apply")), 15_000)).click()
}

internal fun selectTypography(
    device: UiDevice,
    font: ReadingFont? = null,
    lineSpacing: LineSpacing? = null,
    pageMargins: PageMargins? = null,
) {
    openAppearanceDialog(device)
    font?.let { findInAppearance(device, it.label).click() }
    lineSpacing?.let { findInAppearance(device, it.label, longSwipe = true).click() }
    pageMargins?.let { findInAppearance(device, it.label, longSwipe = true).click() }
    requireNotNull(device.wait(Until.findObject(By.text("Apply")), 15_000)).click()
}

package com.sigmoid1723.bookreader

import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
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

internal fun findInAppearance(device: UiDevice, label: String, longSwipe: Boolean = false): androidx.test.uiautomator.UiObject2 =
    findInAppearance(device, By.text(label), longSwipe)

internal fun findInAppearance(device: UiDevice, target: BySelector, longSwipe: Boolean = false): androidx.test.uiautomator.UiObject2 {
    if (!device.hasObject(target)) {
        val scroller = requireNotNull(
            device.wait(Until.findObject(By.scrollable(true).hasDescendant(By.text("Theme"))), 5_000)
                ?: device.wait(Until.findObject(By.scrollable(true)), 10_000),
        ) { "Missing scrollable Appearance container" }
        val bounds = scroller.visibleBounds
        val cx = bounds.centerX()
        // Use shorter steps for individual font rows and longer ones to get past the font list.
        val lowY = bounds.top + (bounds.height() * (if (longSwipe) 0.82f else 0.72f)).toInt()
        val highY = bounds.top + (bounds.height() * (if (longSwipe) 0.22f else 0.36f)).toInt()
        for ((from, to) in listOf(lowY to highY, highY to lowY)) {
            repeat(12) {
                device.drag(cx, from, cx, to, 30)
                device.waitForIdle(2_000)
                device.findObject(target)?.let { return it }
            }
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

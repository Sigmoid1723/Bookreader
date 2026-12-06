package com.sigmoid1723.bookreader

import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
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

internal fun selectReadingFont(device: UiDevice, font: ReadingFont) {
    revealReaderControls(device)
    requireNotNull(device.wait(Until.findObject(By.text("Appearance")), 15_000)).click()
    val choice = By.text(font.label)
    if (!device.hasObject(choice)) {
        requireNotNull(device.wait(Until.findObject(By.scrollable(true)), 15_000)).scroll(Direction.DOWN, .6f)
    }
    requireNotNull(device.wait(Until.findObject(choice), 15_000)).click()
    requireNotNull(device.wait(Until.findObject(By.text("Apply")), 15_000)).click()
}

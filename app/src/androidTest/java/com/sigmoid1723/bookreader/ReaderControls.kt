package com.sigmoid1723.bookreader

import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertTrue

internal fun revealReaderControls(device: UiDevice) {
    val controls = By.text("Read aloud")
    if (device.hasObject(controls)) return
    device.wait(Until.findObject(By.text("Got it")), 2_000)?.click()
    device.pressBack()
    assertTrue(device.wait(Until.hasObject(controls), 10_000))
}

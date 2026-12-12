package com.sigmoid1723.bookreader

import android.graphics.Rect
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.util.concurrent.ConcurrentLinkedQueue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi

@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalReadiumApi::class)
class ReadingTrayTest {
    @Test
    fun narrowCardsKeepLongChapterActionsSeparate() {
        val saved = SavedListeningTarget(
            PdfSpeech.locator(3), "Chapter 14 · The long journey through the mountains and into the valley",
        )
        val appearance = Appearance(theme = DisplayMode.DARK, accent = Accent.OLIVE, secondary = Accent.OLIVE)
        val taps = ConcurrentLinkedQueue<String>()
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        fun button(name: String) = checkNotNull(device.wait(Until.findObject(By.desc(name)), 10_000)) { name }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    BookreaderTheme(appearance) {
                        Column(
                            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.readerBarSurface)
                                .padding(top = 48.dp),
                        ) {
                            Column(Modifier.width(280.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                ResumeListeningChip(saved) { taps.add("resume") }
                                JumpReturnPill(
                                    saved.locationLabel,
                                    onReturn = { taps.add("return") },
                                    onDismiss = { taps.add("dismiss") },
                                )
                                BackToPlayingPill(paused = true) { taps.add("listen") }
                                Accent.entries.forEachIndexed { index, accent ->
                                    BookreaderTheme(appearance.copy(accent = accent, secondary = accent)) {
                                        ResumeListeningChip(saved.copy(locationLabel = "Chapter ${index + 1}")) {
                                            taps.add(accent.name)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            button(saved.contentDescription).click()
            val back = button("Return to ${saved.locationLabel}")
            val dismiss = button("Dismiss return button")
            val backBounds = back.visibleBounds
            val dismissBounds = dismiss.visibleBounds
            assertFalse("Return $backBounds and Dismiss $dismissBounds overlap", Rect.intersects(backBounds, dismissBounds))
            back.click()
            dismiss.click()
            button("Back to listening").click()
            button("Resume read aloud from Chapter 1").click()
            device.waitForIdle()
            assertEquals(listOf("resume", "return", "dismiss", "listen", Accent.entries.first().name), taps.toList())
        }
    }
}

package com.sigmoid1723.bookreader

import android.speech.tts.Voice
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SpeechVoicesTest {
    @Test fun matchingRegionThenQualityDeterminesTheRecommendedVoice() {
        val local = (1..5).map { voice("voice-$it", Locale.US, it * 100) } +
            voice("voice-6", Locale.US, Voice.QUALITY_VERY_HIGH, Voice.LATENCY_LOW)
        val voices = local + listOf(
            voice("voice-6", Locale.US, Voice.QUALITY_VERY_HIGH),
            voice("british", Locale.UK, 500),
            voice("french", Locale.FRANCE, 500),
        )

        assertEquals(local.reversed().take(5), recommendedSpeechVoices(voices, Locale.US))
        assertEquals(local.reversed().take(4) + local.first(), recommendedSpeechVoices(voices, Locale.US, local.first().name))
        assertEquals("british", recommendedSpeechVoices(voices, Locale.UK).first().name)
        assertTrue(recommendedSpeechVoices(voices, Locale.JAPAN).isEmpty())
    }

    private fun voice(name: String, locale: Locale, quality: Int, latency: Int = Voice.LATENCY_NORMAL) =
        Voice(name, locale, quality, latency, false, emptySet())
}

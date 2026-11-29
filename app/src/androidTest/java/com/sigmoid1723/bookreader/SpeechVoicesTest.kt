package com.sigmoid1723.bookreader

import android.speech.tts.Voice
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SpeechVoicesTest {
    @Test fun matchingRegionThenQualityDeterminesTheRecommendedVoice() {
        val local = (1..5).map { voice("voice-$it", Locale.US, it * 100) } +
            voice("voice-6", Locale.US, Voice.QUALITY_VERY_HIGH, Voice.LATENCY_LOW)
        val british = voice("british", Locale.UK, Voice.QUALITY_VERY_HIGH)
        val voices = local + listOf(
            voice("voice-6", Locale.US, Voice.QUALITY_VERY_HIGH),
            british,
            voice("french", Locale.FRANCE, 500),
        )

        assertEquals(local.reversed() + british, rankedSpeechVoices(voices, Locale.US))
        assertEquals("british", rankedSpeechVoices(voices, Locale.UK).first().name)
        assertTrue(rankedSpeechVoices(voices, Locale.JAPAN).isEmpty())
    }

    @Test fun installedEngineProducesAudioForComparison() = runBlocking(Dispatchers.Main) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val samples = withSpeechEngine(context) { engine ->
            rankedSpeechVoices(engine.installedSpeechVoices(), Locale.US).take(SPEECH_VOICE_LIMIT)
                .mapNotNull { engine.speechFingerprint(context, it) }
        }
        assertNotNull("The Android speech engine did not initialize", samples)
        assertTrue("The installed English voices did not return audio for the sample", !samples.isNullOrEmpty())
        println("Compared ${samples.orEmpty().size} offline voice samples with ${samples.orEmpty().distinct().size} distinct results")
    }

    @Test fun duplicateAudioUsesTheHigherRankedVoiceAndFillsTheList() = runBlocking {
        val ranked = (1..8).map { voice("voice-$it", Locale.US, Voice.QUALITY_NORMAL) }
        val first = ranked.first()
        val duplicate = ranked[2]
        val savedDuplicate = ranked.last()
        val savedDistinct = ranked[6]
        val fingerprints = mapOf(duplicate to first.name, savedDuplicate to first.name)
        val expected = listOf(first, ranked[1], ranked[3], ranked[4], ranked[5])

        val choices = distinctSpeechVoices(ranked, savedDuplicate.name) { fingerprints[it] ?: it.name }
        assertEquals(expected, choices.voices)
        assertEquals(first, choices.selected)

        val custom = distinctSpeechVoices(ranked, savedDistinct.name) { fingerprints[it] ?: it.name }
        assertEquals(expected.take(4) + savedDistinct, custom.voices)
        assertEquals(savedDistinct, custom.selected)
    }

    private fun voice(name: String, locale: Locale, quality: Int, latency: Int = Voice.LATENCY_NORMAL) =
        Voice(name, locale, quality, latency, false, emptySet())
}

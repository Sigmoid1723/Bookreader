package com.sigmoid1723.bookreader

import android.speech.tts.Voice
import android.util.Log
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
            val installed = engine.installedSpeechVoices()
            val catalog = speechVoiceCatalog(installed, Locale.US)
            assertEquals(installed.map { it.name }.toSet(), catalog.map { it.name }.toSet())
            Log.i("BookreaderVoiceTest", "Android reported ${catalog.size} installed offline voices")
            rankedSpeechVoices(installed, Locale.US).take(3)
                .mapNotNull { engine.speechFingerprint(context, it) }
        }
        assertNotNull("The Android speech engine did not initialize", samples)
        assertTrue("The installed English voices did not return audio for the sample", !samples.isNullOrEmpty())
    }

    @Test fun catalogIncludesEveryLanguageAndPrefersUsEnglishForEnglishBooks() {
        val british = voice("british", Locale.UK, Voice.QUALITY_VERY_HIGH)
        val french = voice("french", Locale.FRANCE, Voice.QUALITY_VERY_HIGH)
        val american = (1..6).map { voice("us-$it", Locale.US, Voice.QUALITY_NORMAL) }
        val all = listOf(french, british) + american
        assertEquals(american + british + french, speechVoiceCatalog(all, Locale.UK))
        assertEquals(french, speechVoiceCatalog(all, Locale.FRANCE).first())
        assertTrue(speechVoiceLanguageOverride(Locale.US, Locale.FRANCE))
        assertTrue(!speechVoiceLanguageOverride(Locale.UK, Locale.US))
    }

    @Test fun confirmedDuplicatesShareOneEntryWithoutHidingUncheckedVoices() {
        val ranked = (1..8).map { voice("voice-$it", Locale.US, Voice.QUALITY_NORMAL) }
        val first = ranked.first()
        val duplicate = ranked[2]
        val savedDuplicate = ranked.last()
        val fingerprints = mapOf(first.name to "sample", duplicate.name to "sample", savedDuplicate.name to "sample")

        assertEquals(ranked, distinctSpeechVoices(ranked, savedDuplicate.name, emptyMap()).voices)
        val choices = distinctSpeechVoices(ranked, savedDuplicate.name, fingerprints)
        assertEquals(ranked - setOf(duplicate, savedDuplicate), choices.voices)
        assertEquals(first, choices.selected)
    }

    private fun voice(name: String, locale: Locale, quality: Int, latency: Int = Voice.LATENCY_NORMAL) =
        Voice(name, locale, quality, latency, false, emptySet())
}

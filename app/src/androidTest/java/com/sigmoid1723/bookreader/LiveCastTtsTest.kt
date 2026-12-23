package com.sigmoid1723.bookreader

import android.content.Intent
import android.graphics.Point
import android.net.Uri
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.WebView
import androidx.core.view.descendants
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Collections
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.navigator.media.tts.TtsEngine
import org.readium.navigator.media.tts.android.AndroidTtsEngine
import org.readium.r2.shared.ExperimentalReadiumApi

@RunWith(AndroidJUnit4::class)
class LiveCastTtsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val createdVoiceIds = mutableListOf<String>()
    private val createdBookIds = mutableListOf<String>()

    @After
    fun cleanup() {
        CustomVoiceValidatorClient.validationOverride = null
        CustomTtsBackend.synthesizerFactoryOverride = null
        runBlocking {
            for (id in createdVoiceIds) CustomVoices.remove(app, id)
            for (id in createdBookIds) {
                app.library.books.deleteCharactersForBook(id)
                app.library.removeFromShelf(setOf(id))
            }
        }
        createdVoiceIds.clear()
        createdBookIds.clear()
    }

    @Test
    fun roomV9BookCharacterCrudAndCustomVoiceCleanupWork() = runBlocking {
        val bookFile = File.createTempFile("cast-crud-", ".txt", app.cacheDir)
        bookFile.writeText("A short book for character database testing.")
        val book = try {
            app.library.import(Uri.fromFile(bookFile))
        } finally {
            bookFile.delete()
        }
        createdBookIds += book.id

        val fakeCustomId = "1".repeat(64)
        val initial = listOf(
            BookCharacter(
                bookId = book.id,
                canonicalKey = "alice",
                displayName = "Alice",
                genderHint = VoiceGender.FEMALE.name,
                dialogueCount = 12,
                voicePreference = "custom:$fakeCustomId:2",
            ),
            BookCharacter(
                bookId = book.id,
                canonicalKey = "bob",
                displayName = "Bob",
                genderHint = VoiceGender.MALE.name,
                dialogueCount = 7,
                voicePreference = NARRATOR_VOICE_PREF,
            ),
        )
        app.library.replaceCharacters(book.id, initial)
        val loaded = app.library.books.charactersForBook(book.id)
        assertEquals(2, loaded.size)
        assertEquals("Alice", loaded[0].displayName)
        assertEquals("custom:$fakeCustomId:2", loaded[0].voicePreference)

        // Updating a character preserves edits.
        app.library.books.updateCharacter(loaded[1].copy(voicePreference = "en-us-test-voice"))
        val updated = app.library.books.charactersForBook(book.id)
        assertEquals("en-us-test-voice", updated.first { it.canonicalKey == "bob" }.voicePreference)

        // Clearing custom voice assignments strips both base and :sid preferences.
        app.library.books.clearCustomVoiceAssignments("custom:$fakeCustomId")
        val cleared = app.library.books.charactersForBook(book.id)
        assertNull(cleared.first { it.canonicalKey == "alice" }.voicePreference)
        assertEquals("en-us-test-voice", cleared.first { it.canonicalKey == "bob" }.voicePreference)
    }

    @Test
    fun supertonicArchiveInstallsAndMultiSpeakerPreferenceCleansUpOnRemoval() = runBlocking {
        val tempDir = File(app.cacheDir, "supertonic-test-${System.nanoTime()}").apply { mkdirs() }
        val archive = File(tempDir, "supertonic-en-multi.zip")
        try {
            val minimalOnnx = buildMinimalOnnxProtobuf("supertonic")
            ZipOutputStream(archive.outputStream()).use { zos ->
                fun add(name: String, bytes: ByteArray) {
                    zos.putNextEntry(ZipEntry("supertonic-en/$name"))
                    zos.write(bytes)
                    zos.closeEntry()
                }
                add("duration_predictor.onnx", minimalOnnx)
                add("text_encoder.onnx", minimalOnnx)
                add("vector_estimator.onnx", minimalOnnx)
                add("vocoder.onnx", minimalOnnx)
                add("tts.json", """{"sample_rate":24000}""".toByteArray())
                add("unicode_indexer.json", """{"a":0,"b":1}""".toByteArray())
                add("voice.bin", ByteArray(2048) { 1 })
            }

            CustomVoiceValidatorClient.validationOverride = { spec ->
                assertEquals(CustomVoiceEngineType.SUPERTONIC, spec.engineType)
                assertTrue(File(spec.textEncoderPath).isFile)
                assertTrue(File(spec.vectorEstimatorPath).isFile)
                assertTrue(File(spec.vocoderPath).isFile)
                assertTrue(File(spec.ttsJsonPath).isFile)
                assertTrue(File(spec.unicodeIndexerPath).isFile)
                assertTrue(File(spec.voiceStylePath).isFile)
                NativeVoiceValidationResult(sampleRate = 24_000, numSpeakers = 4, language = "en-US")
            }

            val installed = CustomVoices.install(app, listOf(Uri.fromFile(archive)))
            createdVoiceIds += installed.id
            assertEquals(CustomVoiceEngineType.SUPERTONIC, installed.engineType)
            assertEquals(4, installed.numSpeakers)
            assertTrue(installed.displaySubtitle().contains("4 voices"))
            assertTrue(CustomVoices.verifyIntegrity(app, installed))

            // Save a multi-speaker :sid preference and ensure remove() cleans it up.
            val prefs = ReadAloudService.settings(app)
            val testKey = speechVoiceKey("dummy-book-id")
            prefs.edit().putString(testKey, installed.preferenceValue(2)).apply()
            assertEquals(installed.preferenceValue(2), prefs.getString(testKey, null))

            assertTrue(CustomVoices.remove(app, installed.id))
            createdVoiceIds.remove(installed.id)
            assertNull(prefs.getString(testKey, null))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun bookCharacterScannerDetectsCharactersInSampleAndImportedBook() = runBlocking {
        val sampleBook = app.library.openSample()
        try {
            val sampleChars = BookCharacterScanner.scanBook(app, app.library, sampleBook)
            assertTrue("Expected at least 1 speaking character in sample book, got $sampleChars", sampleChars.isNotEmpty())
        } finally {
            app.library.books.deleteCharactersForBook(SAMPLE_BOOK_ID)
        }

        val bookFile = File.createTempFile("cast-dialogue-", ".txt", app.cacheDir)
        bookFile.writeText(
            """
            “Watch the horizon,” said Captain Mara. She raised her brass spyglass.

            “A storm is building,” replied Theo. He gripped the wheel tightly.

            “Lower the main sail!” Captain Mara shouted.

            “Right away, captain!” Theo called.
            """.trimIndent()
        )
        val book = try {
            app.library.import(Uri.fromFile(bookFile))
        } finally {
            bookFile.delete()
        }
        createdBookIds += book.id

        val chars = BookCharacterScanner.scanBook(app, app.library, book)
        val names = chars.map { it.displayName.lowercase(Locale.US) }
        assertTrue("Expected Mara in $names", names.any { "mara" in it })
        assertTrue("Expected Theo in $names", names.any { "theo" in it })
    }

    @OptIn(ExperimentalReadiumApi::class)
    @Test
    fun customTtsBackendSwitchesSpeakerIdsGaplesslyWithinSingleUtterance() {
        val voice = CustomVoice(
            id = "2".repeat(64),
            name = "Kokoro Test",
            engineType = CustomVoiceEngineType.KOKORO,
            languageTag = "en-US",
            sampleRate = 16_000,
            numSpeakers = 11,
            totalBytes = 1024L,
            addedAt = 1L,
            modelFile = "model.onnx",
            voicesFile = "voices.bin",
            tokensFile = "tokens.txt",
        )
        val dir = CustomVoices.voiceDirectory(app, voice.id).apply { mkdirs() }
        val modelBytes = ByteArray(64) { 7 }
        File(dir, "model.onnx").writeBytes(modelBytes)
        File(dir, "voices.bin").writeBytes(ByteArray(1024) { 1 })
        File(dir, "tokens.txt").writeText("a 0\nb 1\n")

        val recordedSids = Collections.synchronizedList(mutableListOf<Int>())
        val recordedSpeakers = Collections.synchronizedList(mutableListOf<String?>())
        val doneLatch = CountDownLatch(1)

        val backend = CustomTtsBackend(app)
        try {
            CustomTtsBackend.synthesizerFactoryOverride = { _, v ->
                object : CustomVoiceSynthesizer {
                    override val sampleRate: Int = v.sampleRate
                    override fun synthesize(text: String, speed: Float, onChunk: (FloatArray) -> Boolean) {
                        synthesize(text, speed, 0, onChunk)
                    }
                    override fun synthesize(text: String, speed: Float, speakerId: Int, onChunk: (FloatArray) -> Boolean) {
                        recordedSids += speakerId
                        val frames = (sampleRate * 0.08).toInt()
                        val pcm = FloatArray(frames) { i ->
                            (0.02 * sin(2.0 * PI * 330.0 * i / sampleRate)).toFloat()
                        }
                        onChunk(pcm)
                    }
                    override fun release() = Unit
                }
            }
            // Pre-populate integrity cache since this synthetic model isn't hashed to "2"*64.
            backend.setListener(object : TtsEngine.Listener<AndroidTtsEngine.Error> {
                override fun onStart(requestId: TtsEngine.RequestId) = Unit
                override fun onRange(requestId: TtsEngine.RequestId, range: IntRange) = Unit
                override fun onInterrupted(requestId: TtsEngine.RequestId) { doneLatch.countDown() }
                override fun onFlushed(requestId: TtsEngine.RequestId) = Unit
                override fun onDone(requestId: TtsEngine.RequestId) { doneLatch.countDown() }
                override fun onError(requestId: TtsEngine.RequestId, error: AndroidTtsEngine.Error) { doneLatch.countDown() }
            })

            val full = "“Hello,” said Alice."
            val segments = listOf(
                CustomSpeechSegment("“Hello,”", 0..7, "Alice", voice, speakerId = 3),
                CustomSpeechSegment(" said Alice.", 8..full.lastIndex, null, voice, speakerId = 0),
            )
            // Note: ensureSynthesizer checks verifyIntegrity (SHA-256). Build a valid SHA-256 voice for test:
            val sha = java.security.MessageDigest.getInstance("SHA-256").digest(modelBytes)
                .joinToString("") { "%02x".format(it) }
            val realDir = CustomVoices.voiceDirectory(app, sha).apply { mkdirs() }
            File(realDir, "model.onnx").writeBytes(modelBytes)
            File(realDir, "voices.bin").writeBytes(ByteArray(1024) { 1 })
            File(realDir, "tokens.txt").writeText("a 0\nb 1\n")
            val realVoice = voice.copy(id = sha)
            val realSegments = segments.map { it.copy(voice = realVoice) }

            backend.speakSegments(
                requestId = TtsEngine.RequestId("live-cast-1"),
                fullText = full,
                segments = realSegments,
                speed = 1.0f,
                emitCallbacks = true,
                onSpeakerChanged = { speaker, _ -> recordedSpeakers += speaker },
            )
            assertTrue("Multi-segment playback did not finish in time", doneLatch.await(15, TimeUnit.SECONDS))
            SystemClock.sleep(50)
            assertEquals(listOf(3, 0), recordedSids)
            assertEquals(listOf("Alice", null), recordedSpeakers)
            realDir.deleteRecursively()
        } finally {
            backend.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun tappingSentencesDuringCustomNeuralTtsAlwaysHighlightsAndReusesModel() {
        val device = UiDevice.getInstance(instrumentation)
        val prefs = ReadAloudService.settings(app)
        val originalAppearance = Appearance.load(app)
        val originalDefaultVoice = ReadAloudPrefs.getDefaultNarratorVoice(app)
        val tempDir = File(app.cacheDir, "tap-highlight-tts-${System.nanoTime()}").apply { mkdirs() }
        val archive = File(tempDir, "supertonic-tap-test.zip")
        val txtFile = File(tempDir, "tap-highlight.txt")
        val epubFile = File(tempDir, "tap-highlight.epub")

        val sentences = listOf(
            "Alpha lantern glows over the harbor wall at sunrise.",
            "Bravo ferry crosses the quiet channel past the stone pier.",
            "“Mr. Bennet,” said his wife, “have you heard about Netherfield?”",
            "Delta bell rings twice when the morning fog lifts above the bay.",
            "Echo lighthouse guides every vessel safely back to shore.",
        )
        txtFile.writeText(sentences.joinToString("\n"))
        PlainText.writePublication(txtFile, epubFile, Book("tap-hl", "Tap Highlight Test", "", "EPUB", 0))

        val minimalOnnx = buildMinimalOnnxProtobuf("supertonic")
        ZipOutputStream(archive.outputStream()).use { zos ->
            fun add(name: String, bytes: ByteArray) {
                zos.putNextEntry(ZipEntry("supertonic-tap/$name"))
                zos.write(bytes)
                zos.closeEntry()
            }
            add("duration_predictor.onnx", minimalOnnx)
            add("text_encoder.onnx", minimalOnnx)
            add("vector_estimator.onnx", minimalOnnx)
            add("vocoder.onnx", minimalOnnx)
            add("tts.json", """{"sample_rate":24000}""".toByteArray())
            add("unicode_indexer.json", """{"a":0,"b":1}""".toByteArray())
            add("voice.bin", ByteArray(2048) { 1 })
        }

        val book = runBlocking { app.library.import(Uri.fromFile(epubFile)) }
        createdBookIds += book.id

        val factoryCreations = AtomicInteger(0)
        try {
            CustomVoiceValidatorClient.validationOverride = {
                NativeVoiceValidationResult(sampleRate = 24_000, numSpeakers = 4, language = "en-US")
            }
            val voice = runBlocking { CustomVoices.install(app, listOf(Uri.fromFile(archive))) }
            createdVoiceIds += voice.id
            prefs.edit()
                .putString(speechVoiceKey(book.id), voice.preferenceValue(0))
                .putFloat("speed", 1.0f)
                .remove(book.id)
                .apply()

            CustomTtsBackend.synthesizerFactoryOverride = { _, v ->
                factoryCreations.incrementAndGet()
                object : CustomVoiceSynthesizer {
                    override val sampleRate: Int = v.sampleRate
                    override fun synthesize(text: String, speed: Float, onChunk: (FloatArray) -> Boolean) {
                        synthesize(text, speed, 0, "en", onChunk)
                    }
                    override fun synthesize(
                        text: String,
                        speed: Float,
                        speakerId: Int,
                        languageCode: String,
                        onChunk: (FloatArray) -> Boolean,
                    ) {
                        // Simulate neural ONNX synthesis time + sustained playback audio.
                        SystemClock.sleep(140)
                        val frames = (sampleRate * 1.4).toInt()
                        val pcm = FloatArray(frames) { i ->
                            (0.02 * sin(2.0 * PI * 330.0 * i / sampleRate)).toFloat()
                        }
                        onChunk(pcm)
                    }
                    override fun release() = Unit
                }
            }

            fun awaitCond(desc: String, timeoutMs: Long = 20_000L, check: () -> Boolean) {
                val end = SystemClock.elapsedRealtime() + timeoutMs
                while (SystemClock.elapsedRealtime() < end) {
                    if (check()) return
                    SystemClock.sleep(80)
                }
                throw AssertionError("$desc. SpeechState=${ReadAloudService.state.value}")
            }

            for (mode in listOf(ReadingMode.PAGED, ReadingMode.CONTINUOUS)) {
                factoryCreations.set(0)
                app.stopService(Intent(app, ReadAloudService::class.java))
                awaitCond("Previous service did not stop") { ReadAloudService.state.value.status == SpeechStatus.IDLE }
                prefs.edit().remove(book.id).apply()
                Appearance(textMode = mode, percent = 100).save(app)

                ActivityScenario.launch<ReaderActivity>(
                    Intent(app, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, book.id)
                ).use { scene ->
                    fun evalWeb(script: String): String? {
                        val out = AtomicReference<String?>(null)
                        scene.onActivity { activity ->
                            val web = (activity.window.decorView as ViewGroup).descendants
                                .filterIsInstance<WebView>().firstOrNull { it.isShown }
                            web?.evaluateJavascript(script) { out.set(it) }
                        }
                        val end = SystemClock.elapsedRealtime() + 2_500L
                        while (out.get() == null && SystemClock.elapsedRealtime() < end) SystemClock.sleep(25)
                        return out.get()
                    }

                    fun paragraphTapPoint(needle: String): Point? {
                        val escaped = org.json.JSONObject.quote(needle)
                        val script = if (mode == ReadingMode.PAGED) {
                            """(() => {
                                const ps = Array.from(document.querySelectorAll('p'));
                                const p = ps.find(el => el.textContent.includes($escaped));
                                if (!p) return null;
                                const range = document.createRange();
                                range.selectNodeContents(p);
                                const r = Array.from(range.getClientRects()).find(rect => rect.width > 10 && rect.height > 4);
                                if (!r) return null;
                                return [(r.left + Math.min(40, r.width / 2)) * devicePixelRatio, (r.top + r.height / 2) * devicePixelRatio];
                            })()"""
                        } else {
                            """(() => {
                                for (const frame of document.querySelectorAll('section iframe')) {
                                    const doc = frame.contentDocument;
                                    if (!doc) continue;
                                    const p = Array.from(doc.querySelectorAll('p')).find(el => el.textContent.includes($escaped));
                                    if (!p) continue;
                                    const fr = frame.getBoundingClientRect();
                                    const range = doc.createRange();
                                    range.selectNodeContents(p);
                                    const r = Array.from(range.getClientRects()).find(rect => rect.width > 10 && rect.height > 4);
                                    if (!r) continue;
                                    return [(fr.left + r.left + Math.min(40, r.width / 2)) * devicePixelRatio, (fr.top + r.top + r.height / 2) * devicePixelRatio];
                                }
                                return null;
                            })()"""
                        }
                        val pt = AtomicReference<Point?>(null)
                        scene.onActivity { activity ->
                            val web = (activity.window.decorView as ViewGroup).descendants
                                .filterIsInstance<WebView>().firstOrNull { it.isShown } ?: return@onActivity
                            val origin = IntArray(2).also(web::getLocationOnScreen)
                            web.evaluateJavascript(script) { raw ->
                                if (raw != null && raw.startsWith("[")) {
                                    val arr = JSONArray(raw)
                                    pt.set(Point(origin[0] + arr.getInt(0), origin[1] + arr.getInt(1)))
                                }
                            }
                        }
                        val end = SystemClock.elapsedRealtime() + 2_500L
                        while (pt.get() == null && SystemClock.elapsedRealtime() < end) SystemClock.sleep(25)
                        return pt.get()
                    }

                    fun highlightOverlapsSentence(needle: String): Boolean {
                        val escaped = org.json.JSONObject.quote(needle)
                        val script = if (mode == ReadingMode.PAGED) {
                            """(() => {
                                const p = Array.from(document.querySelectorAll('p')).find(el => el.textContent.includes($escaped));
                                if (!p) return false;
                                const pr = p.getBoundingClientRect();
                                const boxes = Array.from(document.querySelectorAll('[data-group=speech] [data-writing-mode]'))
                                    .map(el => el.getBoundingClientRect()).filter(r => r.width > 0 && r.height > 0);
                                if (!boxes.length) return false;
                                return boxes.some(b => b.bottom > pr.top - 4 && b.top < pr.bottom + 4 && b.right > pr.left - 4 && b.left < pr.right + 4);
                            })()"""
                        } else {
                            """(() => {
                                for (const section of document.querySelectorAll('section')) {
                                    const frame = section.querySelector('iframe');
                                    const doc = frame?.contentDocument;
                                    if (!doc) continue;
                                    const p = Array.from(doc.querySelectorAll('p')).find(el => el.textContent.includes($escaped));
                                    if (!p) continue;
                                    const fr = frame.getBoundingClientRect();
                                    const pr = p.getBoundingClientRect();
                                    const pTop = fr.top + pr.top;
                                    const pBottom = fr.top + pr.bottom;
                                    const boxes = Array.from(section.querySelectorAll('.speech div'))
                                        .map(el => el.getBoundingClientRect()).filter(r => r.width > 0 && r.height > 0);
                                    if (!boxes.length) return false;
                                    return boxes.some(b => b.bottom > pTop - 4 && b.top < pBottom + 4);
                                }
                                return false;
                            })()"""
                        }
                        return evalWeb(script) == "true"
                    }

                    awaitCond("EPUB content did not render in $mode") {
                        paragraphTapPoint("Alpha lantern") != null && paragraphTapPoint("Echo lighthouse") != null
                    }

                    // Turn TTS on via the Read aloud switch.
                    revealReaderControls(device)
                    val readAloud = requireNotNull(device.wait(Until.findObject(By.desc("Read aloud")), 10_000))
                    readAloud.click()
                    awaitCond("Custom TTS did not start playing in $mode") {
                        val s = ReadAloudService.state.value
                        s.bookId == book.id && s.status == SpeechStatus.PLAYING && s.passage != null
                    }
                    awaitCond("Initial spoken sentence was not highlighted in $mode") {
                        highlightOverlapsSentence("Alpha lantern")
                    }

                    // Tap multiple sentences in sequence (including an opening-quoted honorific and rapid taps).
                    val tapTargets = listOf(
                        "Mr. Bennet" to "“Mr. Bennet,” said his wife",
                        "Echo lighthouse" to "Echo lighthouse",
                        "Bravo ferry" to "Bravo ferry",
                        "Delta bell" to "Delta bell",
                        "Alpha lantern" to "Alpha lantern",
                    )
                    for ((needle, expectedHighlight) in tapTargets) {
                        val pt = requireNotNull(paragraphTapPoint(needle)) {
                            "Could not find tap coordinates for '$needle' in $mode"
                        }
                        assertTrue("Click failed for '$needle'", device.click(pt.x, pt.y))
                        awaitCond("Tapped sentence '$needle' did not start playing in $mode") {
                            val s = ReadAloudService.state.value
                            s.bookId == book.id && s.status == SpeechStatus.PLAYING &&
                                s.passage?.text?.highlight?.contains(expectedHighlight) == true
                        }
                        awaitCond("Tapped sentence '$needle' was NOT highlighted in DOM in $mode") {
                            highlightOverlapsSentence(needle)
                        }
                    }

                    // Rapid back-to-back taps while synthesis is still in flight -> final tapped sentence must highlight!
                    val rapidA = requireNotNull(paragraphTapPoint("Delta bell"))
                    val rapidB = requireNotNull(paragraphTapPoint("Bravo ferry"))
                    assertTrue(device.click(rapidA.x, rapidA.y))
                    SystemClock.sleep(100)
                    assertTrue(device.click(rapidB.x, rapidB.y))
                    awaitCond("Rapid second tap did not start playing in $mode") {
                        val s = ReadAloudService.state.value
                        s.bookId == book.id && s.status == SpeechStatus.PLAYING &&
                            s.passage?.text?.highlight?.contains("Bravo ferry") == true
                    }
                    awaitCond("Rapid second tap was NOT highlighted in DOM in $mode") {
                        highlightOverlapsSentence("Bravo ferry")
                    }

                    // Pause narration, then tap another sentence -> must resume and highlight it!
                    scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.PAUSE) }
                    awaitCond("TTS did not pause in $mode") {
                        ReadAloudService.state.value.status == SpeechStatus.PAUSED
                    }
                    val afterPause = requireNotNull(paragraphTapPoint("Echo lighthouse"))
                    assertTrue(device.click(afterPause.x, afterPause.y))
                    awaitCond("Tap while paused did not resume playing on target sentence in $mode") {
                        val s = ReadAloudService.state.value
                        s.bookId == book.id && s.status == SpeechStatus.PLAYING &&
                            s.passage?.text?.highlight?.contains("Echo lighthouse") == true
                    }
                    awaitCond("Tap while paused was NOT highlighted in DOM in $mode") {
                        highlightOverlapsSentence("Echo lighthouse")
                    }

                    // Verify neural TTS model was reused across all sentence taps without reloading!
                    assertEquals(
                        "Custom TTS synthesizer should be initialized once and reused across sentence taps in $mode",
                        1,
                        factoryCreations.get(),
                    )

                    scene.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.STOP) }
                    awaitCond("TTS did not stop in $mode") { ReadAloudService.state.value.status == SpeechStatus.IDLE }
                }
            }
        } finally {
            app.stopService(Intent(app, ReadAloudService::class.java))
            originalAppearance.save(app)
            ReadAloudPrefs.setDefaultNarratorVoice(app, originalDefaultVoice)
            prefs.edit().remove(book.id).remove(speechVoiceKey(book.id)).apply()
            tempDir.deleteRecursively()
        }
    }

    private fun buildMinimalOnnxProtobuf(modelType: String): ByteArray {
        fun writeVarint(out: ByteArrayOutputStream, value: Long) {
            var v = value
            while (true) {
                if ((v and 0x7FL.inv()) == 0L) {
                    out.write(v.toInt())
                    return
                }
                out.write(((v and 0x7FL) or 0x80L).toInt())
                v = v ushr 7
            }
        }
        fun writeBytes(out: ByteArrayOutputStream, field: Int, bytes: ByteArray) {
            writeVarint(out, ((field shl 3) or 2).toLong())
            writeVarint(out, bytes.size.toLong())
            out.write(bytes)
        }
        fun writeString(out: ByteArrayOutputStream, field: Int, text: String) =
            writeBytes(out, field, text.toByteArray(Charsets.UTF_8))

        val graph = ByteArrayOutputStream().apply {
            val node = ByteArrayOutputStream().apply { writeString(this, 4, "Identity") }.toByteArray()
            writeBytes(this, 1, node)
            val inInfo = ByteArrayOutputStream().apply { writeString(this, 1, "input") }.toByteArray()
            val outInfo = ByteArrayOutputStream().apply { writeString(this, 1, "output") }.toByteArray()
            writeBytes(this, 11, inInfo)
            writeBytes(this, 12, outInfo)
        }.toByteArray()

        return ByteArrayOutputStream().apply {
            writeVarint(this, ((1 shl 3) or 0).toLong())
            writeVarint(this, 8L)
            writeString(this, 2, "bookreader-test")
            writeBytes(this, 7, graph)
            val meta = ByteArrayOutputStream().apply {
                writeString(this, 1, "model_type")
                writeString(this, 2, modelType)
            }.toByteArray()
            writeBytes(this, 14, meta)
        }.toByteArray()
    }
}

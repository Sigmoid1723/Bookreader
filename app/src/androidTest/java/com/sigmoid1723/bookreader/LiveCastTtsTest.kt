package com.sigmoid1723.bookreader

import android.net.Uri
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Collections
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.runBlocking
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
        val sampleBook = Book(
            id = SAMPLE_BOOK_ID,
            title = "The Lion and the Mouse",
            author = "Aesop",
            format = "EPUB",
            added = 0L,
        )
        app.library.books.insert(sampleBook)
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

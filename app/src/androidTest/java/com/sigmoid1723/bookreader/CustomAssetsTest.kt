package com.sigmoid1723.bookreader

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.WebView
import androidx.core.view.descendants
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CustomAssetsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as BookreaderApp
    private val device = UiDevice.getInstance(instrumentation)

    private val createdFontIds = mutableListOf<String>()
    private val createdVoiceIds = mutableListOf<String>()

    @After
    fun cleanup() {
        CustomFonts.fontImportOverride = null
        CustomVoices.voiceImportOverride = null
        CustomVoices.previewOverride = null
        CustomVoiceValidatorClient.validationOverride = null
        CustomTtsBackend.synthesizerFactoryOverride = null
        runBlocking {
            for (id in createdFontIds) CustomFonts.remove(app, id)
            for (id in createdVoiceIds) CustomVoices.remove(app, id)
        }
        createdFontIds.clear()
        createdVoiceIds.clear()
    }

    @Test
    fun invalidFontFilesAreRejectedWithoutBreakingApp() = runBlocking {
        val beforeCount = CustomFonts.list(app).size
        val tempDir = File(app.cacheDir, "invalid-fonts-${System.nanoTime()}").apply { mkdirs() }
        try {
            val cases = listOf(
                "empty.ttf" to ByteArray(0),
                "plain.ttf" to "Not a font file at all, just plain text masquerading as TTF.".repeat(10).toByteArray(),
                "woff.woff" to (byteArrayOf('w'.code.toByte(), 'O'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte()) + ByteArray(256)),
                "woff2.woff2" to (byteArrayOf('w'.code.toByte(), 'O'.code.toByte(), 'F'.code.toByte(), '2'.code.toByte()) + ByteArray(256)),
                "collection.ttc" to (byteArrayOf('t'.code.toByte(), 't'.code.toByte(), 'c'.code.toByte(), 'f'.code.toByte()) + ByteArray(256)),
                "truncated.ttf" to buildTruncatedSfnt(),
                "bad-head-magic.ttf" to buildCorruptedHeadMagicTtf(),
            )
            for ((name, bytes) in cases) {
                val file = File(tempDir, name).apply { writeBytes(bytes) }
                val failure = runCatching { CustomFonts.install(app, Uri.fromFile(file)) }.exceptionOrNull()
                assertNotNull("Expected $name to be rejected", failure)
                assertTrue("Expected IOException for $name, got $failure", failure is IOException)
            }
            assertEquals("Invalid fonts must not be added to catalog", beforeCount, CustomFonts.list(app).size)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun customFontInstallsRendersInPagedAndContinuousModesAndFallsBackOnRemoval() {
        val originalAppearance = Appearance.load(app)
        val fontFile = File.createTempFile("custom-font-", ".ttf", app.cacheDir)
        val bookFile = File.createTempFile("custom-font-book-", ".epub", app.cacheDir)
        val book = try {
            app.assets.open("reader-fonts/CrimsonText-Regular.ttf").use { src ->
                fontFile.outputStream().use { src.copyTo(it) }
            }
            ZipInputStream(instrumentation.context.assets.open("harbour.epub")).use { input ->
                ZipOutputStream(bookFile.outputStream()).use { output ->
                    while (true) {
                        val entry = input.nextEntry ?: break
                        val bytes = input.readBytes()
                        output.putNextEntry(if (entry.name == "mimetype") ZipEntry(entry) else ZipEntry(entry.name))
                        output.write(
                            if (entry.name == "quay.xhtml") {
                                String(bytes, Charsets.UTF_8)
                                    .replace("</head>", "<style>p { font-family: monospace; }</style></head>")
                                    .replace("id=\"berth29\">At berth 29,", "id=\"farther-berth\">At the farther berth,")
                                    .replace("<body>", "<body><p id=\"berth29\">At berth 29, (${bookFile.name}) the tide was coming in.</p>")
                                    .toByteArray()
                            } else {
                                bytes
                            }
                        )
                        output.closeEntry()
                    }
                }
            }
            runBlocking { app.library.import(Uri.fromFile(bookFile)) }
        } finally {
            bookFile.delete()
        }

        try {
            // Install via Appearance UI button using test override, then deduplicate via direct install.
            CustomFonts.fontImportOverride = { listOf(Uri.fromFile(fontFile)) }
            Appearance(textMode = ReadingMode.PAGED, percent = 100, theme = DisplayMode.LIGHT).save(app)
            resetPosition(book, lastResource = true)

            lateinit var installed: CustomFont
            openReader(book).use { reader ->
                assertBerthFont(reader, "monospace")
                revealReaderControls(device)
                control(By.text("Appearance")).click()
                control(By.text("Apply"))
                findInAppearance(device, "Install font (.ttf, .otf)").click()
                await("Custom font did not appear in Appearance dialog") {
                    CustomFonts.list(app).isNotEmpty()
                }
                installed = CustomFonts.list(app).first()
                createdFontIds += installed.id
                // Verify deduplication returns same ID without creating a second entry.
                val duplicate = runBlocking { CustomFonts.install(app, Uri.fromFile(fontFile)) }
                assertEquals(installed.id, duplicate.id)
                assertEquals(1, CustomFonts.list(app).count { it.id == installed.id })

                control(By.text("Apply")).click()
                assertBerthFont(reader, installed.cssFamily)
                await("Custom font preference did not persist") {
                    Appearance.load(app).customFontId == installed.id
                }
            }

            // Reopen in Paged mode and verify persistence + rendering.
            openReader(book).use { reader ->
                assertBerthFont(reader, installed.cssFamily)
            }

            // Switch to Continuous scroll mode and verify the custom font loads & renders there too.
            Appearance.load(app).copy(textMode = ReadingMode.CONTINUOUS).save(app)
            openReader(book).use { reader ->
                assertBerthFont(reader, installed.cssFamily)
            }

            // Remove the custom font and verify graceful fallback to book default without crashing.
            runBlocking { assertTrue(CustomFonts.remove(app, installed.id)) }
            createdFontIds.remove(installed.id)
            assertNull(Appearance.load(app).customFontId)
            openReader(book).use { reader ->
                assertBerthFont(reader, "monospace")
            }
        } finally {
            fontFile.delete()
            originalAppearance.save(app)
            runBlocking { app.library.removeFromShelf(setOf(book.id)) }
        }
    }

    @Test
    fun invalidVoicePackagesAndMalformedOnnxAreSafelyRejectedIncludingIsolatedNativeCheck() = runBlocking {
        val beforeCount = CustomVoices.list(app).size
        val tempDir = File(app.cacheDir, "invalid-voices-${System.nanoTime()}").apply { mkdirs() }
        try {
            // 1. Empty file
            val emptyFile = File(tempDir, "empty.zip").apply { writeBytes(ByteArray(0)) }
            assertVoiceRejected("empty file", listOf(Uri.fromFile(emptyFile)))

            // 2. Fake zip (plain text with .zip extension)
            val fakeZip = File(tempDir, "fake.zip").apply { writeText("not a zip archive") }
            assertVoiceRejected("fake zip", listOf(Uri.fromFile(fakeZip)))

            // 3. Zip Slip path traversal attack
            val zipSlip = File(tempDir, "slip.zip")
            ZipOutputStream(zipSlip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("../../escaped.onnx"))
                zos.write(buildMinimalValidOnnxProtobuf(modelType = "vits"))
                zos.closeEntry()
            }
            assertVoiceRejected("zip slip archive", listOf(Uri.fromFile(zipSlip)))

            // 4. Corrupt ONNX protobuf bytes inside valid zip
            val corruptOnnxZip = File(tempDir, "corrupt-onnx.zip")
            ZipOutputStream(corruptOnnxZip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("model.onnx"))
                zos.write(byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x7F, 0x01, 0x02) + ByteArray(64))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("tokens.txt"))
                zos.write("a 0\nb 1\n".toByteArray())
                zos.closeEntry()
            }
            assertVoiceRejected("corrupt onnx", listOf(Uri.fromFile(corruptOnnxZip)))

            // 5. Non-TTS ONNX model (e.g., Whisper ASR) rejected before native load
            val whisperZip = File(tempDir, "whisper.zip")
            ZipOutputStream(whisperZip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("model.onnx"))
                zos.write(buildMinimalValidOnnxProtobuf(modelType = "whisper"))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("tokens.txt"))
                zos.write("a 0\nb 1\n".toByteArray())
                zos.closeEntry()
            }
            assertVoiceRejected("whisper non-TTS model", listOf(Uri.fromFile(whisperZip)))

            // 6. Piper model missing espeak-ng-data rejected before native load
            val missingEspeakZip = File(tempDir, "missing-espeak.zip")
            ZipOutputStream(missingEspeakZip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("en_US-test.onnx"))
                zos.write(buildMinimalValidOnnxProtobuf(modelType = "vits", extraMeta = mapOf("frontend" to "espeak")))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("tokens.txt"))
                zos.write("a 0\nb 1\n".toByteArray())
                zos.closeEntry()
            }
            assertVoiceRejected("missing espeak-ng-data", listOf(Uri.fromFile(missingEspeakZip)))

            // 7. Malformed tokens.txt (duplicate token IDs)
            val badTokensZip = File(tempDir, "bad-tokens.zip")
            ZipOutputStream(badTokensZip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("model.onnx"))
                zos.write(buildMinimalValidOnnxProtobuf(modelType = "vits"))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("tokens.txt"))
                zos.write("a 0\nb 0\n".toByteArray())
                zos.closeEntry()
            }
            assertVoiceRejected("duplicate token IDs", listOf(Uri.fromFile(badTokensZip)))

            // 8. Syntactically valid ONNX protobuf that fails real native Sherpa-ONNX initialization inside
            // the isolated :voice_validator process (NO validationOverride!). App must survive cleanly!
            val dummyNativeZip = File(tempDir, "dummy-native.zip")
            ZipOutputStream(dummyNativeZip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("model.onnx"))
                zos.write(buildMinimalValidOnnxProtobuf(modelType = "vits"))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("tokens.txt"))
                zos.write("_ 0\na 1\nb 2\n".toByteArray())
                zos.closeEntry()
            }
            val nativeFailure = runCatching { CustomVoices.install(app, listOf(Uri.fromFile(dummyNativeZip))) }.exceptionOrNull()
            assertNotNull("Expected unrunnable ONNX to fail isolated native verification", nativeFailure)
            assertTrue("Expected IOException from isolated verifier, got $nativeFailure", nativeFailure is IOException)

            assertEquals("No invalid voices may be persisted", beforeCount, CustomVoices.list(app).size)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun validCustomVoiceTarBz2InstallsPlaysViaReadAloudDetectsTamperingAndRemovesCleanly() {
        val tempDir = File(app.cacheDir, "valid-voice-${System.nanoTime()}").apply { mkdirs() }
        val bookFile = File.createTempFile("custom-voice-book-", ".txt", app.cacheDir)
        val prefs = ReadAloudService.settings(app)
        val originalAppearance = Appearance.load(app)

        val tarBz2 = File(tempDir, "vits-piper-en_US-aurora-medium.tar.bz2")
        val piperJson = JSONObject().apply {
            put("phoneme_type", "espeak")
            put("espeak", JSONObject().put("voice", "en-us"))
            put("language", JSONObject().put("code", "en_US"))
            put("inference", JSONObject().put("noise_scale", 0.667).put("length_scale", 1.0).put("noise_w", 0.8))
            put(
                "phoneme_id_map",
                JSONObject()
                    .put("_", JSONArray().put(0))
                    .put("a", JSONArray().put(1))
                    .put("e", JSONArray().put(2))
            )
        }.toString()
        val onnxBytes = buildMinimalValidOnnxProtobuf(
            modelType = "vits",
            extraMeta = mapOf("frontend" to "espeak", "language" to "en-US"),
        )
        BZip2CompressorOutputStream(tarBz2.outputStream().buffered()).use { bzip ->
            TarArchiveOutputStream(bzip).use { tar ->
                fun addFile(path: String, bytes: ByteArray) {
                    val entry = TarArchiveEntry(path).apply { size = bytes.size.toLong() }
                    tar.putArchiveEntry(entry)
                    tar.write(bytes)
                    tar.closeArchiveEntry()
                }
                addFile("vits-piper-en_US-aurora-medium/en_US-aurora-medium.onnx", onnxBytes)
                addFile("vits-piper-en_US-aurora-medium/en_US-aurora-medium.onnx.json", piperJson.toByteArray())
                addFile("vits-piper-en_US-aurora-medium/espeak-ng-data/phontab", ByteArray(64) { 1 })
                addFile("vits-piper-en_US-aurora-medium/espeak-ng-data/phonindex", ByteArray(64) { 2 })
                addFile("vits-piper-en_US-aurora-medium/espeak-ng-data/phondata", ByteArray(64) { 3 })
                addFile("vits-piper-en_US-aurora-medium/espeak-ng-data/intonations", ByteArray(64) { 4 })
            }
        }

        bookFile.writeText(
            "Chapter One. The lantern glowed softly over the calm harbor as morning ferries crossed the bay. " +
                "Every passenger watched the distant lighthouse guide the boat safely toward the stone pier."
        )
        val book = try {
            runBlocking { app.library.import(Uri.fromFile(bookFile)) }
        } finally {
            bookFile.delete()
        }

        val synthCalls = AtomicInteger(0)
        val previewCalls = AtomicInteger(0)

        try {
            CustomVoiceValidatorClient.validationOverride = { spec ->
                assertTrue("Auto-generated tokens.txt should exist", File(spec.tokensPath).isFile)
                assertTrue("espeak-ng-data should exist", File(spec.dataDirPath).isDirectory)
                NativeVoiceValidationResult(sampleRate = 22_050, numSpeakers = 1, language = "en-US")
            }
            CustomVoices.voiceImportOverride = { listOf(Uri.fromFile(tarBz2)) }
            CustomVoices.previewOverride = { _, _, _ ->
                previewCalls.incrementAndGet()
                true
            }
            CustomTtsBackend.synthesizerFactoryOverride = { _, voice ->
                object : CustomVoiceSynthesizer {
                    override val sampleRate: Int = voice.sampleRate
                    override fun synthesize(text: String, speed: Float, onChunk: (FloatArray) -> Boolean) {
                        synthCalls.incrementAndGet()
                        val frames = (sampleRate * 0.45).toInt()
                        val pcm = FloatArray(frames) { i ->
                            (0.05 * sin(2.0 * PI * 440.0 * i / sampleRate)).toFloat()
                        }
                        onChunk(pcm)
                    }
                    override fun release() = Unit
                }
            }

            Appearance(textMode = ReadingMode.PAGED).save(app)
            openReader(book).use { reader ->
                try {
                    revealReaderControls(device)
                    control(By.text("Voice")).click()
                    control(By.text("Install custom voice")).click()

                    await("Custom voice was not installed from .tar.bz2") {
                        CustomVoices.list(app).any { it.name.contains("Aurora", ignoreCase = true) }
                    }
                    val installed = CustomVoices.list(app).first { it.name.contains("Aurora", ignoreCase = true) }
                    createdVoiceIds += installed.id
                    assertEquals(CustomVoiceEngineType.VITS, installed.engineType)
                    assertEquals("en-US", installed.languageTag)
                    assertTrue(CustomVoices.verifyIntegrity(app, installed))

                    // Trigger live preview inside SpeechVoiceDialog.
                    control(By.desc("Preview ${installed.name}")).click()
                    await("Custom voice preview was not invoked") { previewCalls.get() >= 1 }

                    // Select the custom voice for this book and start Read Aloud!
                    control(By.text(installed.name)).click()
                    await("Book voice preference was not saved") {
                        prefs.getString(speechVoiceKey(book.id), null) == installed.preferenceValue
                    }

                    revealReaderControls(device)
                    control(By.desc("Read aloud")).click()
                    await("Custom voice did not start narrating via ReadAloudService") {
                        synthCalls.get() >= 1 &&
                            ReadAloudService.state.value.bookId == book.id &&
                            ReadAloudService.state.value.status == SpeechStatus.PLAYING
                    }

                    // Stop narration cleanly.
                    reader.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.STOP) }
                    await("Narration did not stop") { ReadAloudService.state.value.bookId != book.id }

                    // Verify tamper detection catches external file corruption after cold restart.
                    val modelOnDisk = File(CustomVoices.voiceDirectory(app, installed.id), installed.modelFile)
                    modelOnDisk.appendBytes(byteArrayOf(0x00))
                    CustomVoices.clearIntegrityCache()
                    assertFalse("Tampered ONNX model must fail SHA-256 integrity check", CustomVoices.verifyIntegrity(app, installed))

                    runBlocking { CustomVoices.remove(app, installed.id) }
                    createdVoiceIds.remove(installed.id)
                    assertNull("Removing custom voice must clear per-book reference", prefs.getString(speechVoiceKey(book.id), null))
                } finally {
                    reader.onActivity { ReadAloudService.send(it, book.id, SpeechCommand.STOP) }
                }
            }
        } finally {
            tempDir.deleteRecursively()
            originalAppearance.save(app)
            prefs.edit().remove(book.id).remove(speechVoiceKey(book.id)).apply()
            runBlocking { app.library.removeFromShelf(setOf(book.id)) }
        }
    }

    @Test
    fun libraryCustomFontsAndVoicesManagerHandlesInvalidAndValidInstalls() {
        val tempDir = File(app.cacheDir, "library-assets-${System.nanoTime()}").apply { mkdirs() }
        val badFont = File(tempDir, "broken.ttf").apply {
            writeText("definitely not a valid font file ".repeat(10))
        }
        val goodFont = File(tempDir, "valid-serif.ttf").apply {
            app.assets.open("reader-fonts/AtkinsonHyperlegible-Regular.ttf").use { src ->
                outputStream().use { src.copyTo(it) }
            }
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                control(By.desc("Library options")).click()
                control(By.text("Custom fonts & voices")).click()
                control(By.text("Install font (.ttf, .otf)"))

                // Attempt installing an invalid font from Library manager -> error shown, nothing installed.
                CustomFonts.fontImportOverride = { listOf(Uri.fromFile(badFont)) }
                control(By.text("Install font (.ttf, .otf)")).click()
                assertNotNull(
                    "Invalid font error message should appear",
                    device.wait(Until.findObject(By.textContains("not a valid")), 10_000),
                )

                // Now install a valid font -> appears in list, then remove cleanly.
                CustomFonts.fontImportOverride = { listOf(Uri.fromFile(goodFont)) }
                control(By.text("Install font (.ttf, .otf)")).click()
                await("Valid custom font was not installed from Library manager") {
                    CustomFonts.list(app).isNotEmpty()
                }
                val installed = CustomFonts.list(app).first()
                createdFontIds += installed.id
                assertNotNull(device.wait(Until.findObject(By.text(installed.name)), 10_000))

                control(By.desc("Remove ${installed.name}")).click()
                await("Custom font was not removed") {
                    CustomFonts.list(app).none { it.id == installed.id }
                }
                createdFontIds.remove(installed.id)
                control(By.text("Done")).click()
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private suspend fun assertVoiceRejected(label: String, uris: List<Uri>) {
        val failure = runCatching { CustomVoices.install(app, uris) }.exceptionOrNull()
        assertNotNull("Expected $label to be rejected", failure)
        assertTrue("Expected IOException for $label, got $failure", failure is IOException)
    }

    private fun buildTruncatedSfnt(): ByteArray {
        val buf = ByteBuffer.allocate(200).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(0x00010000) // TrueType
        buf.putShort(6)        // numTables
        buf.putShort(64)
        buf.putShort(2)
        buf.putShort(32)
        // Table record pointing beyond EOF
        buf.put("head".toByteArray(Charsets.US_ASCII))
        buf.putInt(0)
        buf.putInt(1000) // offset beyond 200 bytes
        buf.putInt(54)
        return buf.array()
    }

    private fun buildCorruptedHeadMagicTtf(): ByteArray {
        val valid = app.assets.open("reader-fonts/NotoSans-Regular.ttf").use { it.readBytes() }
        val buf = ByteBuffer.wrap(valid).order(ByteOrder.BIG_ENDIAN)
        val numTables = buf.getShort(4).toInt() and 0xFFFF
        for (i in 0 until numTables) {
            val base = 12 + i * 16
            val tag = String(valid, base, 4, Charsets.US_ASCII)
            if (tag == "head") {
                val headOffset = buf.getInt(base + 8)
                // Corrupt head.magicNumber at headOffset + 12
                buf.putInt(headOffset + 12, 0x12345678)
                break
            }
        }
        return valid
    }

    private fun buildMinimalValidOnnxProtobuf(
        modelType: String,
        extraMeta: Map<String, String> = emptyMap(),
    ): ByteArray {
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

        fun writeBytesField(out: ByteArrayOutputStream, field: Int, bytes: ByteArray) {
            writeVarint(out, ((field shl 3) or 2).toLong())
            writeVarint(out, bytes.size.toLong())
            out.write(bytes)
        }

        fun writeStringField(out: ByteArrayOutputStream, field: Int, text: String) {
            writeBytesField(out, field, text.toByteArray(Charsets.UTF_8))
        }

        val graph = ByteArrayOutputStream().apply {
            // node (field 1)
            val node = ByteArrayOutputStream().apply { writeStringField(this, 4, "Identity") }.toByteArray()
            writeBytesField(this, 1, node)
            // input (field 11): ValueInfoProto { name = "input" }
            val inputInfo = ByteArrayOutputStream().apply { writeStringField(this, 1, "input") }.toByteArray()
            val inputLenInfo = ByteArrayOutputStream().apply { writeStringField(this, 1, "input_lengths") }.toByteArray()
            writeBytesField(this, 11, inputInfo)
            writeBytesField(this, 11, inputLenInfo)
            // output (field 12): ValueInfoProto { name = "output" }
            val outputInfo = ByteArrayOutputStream().apply { writeStringField(this, 1, "output") }.toByteArray()
            writeBytesField(this, 12, outputInfo)
        }.toByteArray()

        return ByteArrayOutputStream().apply {
            // ir_version = 8 (field 1, varint)
            writeVarint(this, ((1 shl 3) or 0).toLong())
            writeVarint(this, 8L)
            writeStringField(this, 2, "bookreader-test")
            writeBytesField(this, 7, graph)
            val allMeta = linkedMapOf("model_type" to modelType) + extraMeta
            for ((k, v) in allMeta) {
                val entry = ByteArrayOutputStream().apply {
                    writeStringField(this, 1, k)
                    writeStringField(this, 2, v)
                }.toByteArray()
                writeBytesField(this, 14, entry)
            }
        }.toByteArray()
    }

    private fun openReader(book: Book): ActivityScenario<ReaderActivity> = ActivityScenario.launch(
        Intent(app, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, book.id),
    )

    private fun resetPosition(book: Book, lastResource: Boolean = false) = runBlocking {
        val publication = app.library.open(book)
        try {
            val link = if (lastResource) publication.readingOrder.last() else publication.readingOrder.first()
            val start = requireNotNull(publication.locatorFromLink(link))
            app.library.books.savePosition(book.id, start.toJSON().toString(), 0.0)
        } finally {
            publication.close()
        }
    }

    private fun assertBerthFont(reader: ActivityScenario<ReaderActivity>, family: String) {
        val script = """(() => {
            const fontIsApplied = (doc, el, family) => {
                const primary = doc.defaultView.getComputedStyle(el).fontFamily.split(',')[0].replace(/["']/g, '');
                return primary === family && (family === 'monospace' || [...doc.fonts]
                    .some(font => font.family.replace(/["']/g, '') === family && font.status === 'loaded'));
            };
            const check = (doc) => {
                const p = doc?.getElementById('berth29');
                return !!(p && fontIsApplied(doc, p, '$family'));
            };
            const frames = [...document.querySelectorAll('section iframe')];
            const ok = check(document) || frames.some(frame => check(frame.contentDocument));
            return ok || [document, ...frames.map(f => f.contentDocument)].filter(d => d?.body).map(d => ({
                family: d.defaultView.getComputedStyle(d.getElementById('berth29') || d.body).fontFamily,
                fonts: [...d.fonts].map(f => [f.family, f.status]),
            }));
        })()"""
        val matched = AtomicBoolean(false)
        val observed = ConcurrentHashMap<String, String>()
        await({ "Expected berth 29 in font $family. Observed: $observed" }) {
            reader.onActivity { activity ->
                activity.findViewById<ViewGroup>(android.R.id.content).descendants.filterIsInstance<WebView>()
                    .filter { it.isShown }.forEach { web ->
                        web.evaluateJavascript(script) { result ->
                            if (result == "true") matched.set(true)
                            else if (result != null) observed[web.url.orEmpty()] = result
                        }
                    }
            }
            matched.get()
        }
    }

    private fun control(selector: BySelector) = requireNotNull(device.wait(Until.findObject(selector), 15_000)) {
        "Missing $selector"
    }

    private fun await(message: String, condition: () -> Boolean) = await({ message }, condition)

    private fun await(message: () -> String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 20_000
        do {
            if (condition()) return
            SystemClock.sleep(100)
        } while (SystemClock.elapsedRealtime() < deadline)
        fail(message())
    }
}

package com.sigmoid1723.bookreader

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.PlaybackParams
import android.net.Uri
import android.os.Build
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveEntry
import me.zhanghai.android.libarchive.ArchiveException
import org.json.JSONArray
import org.json.JSONObject

internal enum class CustomVoiceEngineType(val label: String) {
    VITS("VITS / Piper"),
    KOKORO("Kokoro"),
    MATCHA("Matcha"),
    KITTEN("Kitten"),
    SUPERTONIC("Supertonic"),
}

internal enum class VoiceGender(val label: String) {
    FEMALE("Female"),
    MALE("Male"),
    NEUTRAL("Neutral"),
}

internal data class VoiceSpeakerInfo(
    val speakerId: Int,
    val name: String,
    val detail: String,
    val gender: VoiceGender,
    val languageCode: String = "",
)

internal data class CustomVoiceSelection(
    val voiceId: String,
    val speakerId: Int,
)

internal data class RecommendedVoicePack(
    val id: String,
    val title: String,
    val badge: String,
    val sizeLabel: String,
    val voicesLabel: String,
    val detail: String,
    val downloadUrl: String,
)

internal object VoiceSpeakerCatalog {
    private val KOKORO_EN_V019 = listOf(
        "af", "af_bella", "af_nicole", "af_sarah", "af_sky",
        "am_adam", "am_michael",
        "bf_emma", "bf_isabella",
        "bm_george", "bm_lewis",
    )

    private val KOKORO_MULTI_V10 = listOf(
        "af_alloy", "af_aoede", "af_bella", "af_heart", "af_jessica", "af_kore",
        "af_nicole", "af_nova", "af_river", "af_sarah", "af_sky",
        "am_adam", "am_echo", "am_eric", "am_fenrir", "am_liam",
        "am_michael", "am_onyx", "am_puck", "am_santa",
        "bf_alice", "bf_emma", "bf_isabella", "bf_lily",
        "bm_daniel", "bm_fable", "bm_george", "bm_lewis",
        "ef_dora", "em_alex", "em_santa",
        "ff_siwis",
        "hf_alpha", "hf_beta", "hm_omega", "hm_psi",
        "if_sara", "im_nicola",
        "jf_alpha", "jf_gongitsune", "jf_nezumi", "jf_tebukuro", "jm_kumo",
        "pf_dora", "pm_alex", "pm_santa",
        "zf_xiaobei", "zf_xiaoni", "zf_xiaoxiao", "zf_xiaoyi",
        "zm_yunjian", "zm_yunxi", "zm_yunxia", "em_santa",
    )

    private val KOKORO_LANG_LABEL = mapOf(
        'a' to "US",
        'b' to "UK",
        'e' to "ES",
        'f' to "FR",
        'h' to "HI",
        'i' to "IT",
        'j' to "JA",
        'p' to "PT",
        'z' to "ZH",
    )

    private val KOKORO_LANG_CODE = mapOf(
        'a' to "en",
        'b' to "en",
        'e' to "es",
        'f' to "fr",
        'h' to "hi",
        'i' to "it",
        'j' to "ja",
        'p' to "pt",
        'z' to "zh",
    )

    private val SUPERTONIC_VOICES = listOf(
        Triple("Clara (F1)", "Female · Warm", VoiceGender.FEMALE),
        Triple("Nora (F2)", "Female · Clear", VoiceGender.FEMALE),
        Triple("Maya (F3)", "Female · Bright", VoiceGender.FEMALE),
        Triple("Elena (F4)", "Female · Expressive", VoiceGender.FEMALE),
        Triple("Grace (F5)", "Female · Calm", VoiceGender.FEMALE),
        Triple("Arthur (M1)", "Male · Deep", VoiceGender.MALE),
        Triple("Liam (M2)", "Male · Clear", VoiceGender.MALE),
        Triple("Marcus (M3)", "Male · Steady", VoiceGender.MALE),
        Triple("Owen (M4)", "Male · Warm", VoiceGender.MALE),
        Triple("Julian (M5)", "Male · Crisp", VoiceGender.MALE),
    )

    fun speakersFor(voice: CustomVoice): List<VoiceSpeakerInfo> {
        val count = voice.numSpeakers.coerceAtLeast(1)
        if (voice.speakerNames.size >= count) {
            return (0 until count).map { sid -> fromRawSpeakerId(sid, voice.speakerNames[sid]) }
        }
        return when (voice.engineType) {
            CustomVoiceEngineType.KOKORO -> when (count) {
                KOKORO_MULTI_V10.size, 53 -> (0 until count).map { sid ->
                    fromKokoroId(sid, KOKORO_MULTI_V10[sid])
                }
                KOKORO_EN_V019.size -> KOKORO_EN_V019.mapIndexed { sid, raw -> fromKokoroId(sid, raw) }
                else -> (0 until count).map { sid ->
                    val raw = KOKORO_MULTI_V10.getOrNull(sid)
                    if (raw != null && count >= 12) fromKokoroId(sid, raw)
                    else VoiceSpeakerInfo(
                        speakerId = sid,
                        name = "Voice ${sid + 1}",
                        detail = "Voice ${sid + 1}",
                        gender = if (sid % 2 == 0) VoiceGender.FEMALE else VoiceGender.MALE,
                        languageCode = voice.locale.language,
                    )
                }
            }
            CustomVoiceEngineType.KITTEN -> (0 until count).map { sid ->
                val gender = if (sid % 2 == 0) VoiceGender.MALE else VoiceGender.FEMALE
                VoiceSpeakerInfo(
                    speakerId = sid,
                    name = "Voice ${sid + 1}",
                    detail = if (count == 8) "Expressive ${gender.label}" else gender.label,
                    gender = gender,
                    languageCode = voice.locale.language.ifEmpty { "en" },
                )
            }
            CustomVoiceEngineType.SUPERTONIC -> when {
                count == SUPERTONIC_VOICES.size -> SUPERTONIC_VOICES.mapIndexed { sid, (name, detail, gender) ->
                    VoiceSpeakerInfo(
                        speakerId = sid,
                        name = name,
                        detail = detail,
                        gender = gender,
                        languageCode = "",
                    )
                }
                count >= 2 -> {
                    val half = count / 2
                    (0 until count).map { sid ->
                        val isFemale = sid < half
                        val gender = if (isFemale) VoiceGender.FEMALE else VoiceGender.MALE
                        val label = if (isFemale) "Voice F${sid + 1}" else "Voice M${sid - half + 1}"
                        VoiceSpeakerInfo(
                            speakerId = sid,
                            name = label,
                            detail = "${gender.label} style",
                            gender = gender,
                        )
                    }
                }
                else -> listOf(
                    VoiceSpeakerInfo(
                        speakerId = 0,
                        name = "Style 1",
                        detail = "Default style",
                        gender = VoiceGender.NEUTRAL,
                    )
                )
            }
            CustomVoiceEngineType.VITS, CustomVoiceEngineType.MATCHA -> (0 until count).map { sid ->
                VoiceSpeakerInfo(
                    speakerId = sid,
                    name = "Speaker ${sid + 1}",
                    detail = if (count == 1) "Default voice" else "Speaker ${sid + 1}",
                    gender = VoiceGender.NEUTRAL,
                )
            }
        }
    }

    fun speakerInfo(voice: CustomVoice, speakerId: Int): VoiceSpeakerInfo {
        val list = speakersFor(voice)
        val clamped = speakerId.coerceIn(0, list.lastIndex)
        return list[clamped]
    }

    private fun fromKokoroId(sid: Int, raw: String): VoiceSpeakerInfo {
        val clean = raw.lowercase(Locale.US)
        val first = clean.getOrNull(0)
        val lang = first?.let { KOKORO_LANG_LABEL[it] }.orEmpty()
        val langCode = first?.let { KOKORO_LANG_CODE[it] }.orEmpty()
        val gender = when (clean.getOrNull(1)) {
            'f' -> VoiceGender.FEMALE
            'm' -> VoiceGender.MALE
            else -> VoiceGender.NEUTRAL
        }
        val given = clean.substringAfter('_', "").takeIf { it.isNotEmpty() }
            ?.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
            ?: "Default"
        val detail = listOfNotNull(lang.takeIf { it.isNotEmpty() }, gender.label.takeUnless { gender == VoiceGender.NEUTRAL })
            .joinToString(" ")
            .ifEmpty { "Voice ${sid + 1}" }
        return VoiceSpeakerInfo(
            speakerId = sid,
            name = given,
            detail = detail,
            gender = gender,
            languageCode = langCode,
        )
    }

    private fun fromRawSpeakerId(sid: Int, raw: String): VoiceSpeakerInfo {
        val trimmed = raw.trim()
        if (trimmed.matches(Regex("^[a-z]{2}_[a-z0-9]+$", RegexOption.IGNORE_CASE))) {
            return fromKokoroId(sid, trimmed)
        }
        val lower = trimmed.lowercase(Locale.US)
        val gender = when {
            lower.endsWith("_f") || "female" in lower || lower.startsWith("af_") || lower.startsWith("bf_") -> VoiceGender.FEMALE
            lower.endsWith("_m") || "male" in lower || lower.startsWith("am_") || lower.startsWith("bm_") -> VoiceGender.MALE
            else -> VoiceGender.NEUTRAL
        }
        val niceName = trimmed.replace('_', ' ').replace('-', ' ').trim()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .joinToString(" ") { part ->
                part.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
            }
            .ifEmpty { "Speaker ${sid + 1}" }
        val detail = if (gender != VoiceGender.NEUTRAL) gender.label else "Speaker ${sid + 1}"
        return VoiceSpeakerInfo(speakerId = sid, name = niceName, detail = detail, gender = gender)
    }
}

internal data class CustomVoice(
    val id: String,
    val name: String,
    val engineType: CustomVoiceEngineType,
    val languageTag: String,
    val sampleRate: Int,
    val numSpeakers: Int,
    val totalBytes: Long,
    val addedAt: Long,
    val modelFile: String,
    val vocoderFile: String = "",
    val voicesFile: String = "",
    val tokensFile: String = "",
    val lexiconFile: String = "",
    val dataDir: String = "",
    val dictDir: String = "",
    val ruleFsts: String = "",
    val noiseScale: Float = 0.667f,
    val noiseScaleW: Float = 0.8f,
    val lengthScale: Float = 1.0f,
    val textEncoderFile: String = "",
    val vectorEstimatorFile: String = "",
    val ttsJsonFile: String = "",
    val unicodeIndexerFile: String = "",
    val voiceStyleFile: String = "",
    val speakerNames: List<String> = emptyList(),
) {
    val preferenceValue: String get() = "${CustomVoices.VOICE_PREFIX}$id"

    fun preferenceValue(speakerId: Int): String =
        if (speakerId <= 0) preferenceValue else "${CustomVoices.VOICE_PREFIX}$id:$speakerId"

    val locale: Locale
        get() = languageTag.takeIf { it.isNotBlank() }
            ?.let { Locale.forLanguageTag(it.replace('_', '-')) }
            ?: Locale.ROOT

    fun displaySubtitle(): String = buildString {
        append("Custom")
        val localeLabel = locale.takeIf { it.language.isNotEmpty() }?.getDisplayName()?.takeIf { it.isNotBlank() }
        if (localeLabel != null) append(" · $localeLabel")
        append(" · ${engineType.label}")
        if (numSpeakers > 1) append(" · $numSpeakers voices")
        if (sampleRate > 0) append(" · ${sampleRate / 1000} kHz")
    }
}

internal data class OnnxInspection(
    val irVersion: Long,
    val producerName: String,
    val nodeCount: Int,
    val inputs: List<String>,
    val outputs: List<String>,
    val metadata: Map<String, String>,
)

internal object OnnxModelInspector {
    private const val WIRE_VARINT = 0
    private const val WIRE_64BIT = 1
    private const val WIRE_LENGTH_DELIMITED = 2
    private const val WIRE_32BIT = 5
    private const val MAX_STRING_BYTES = 1024 * 1024
    private const val MAX_METADATA_ENTRIES = 256

    private val NON_TTS_HINTS = listOf(
        "whisper", "paraformer", "zipformer", "transducer", "nemo", "sense_voice",
        "moonshine", "silero", "vad", "punctuation", "speaker", "audio_tagging", "ced",
    )

    fun inspect(file: File): OnnxInspection {
        if (!file.isFile || file.length() < 32L) {
            throw IOException("The ONNX model file “${file.name}” is empty or too small.")
        }
        var irVersion = -1L
        var producerName = ""
        var hasGraph = false
        var nodeCount = 0
        val inputs = mutableListOf<String>()
        val outputs = mutableListOf<String>()
        val metadata = LinkedHashMap<String, String>()

        BufferedInputStream(file.inputStream(), 64 * 1024).use { raw ->
            val reader = ProtoReader(raw, file.length())
            while (reader.remaining > 0L) {
                val tag = reader.readVarint()
                val fieldNumber = (tag ushr 3).toInt()
                val wireType = (tag and 0x7L).toInt()
                if (fieldNumber <= 0) throw IOException("The ONNX model file “${file.name}” has an invalid header.")
                when {
                    fieldNumber == 1 && wireType == WIRE_VARINT -> irVersion = reader.readVarint()
                    fieldNumber == 2 && wireType == WIRE_LENGTH_DELIMITED -> {
                        producerName = reader.readBoundedString(MAX_STRING_BYTES)
                    }
                    fieldNumber == 7 && wireType == WIRE_LENGTH_DELIMITED -> {
                        hasGraph = true
                        val graphLen = reader.readLength()
                        val graphEnd = reader.remaining - graphLen
                        while (reader.remaining > graphEnd) {
                            val gTag = reader.readVarint()
                            val gField = (gTag ushr 3).toInt()
                            val gWire = (gTag and 0x7L).toInt()
                            if (gField <= 0) throw IOException("The ONNX graph in “${file.name}” is damaged.")
                            when {
                                gField == 1 && gWire == WIRE_LENGTH_DELIMITED -> {
                                    nodeCount += 1
                                    reader.skipLengthDelimited()
                                }
                                gField == 11 && gWire == WIRE_LENGTH_DELIMITED -> {
                                    readValueInfoName(reader)?.let { if (inputs.size < 64) inputs += it }
                                }
                                gField == 12 && gWire == WIRE_LENGTH_DELIMITED -> {
                                    readValueInfoName(reader)?.let { if (outputs.size < 64) outputs += it }
                                }
                                else -> reader.skipField(gWire)
                            }
                        }
                        if (reader.remaining != graphEnd) {
                            throw IOException("The ONNX graph in “${file.name}” is truncated.")
                        }
                    }
                    fieldNumber == 14 && wireType == WIRE_LENGTH_DELIMITED -> {
                        readMetadataEntry(reader)?.let { (k, v) ->
                            if (metadata.size < MAX_METADATA_ENTRIES) metadata[k] = v
                        }
                    }
                    else -> reader.skipField(wireType)
                }
            }
        }

        if (irVersion !in 1L..20L) {
            throw IOException("“${file.name}” is not a valid ONNX model file.")
        }
        if (!hasGraph || nodeCount <= 0 || inputs.isEmpty() || outputs.isEmpty()) {
            throw IOException("“${file.name}” does not contain a runnable ONNX computation graph.")
        }
        val declaredType = metadata["model_type"]?.lowercase(Locale.US).orEmpty()
        if (declaredType.isNotEmpty() && NON_TTS_HINTS.any { it in declaredType }) {
            throw IOException("“${file.name}” is not a text-to-speech voice model ($declaredType).")
        }
        return OnnxInspection(
            irVersion = irVersion,
            producerName = producerName,
            nodeCount = nodeCount,
            inputs = inputs,
            outputs = outputs,
            metadata = metadata,
        )
    }

    private fun readValueInfoName(reader: ProtoReader): String? {
        val len = reader.readLength()
        val end = reader.remaining - len
        var name: String? = null
        while (reader.remaining > end) {
            val tag = reader.readVarint()
            val field = (tag ushr 3).toInt()
            val wire = (tag and 0x7L).toInt()
            if (field == 1 && wire == WIRE_LENGTH_DELIMITED) {
                name = reader.readBoundedString(4096)
            } else {
                reader.skipField(wire)
            }
        }
        if (reader.remaining != end) throw IOException("Truncated ONNX value info entry.")
        return name
    }

    private fun readMetadataEntry(reader: ProtoReader): Pair<String, String>? {
        val len = reader.readLength()
        val end = reader.remaining - len
        var key: String? = null
        var value = ""
        while (reader.remaining > end) {
            val tag = reader.readVarint()
            val field = (tag ushr 3).toInt()
            val wire = (tag and 0x7L).toInt()
            when {
                field == 1 && wire == WIRE_LENGTH_DELIMITED -> key = reader.readBoundedString(4096)
                field == 2 && wire == WIRE_LENGTH_DELIMITED -> value = reader.readBoundedString(65536)
                else -> reader.skipField(wire)
            }
        }
        if (reader.remaining != end) throw IOException("Truncated ONNX metadata entry.")
        return key?.takeIf { it.isNotEmpty() }?.let { it to value }
    }

    private class ProtoReader(private val input: InputStream, totalBytes: Long) {
        var remaining: Long = totalBytes
            private set

        private fun readByte(): Int {
            if (remaining <= 0L) throw EOFException("Unexpected end of ONNX file.")
            val b = input.read()
            if (b < 0) throw EOFException("Unexpected end of ONNX file.")
            remaining -= 1L
            return b
        }

        fun readVarint(): Long {
            var shift = 0
            var result = 0L
            while (shift < 64) {
                val b = readByte()
                result = result or ((b.toLong() and 0x7FL) shl shift)
                if ((b and 0x80) == 0) return result
                shift += 7
            }
            throw IOException("Malformed varint in ONNX file.")
        }

        fun readLength(): Long {
            val len = readVarint()
            if (len < 0L || len > remaining) {
                throw IOException("ONNX file has an out-of-bounds field length.")
            }
            return len
        }

        fun readBoundedString(maxBytes: Int): String {
            val len = readLength()
            if (len > maxBytes) {
                skipExactly(len)
                return ""
            }
            val bytes = ByteArray(len.toInt())
            var offset = 0
            while (offset < bytes.size) {
                val read = input.read(bytes, offset, bytes.size - offset)
                if (read <= 0) throw EOFException("Unexpected end of ONNX file.")
                offset += read
                remaining -= read.toLong()
            }
            return String(bytes, Charsets.UTF_8)
        }

        fun skipLengthDelimited() {
            val len = readLength()
            skipExactly(len)
        }

        fun skipField(wireType: Int) {
            when (wireType) {
                WIRE_VARINT -> readVarint()
                WIRE_64BIT -> skipExactly(8L)
                WIRE_LENGTH_DELIMITED -> skipLengthDelimited()
                WIRE_32BIT -> skipExactly(4L)
                else -> throw IOException("Unsupported protobuf wire type ($wireType) in ONNX file.")
            }
        }

        private fun skipExactly(count: Long) {
            if (count < 0L || count > remaining) throw IOException("ONNX file is truncated.")
            var left = count
            val scratch = ByteArray(8192)
            while (left > 0L) {
                val skipped = input.skip(left)
                if (skipped > 0L) {
                    left -= skipped
                    remaining -= skipped
                } else {
                    val toRead = minOf(left, scratch.size.toLong()).toInt()
                    val read = input.read(scratch, 0, toRead)
                    if (read <= 0) throw EOFException("Unexpected end of ONNX file.")
                    left -= read.toLong()
                    remaining -= read.toLong()
                }
            }
        }
    }
}

internal object CustomVoices {
    internal const val VOICE_PREFIX = "custom:"
    internal const val VOICE_PACKS_GUIDE_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/tag/tts-models"
    internal val RECOMMENDED_VOICE_PACKS: List<RecommendedVoicePack> = listOf(
        RecommendedVoicePack(
            id = "supertonic-2-lite",
            title = "Supertonic 2 Lite",
            badge = "Fastest · Low-end phones",
            sizeLabel = "81 MB",
            voicesLabel = "10 voices (5F + 5M)",
            detail = "Best for older or budget phones. Ultra-fast offline narration (EN, ES, FR, PT, KO) with zero skipped character names.",
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/sherpa-onnx-supertonic-tts-int8-2026-03-06.tar.bz2",
        ),
        RecommendedVoicePack(
            id = "supertonic-3-multi",
            title = "Supertonic 3 Multilingual",
            badge = "Best overall",
            sizeLabel = "122 MB",
            voicesLabel = "10 voices (5F + 5M)",
            detail = "Upgraded reading accuracy across 31 languages with fast flow-matching and zero skipped names.",
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2",
        ),
        RecommendedVoicePack(
            id = "kokoro-int8-multi",
            title = "Kokoro-82M Multi-Lang",
            badge = "Flagship phones only",
            sizeLabel = "126 MB",
            voicesLabel = "54 voices (28 English)",
            detail = "Largest cast variety for high-end CPUs. Heavier on battery and slower on mid/low-end phones.",
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-int8-multi-lang-v1_0.tar.bz2",
        ),
    )
    internal val DEFAULT_CLARA_PACK: RecommendedVoicePack
        get() = RECOMMENDED_VOICE_PACKS.first()
    internal val PICKER_MIME_TYPES = arrayOf("*/*")

    private const val DIR_NAME = "custom-voices"
    private const val CATALOG_FILE = "catalog.json"
    private const val COPY_BUFFER_BYTES = 64 * 1024
    private const val MAX_ARCHIVE_FILES = 3_000
    private const val MAX_SINGLE_FILE_BYTES = 450L * 1024L * 1024L
    private const val MAX_TOTAL_BYTES = 650L * 1024L * 1024L
    private const val MAX_TOKENS_BYTES = 5L * 1024L * 1024L
    private const val MAX_JSON_BYTES = 5L * 1024L * 1024L

    private val VALID_ID = Regex("^[0-9a-f]{64}$")
    private val REQUIRED_ESPEAK_FILES = listOf("phontab", "phonindex", "phondata", "intonations")
    private val installMutex = Mutex()
    private val verifiedIntegrity = ConcurrentHashMap<String, Boolean>()

    // Instrumentation can supply local voice archive/file URIs without invoking the external DocumentsUI picker.
    internal var voiceImportOverride: (() -> List<Uri>?)? = null
    // Instrumentation can override audio preview synthesis when using synthetic test voices.
    internal var previewOverride: (suspend (CustomVoice, String, Float) -> Boolean)? = null

    fun parsePreference(preferenceValue: String?): CustomVoiceSelection? {
        if (preferenceValue == null || !preferenceValue.startsWith(VOICE_PREFIX)) return null
        val payload = preferenceValue.removePrefix(VOICE_PREFIX)
        val colon = payload.indexOf(':')
        val rawId = (if (colon >= 0) payload.substring(0, colon) else payload).lowercase(Locale.US)
        if (!VALID_ID.matches(rawId)) return null
        val speakerId = if (colon >= 0) {
            payload.substring(colon + 1).toIntOrNull()?.takeIf { it >= 0 } ?: return null
        } else 0
        return CustomVoiceSelection(voiceId = rawId, speakerId = speakerId)
    }

    fun customVoiceId(preferenceValue: String?): String? = parsePreference(preferenceValue)?.voiceId

    fun isCustomPreference(preferenceValue: String?): Boolean = parsePreference(preferenceValue) != null

    fun openVoicePacksGuide(context: Context): Boolean = openVoicePackDownload(context, VOICE_PACKS_GUIDE_URL)

    fun openVoicePackDownload(context: Context, url: String): Boolean = runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    }.getOrDefault(false)

    internal fun supertonicLanguageCode(languageTag: String?): String {
        val code = languageTag.orEmpty().trim()
            .substringBefore('-')
            .substringBefore('_')
            .lowercase(Locale.US)
        return if (code.length == 2 && code.all { it in 'a'..'z' }) code else "en"
    }

    private fun rootDirectory(context: Context): File = File(context.filesDir, DIR_NAME)

    private fun catalogFile(context: Context): File = File(rootDirectory(context), CATALOG_FILE)

    fun voiceDirectory(context: Context, voiceId: String): File = File(rootDirectory(context), voiceId)

    fun list(context: Context): List<CustomVoice> {
        val root = rootDirectory(context)
        val catalog = File(root, CATALOG_FILE)
        if (!catalog.isFile) return emptyList()
        val raw = runCatching { catalog.readText(Charsets.UTF_8) }.getOrNull() ?: return emptyList()
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val result = mutableListOf<CustomVoice>()
        val seenIds = HashSet<String>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optString("id", "").lowercase(Locale.US)
            if (!VALID_ID.matches(id) || !seenIds.add(id)) continue
            val engineType = CustomVoiceEngineType.entries.firstOrNull { it.name == obj.optString("engineType") }
                ?: continue
            val modelFile = obj.optString("modelFile", "")
            val tokensFile = obj.optString("tokensFile", "")
            if (modelFile.isBlank() || (engineType != CustomVoiceEngineType.SUPERTONIC && tokensFile.isBlank())) continue
            val speakersArr = obj.optJSONArray("speakerNames")
            val speakerNames = if (speakersArr != null) {
                (0 until speakersArr.length()).mapNotNull { idx ->
                    speakersArr.optString(idx, "").takeIf { it.isNotBlank() }
                }
            } else emptyList()
            val numSpeakers = obj.optInt("numSpeakers", 1).coerceAtLeast(1)
            val rawName = CustomFonts.sanitizeDisplayName(obj.optString("name", "")).ifEmpty { "Custom voice" }
            val normalizedName = if (engineType == CustomVoiceEngineType.KOKORO &&
                (rawName.equals("Model.int8", ignoreCase = true) ||
                    rawName.equals("Model.fp16", ignoreCase = true) ||
                    rawName.equals("Model", ignoreCase = true))
            ) {
                if (numSpeakers > 11) "Kokoro Multi-Lang" else "Kokoro English"
            } else rawName
            val voice = CustomVoice(
                id = id,
                name = normalizedName,
                engineType = engineType,
                languageTag = obj.optString("languageTag", ""),
                sampleRate = obj.optInt("sampleRate", 22_050),
                numSpeakers = numSpeakers,
                totalBytes = obj.optLong("totalBytes", 0L),
                addedAt = obj.optLong("addedAt", 0L),
                modelFile = modelFile,
                vocoderFile = obj.optString("vocoderFile", ""),
                voicesFile = obj.optString("voicesFile", ""),
                tokensFile = tokensFile,
                lexiconFile = obj.optString("lexiconFile", ""),
                dataDir = obj.optString("dataDir", ""),
                dictDir = obj.optString("dictDir", ""),
                ruleFsts = obj.optString("ruleFsts", ""),
                noiseScale = obj.optDouble("noiseScale", 0.667).toFloat(),
                noiseScaleW = obj.optDouble("noiseScaleW", 0.8).toFloat(),
                lengthScale = obj.optDouble("lengthScale", 1.0).toFloat(),
                textEncoderFile = obj.optString("textEncoderFile", ""),
                vectorEstimatorFile = obj.optString("vectorEstimatorFile", ""),
                ttsJsonFile = obj.optString("ttsJsonFile", ""),
                unicodeIndexerFile = obj.optString("unicodeIndexerFile", ""),
                voiceStyleFile = obj.optString("voiceStyleFile", ""),
                speakerNames = speakerNames,
            )
            if (hasRequiredFilesOnDisk(context, voice)) {
                result += voice
            }
        }
        return result.sortedWith(compareByDescending<CustomVoice> { it.addedAt }.thenBy { it.name.lowercase(Locale.ROOT) })
    }

    fun findValid(context: Context, idOrPreference: String?): CustomVoice? {
        val id = customVoiceId(idOrPreference)
            ?: idOrPreference?.lowercase(Locale.US)?.takeIf { VALID_ID.matches(it) }
            ?: return null
        return list(context).firstOrNull { it.id == id }
    }

    fun buildValidationSpec(context: Context, voice: CustomVoice): NativeVoiceValidationSpec {
        val dir = voiceDirectory(context, voice.id)
        return buildSpecFromDir(
            dir = dir,
            engineType = voice.engineType,
            modelFile = voice.modelFile,
            vocoderFile = voice.vocoderFile,
            voicesFile = voice.voicesFile,
            tokensFile = voice.tokensFile,
            lexiconFile = voice.lexiconFile,
            dataDir = voice.dataDir,
            dictDir = voice.dictDir,
            ruleFsts = voice.ruleFsts,
            noiseScale = voice.noiseScale,
            noiseScaleW = voice.noiseScaleW,
            lengthScale = voice.lengthScale,
            languageTag = voice.languageTag,
            textEncoderFile = voice.textEncoderFile,
            vectorEstimatorFile = voice.vectorEstimatorFile,
            ttsJsonFile = voice.ttsJsonFile,
            unicodeIndexerFile = voice.unicodeIndexerFile,
            voiceStyleFile = voice.voiceStyleFile,
        )
    }

    fun verifyIntegrity(context: Context, voice: CustomVoice): Boolean {
        if (!hasRequiredFilesOnDisk(context, voice)) {
            verifiedIntegrity.remove(voice.id)
            return false
        }
        if (verifiedIntegrity[voice.id] == true) return true
        val dir = voiceDirectory(context, voice.id)
        val model = safeResolveInside(dir, voice.modelFile) ?: return false
        val actualHash = runCatching { sha256Hex(model) }.getOrNull() ?: return false
        val ok = actualHash == voice.id
        if (ok) verifiedIntegrity[voice.id] = true
        return ok
    }

    internal fun clearIntegrityCache() {
        verifiedIntegrity.clear()
    }

    suspend fun install(context: Context, uris: List<Uri>): CustomVoice = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) throw IOException("No voice files were selected.")
        installMutex.withLock {
            val root = rootDirectory(context)
            root.mkdirs()
            val stageDir = File(root, "staging-${UUID.randomUUID()}")
            stageDir.mkdirs()
            try {
                val primaryDisplayName = stageInputs(context, uris, stageDir)
                val normalizedRoot = unwrapSingleTopDirectory(stageDir)
                val prepared = inspectAndPrepareStagedVoice(normalizedRoot, primaryDisplayName)
                val nativeResult = CustomVoiceValidatorClient.validate(context, prepared.spec)

                val modelFile = File(normalizedRoot, prepared.modelFile)
                val id = sha256Hex(modelFile)
                val existingList = list(context)
                existingList.firstOrNull { it.id == id }?.let { return@withLock it }

                val finalDir = voiceDirectory(context, id)
                if (finalDir.exists()) finalDir.deleteRecursively()
                if (!normalizedRoot.renameTo(finalDir)) {
                    normalizedRoot.copyRecursively(finalDir, overwrite = true)
                }

                val languageTag = prepared.languageTag.ifBlank { nativeResult.language }
                val cleanName = disambiguateName(prepared.displayName, existingList.map { it.name })
                val installed = CustomVoice(
                    id = id,
                    name = cleanName,
                    engineType = prepared.engineType,
                    languageTag = languageTag,
                    sampleRate = nativeResult.sampleRate,
                    numSpeakers = nativeResult.numSpeakers,
                    totalBytes = directorySizeBytes(finalDir),
                    addedAt = System.currentTimeMillis(),
                    modelFile = prepared.modelFile,
                    vocoderFile = prepared.vocoderFile,
                    voicesFile = prepared.voicesFile,
                    tokensFile = prepared.tokensFile,
                    lexiconFile = prepared.lexiconFile,
                    dataDir = prepared.dataDir,
                    dictDir = prepared.dictDir,
                    ruleFsts = prepared.ruleFsts,
                    noiseScale = prepared.noiseScale,
                    noiseScaleW = prepared.noiseScaleW,
                    lengthScale = prepared.lengthScale,
                    textEncoderFile = prepared.textEncoderFile,
                    vectorEstimatorFile = prepared.vectorEstimatorFile,
                    ttsJsonFile = prepared.ttsJsonFile,
                    unicodeIndexerFile = prepared.unicodeIndexerFile,
                    voiceStyleFile = prepared.voiceStyleFile,
                    speakerNames = prepared.speakerNames,
                )
                verifiedIntegrity[id] = true
                saveCatalog(context, listOf(installed) + existingList)
                installed
            } finally {
                stageDir.deleteRecursively()
            }
        }
    }

    suspend fun remove(context: Context, id: String): Boolean = withContext(Dispatchers.IO) {
        installMutex.withLock {
            val current = list(context)
            val target = current.firstOrNull { it.id == id } ?: return@withLock false
            val updated = current.filterNot { it.id == id }
            saveCatalog(context, updated)
            verifiedIntegrity.remove(id)
            voiceDirectory(context, id).deleteRecursively()
            // Clear any per-book voice references pointing to the removed custom voice (including speaker IDs).
            val readAloudPrefs = ReadAloudService.settings(context)
            val keysToRemove = readAloudPrefs.all.entries
                .filter { (key, value) -> key.startsWith("voice:") && customVoiceId(value as? String) == id }
                .map { it.key }
            if (keysToRemove.isNotEmpty()) {
                readAloudPrefs.edit().apply {
                    keysToRemove.forEach { remove(it) }
                }.apply()
            }
            if (customVoiceId(ReadAloudPrefs.getDefaultNarratorVoice(context)) == id) {
                ReadAloudPrefs.setDefaultNarratorVoice(context, null)
            }
            runCatching {
                (context.applicationContext as? BookreaderApp)?.library?.books
                    ?.clearCustomVoiceAssignments("${VOICE_PREFIX}$id")
            }
            true
        }
    }

    internal fun orderKokoroLexicons(paths: List<String>, languageTag: String): List<String> {
        val preferGb = languageTag.equals("en-GB", ignoreCase = true) ||
            languageTag.equals("en_GB", ignoreCase = true)
        return paths.sortedWith(compareBy<String>({ path ->
            val name = path.substringAfterLast('/').lowercase(Locale.US)
            when {
                preferGb && name.contains("lexicon-gb-en") -> 0
                preferGb && name.contains("lexicon-us-en") -> 1
                !preferGb && name.contains("lexicon-us-en") -> 0
                !preferGb && name.contains("lexicon-gb-en") -> 1
                else -> 2
            }
        }, { it.substringAfterLast('/').lowercase(Locale.US) }))
    }

    internal fun filterRuleFsts(
        paths: List<String>,
        engineType: CustomVoiceEngineType,
        languageTag: String,
    ): List<String> {
        if (engineType != CustomVoiceEngineType.KOKORO) return paths
        if (languageTag.startsWith("zh", ignoreCase = true)) return paths
        return paths.filterNot { path ->
            path.substringAfterLast('/').endsWith("-zh.fst", ignoreCase = true)
        }
    }

    suspend fun preview(
        context: Context,
        voice: CustomVoice,
        sample: String,
        speed: Float,
        speakerId: Int = 0,
    ): Boolean {
        previewOverride?.let { return it(voice, sample, speed) }
        return withContext(Dispatchers.IO) {
            if (!verifyIntegrity(context, voice)) return@withContext false
            val audio = context.getSystemService(AudioManager::class.java)
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val cancelled = AtomicBoolean(false)
            val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
                if (change < 0) cancelled.set(true)
            }
            val focusRequest = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(attributes)
                    .setOnAudioFocusChangeListener(focusListener)
                    .build()
            } else null
            val focusGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audio.requestAudioFocus(focusRequest!!)
            } else {
                @Suppress("DEPRECATION")
                audio.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            }
            if (focusGranted != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return@withContext false

            var tts: OfflineTts? = null
            var track: AudioTrack? = null
            try {
                val spec = buildValidationSpec(context, voice)
                tts = OfflineTts(assetManager = null, config = spec.toOfflineTtsConfig(numThreads = 2))
                val sampleRate = tts.sampleRate().takeIf { it in 8_000..96_000 } ?: voice.sampleRate
                val clampedSpeed = SpeechSpeed.sanitize(speed)
                val ttsSpeed = clampedSpeed.coerceIn(0.5f, 2.0f)
                val trackSpeed = (clampedSpeed / ttsSpeed).coerceIn(0.5f, 2.5f)
                val minBuffer = AudioTrack.getMinBufferSize(
                    sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT,
                ).coerceAtLeast(4096)
                val bufferBytes = maxOf(minBuffer * 4, sampleRate * 4)
                val bufferFrames = (bufferBytes / 4).coerceAtLeast(1024)
                track = AudioTrack.Builder()
                    .setAudioAttributes(attributes)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(bufferBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                if (kotlin.math.abs(trackSpeed - 1.0f) > 0.01f) {
                    runCatching { track.playbackParams = PlaybackParams().setSpeed(trackSpeed) }
                }

                var wroteAny = false
                var trackPlaying = false
                var chunkCount = 0
                val clampedSid = speakerId.coerceIn(0, (tts.numSpeakers() - 1).coerceAtLeast(0))
                val coroutineCtx = currentCoroutineContext()
                val normalizedSample = TtsTextNormalizer.normalizeForNeuralTts(sample).ifBlank { "Hello." }
                val onChunk: (FloatArray) -> Int = { rawSamples ->
                    if (cancelled.get() || !coroutineCtx.isActive) {
                        0
                    } else {
                        if (rawSamples.isNotEmpty()) {
                            wroteAny = true
                            val samples = PcmAudioConditioner.condition(
                                samples = rawSamples,
                                sampleRate = sampleRate,
                                fadeIn = chunkCount == 0,
                                fadeOut = false,
                            )
                            chunkCount += 1
                            var offset = 0
                            if (!trackPlaying && samples.isNotEmpty() && !cancelled.get() && coroutineCtx.isActive) {
                                val preRollCount = minOf(samples.size, (bufferFrames / 2).coerceAtLeast(1024))
                                val preWritten = track.write(
                                    samples, 0, preRollCount, AudioTrack.WRITE_BLOCKING,
                                )
                                if (preWritten > 0) {
                                    offset += preWritten
                                    runCatching { track.play() }
                                    trackPlaying = true
                                }
                            }
                            while (offset < samples.size && !cancelled.get() && coroutineCtx.isActive) {
                                val written = track.write(
                                    samples, offset, samples.size - offset, AudioTrack.WRITE_BLOCKING,
                                )
                                if (written <= 0) break
                                offset += written
                            }
                        }
                        if (cancelled.get() || !coroutineCtx.isActive) 0 else 1
                    }
                }
                if (voice.engineType == CustomVoiceEngineType.SUPERTONIC) {
                    val config = GenerationConfig(
                        sid = clampedSid,
                        speed = ttsSpeed,
                        numSteps = 5,
                        extra = mapOf("lang" to supertonicLanguageCode(voice.languageTag)),
                    )
                    tts.generateWithConfigAndCallback(text = normalizedSample, config = config, callback = onChunk)
                } else {
                    tts.generateWithCallback(text = normalizedSample, sid = clampedSid, speed = ttsSpeed, callback = onChunk)
                }
                wroteAny && !cancelled.get()
            } catch (e: CancellationException) {
                cancelled.set(true)
                throw e
            } catch (_: Throwable) {
                false
            } finally {
                runCatching {
                    track?.pause()
                    track?.flush()
                    track?.stop()
                    track?.release()
                }
                runCatching { tts?.release() }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    audio.abandonAudioFocusRequest(focusRequest!!)
                } else {
                    @Suppress("DEPRECATION")
                    audio.abandonAudioFocus(focusListener)
                }
            }
        }
    }

    private enum class ArchiveKind { ZIP, TAR_BZ2, TAR_GZ, TAR, LOOSE }

    private fun detectArchiveKind(file: File, fileName: String): ArchiveKind {
        val header = ByteArray(512)
        val read = file.inputStream().use { it.read(header) }
        if (read >= 4 && header[0] == 0x50.toByte() && header[1] == 0x4B.toByte() &&
            (header[2] == 0x03.toByte() || header[2] == 0x05.toByte())
        ) {
            return ArchiveKind.ZIP
        }
        if (read >= 3 && header[0] == 'B'.code.toByte() && header[1] == 'Z'.code.toByte() && header[2] == 'h'.code.toByte()) {
            return ArchiveKind.TAR_BZ2
        }
        if (read >= 2 && header[0] == 0x1F.toByte() && header[1] == 0x8B.toByte()) {
            return ArchiveKind.TAR_GZ
        }
        if (read >= 262 && String(header, 257, 5, Charsets.US_ASCII) == "ustar") {
            return ArchiveKind.TAR
        }
        if (fileName.endsWith(".zip", ignoreCase = true)) {
            throw IOException("“$fileName” is not a valid ZIP archive.")
        }
        if (fileName.endsWith(".tar.bz2", ignoreCase = true) || fileName.endsWith(".tbz2", ignoreCase = true)) {
            throw IOException("“$fileName” is not a valid .tar.bz2 archive.")
        }
        if (fileName.endsWith(".tar.gz", ignoreCase = true) || fileName.endsWith(".tgz", ignoreCase = true)) {
            throw IOException("“$fileName” is not a valid .tar.gz archive.")
        }
        return ArchiveKind.LOOSE
    }

    private fun stageInputs(context: Context, uris: List<Uri>, stageDir: File): String {
        val stageCanonical = stageDir.canonicalPath
        var totalWritten = 0L
        var fileCount = 0
        var firstName: String? = null
        val buffer = ByteArray(COPY_BUFFER_BYTES)

        fun copyBounded(input: InputStream, dest: File) {
            fileCount += 1
            if (fileCount > MAX_ARCHIVE_FILES) {
                throw IOException("This voice package contains too many files (maximum $MAX_ARCHIVE_FILES).")
            }
            dest.parentFile?.mkdirs()
            var fileBytes = 0L
            dest.outputStream().use { out ->
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    fileBytes += read
                    totalWritten += read
                    if (fileBytes > MAX_SINGLE_FILE_BYTES) {
                        throw IOException("A file inside this voice package exceeds the 450 MB limit.")
                    }
                    if (totalWritten > MAX_TOTAL_BYTES) {
                        throw IOException("This voice package exceeds the 650 MB uncompressed size limit.")
                    }
                    out.write(buffer, 0, read)
                }
            }
        }

        fun resolveSafeEntry(rawName: String): File {
            val normalized = rawName.replace('\\', '/').trimStart('/')
            if (normalized.isEmpty() || normalized.contains('\u0000')) {
                throw IOException("Voice archive contains an invalid entry path.")
            }
            val segments = normalized.split('/')
            if (segments.any { it == ".." }) {
                throw IOException("Voice archive contains an unsafe path ($rawName).")
            }
            val dest = File(stageDir, normalized)
            val canonical = dest.canonicalPath
            if (canonical != stageCanonical && !canonical.startsWith(stageCanonical + File.separator)) {
                throw IOException("Voice archive contains an unsafe path ($rawName).")
            }
            return dest
        }

        fun extractTarArchive(archiveFile: File, kind: ArchiveKind) {
            val archive = Archive.readNew()
            val directBuffer = ByteBuffer.allocateDirect(COPY_BUFFER_BYTES)
            try {
                Archive.readSupportFormatTar(archive)
                Archive.readSupportFormatGnutar(archive)
                when (kind) {
                    ArchiveKind.TAR_BZ2 -> Archive.readSupportFilterBzip2(archive)
                    ArchiveKind.TAR_GZ -> Archive.readSupportFilterGzip(archive)
                    ArchiveKind.TAR -> Archive.readSupportFilterNone(archive)
                    else -> throw IOException("Unsupported tar archive.")
                }
                Archive.readOpenFileName(archive, archiveFile.absolutePath.toByteArray(), COPY_BUFFER_BYTES.toLong())
                while (true) {
                    val entry = Archive.readNextHeader(archive)
                    if (entry == 0L) break
                    val filetype = ArchiveEntry.filetype(entry)
                    if (filetype != ArchiveEntry.AE_IFDIR && filetype != ArchiveEntry.AE_IFREG) continue
                    val name = ArchiveEntry.pathname(entry)?.decodeToString()?.trimEnd('/') ?: continue
                    if (name.isEmpty()) continue
                    val dest = resolveSafeEntry(name)
                    if (filetype == ArchiveEntry.AE_IFDIR) {
                        dest.mkdirs()
                    } else {
                        fileCount += 1
                        if (fileCount > MAX_ARCHIVE_FILES) {
                            throw IOException("Voice archive contains too many files.")
                        }
                        dest.parentFile?.mkdirs()
                        var written = 0L
                        dest.outputStream().use { out ->
                            while (true) {
                                directBuffer.clear()
                                Archive.readData(archive, directBuffer)
                                val length = directBuffer.position()
                                if (length <= 0) break
                                written += length
                                totalWritten += length
                                if (written > MAX_SINGLE_FILE_BYTES) {
                                    throw IOException("A voice file (${dest.name}) exceeds the 450 MB size limit.")
                                }
                                if (totalWritten > MAX_TOTAL_BYTES) {
                                    throw IOException("Voice archive exceeds the 650 MB uncompressed limit.")
                                }
                                directBuffer.flip()
                                directBuffer.get(buffer, 0, length)
                                out.write(buffer, 0, length)
                            }
                        }
                    }
                }
            } finally {
                Archive.readFree(archive)
            }
        }

        fun extractZip(zipFile: File) {
            ZipInputStream(BufferedInputStream(zipFile.inputStream(), COPY_BUFFER_BYTES)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name.trimEnd('/')
                    if (name.isNotEmpty()) {
                        val dest = resolveSafeEntry(name)
                        if (entry.isDirectory) {
                            dest.mkdirs()
                        } else {
                            copyBounded(zip, dest)
                        }
                    }
                    zip.closeEntry()
                }
            }
        }

        for ((index, uri) in uris.withIndex()) {
            val rawDisplayName = CustomFonts.queryDisplayName(context, uri)
                ?.substringAfterLast('/')
                ?.substringAfterLast('\\')
                ?.takeIf { it.isNotBlank() }
                ?: "voice-file-${index + 1}"
            if (firstName == null) firstName = rawDisplayName

            val tempDownload = File.createTempFile("voice-raw-", ".tmp", stageDir)
            try {
                val input = context.contentResolver.openInputStream(uri)
                    ?: throw IOException("Could not read “$rawDisplayName”.")
                var bytes = 0L
                input.use { src ->
                    tempDownload.outputStream().use { dst ->
                        while (true) {
                            val read = src.read(buffer)
                            if (read <= 0) break
                            bytes += read
                            if (bytes > MAX_TOTAL_BYTES) {
                                throw IOException("“$rawDisplayName” exceeds the 500 MB limit.")
                            }
                            dst.write(buffer, 0, read)
                        }
                    }
                }
                if (bytes == 0L) throw IOException("“$rawDisplayName” is empty.")

                when (detectArchiveKind(tempDownload, rawDisplayName)) {
                    ArchiveKind.ZIP -> extractZip(tempDownload)
                    ArchiveKind.TAR_BZ2 -> try {
                        extractTarArchive(tempDownload, ArchiveKind.TAR_BZ2)
                    } catch (e: IOException) {
                        throw e
                    } catch (e: ArchiveException) {
                        throw IOException("“$rawDisplayName” is a damaged .tar.bz2 archive.", e)
                    } catch (e: Exception) {
                        throw IOException("“$rawDisplayName” is a damaged .tar.bz2 archive.", e)
                    }
                    ArchiveKind.TAR_GZ -> try {
                        extractTarArchive(tempDownload, ArchiveKind.TAR_GZ)
                    } catch (e: IOException) {
                        throw e
                    } catch (e: ArchiveException) {
                        throw IOException("“$rawDisplayName” is a damaged .tar.gz archive.", e)
                    } catch (e: Exception) {
                        throw IOException("“$rawDisplayName” is a damaged .tar.gz archive.", e)
                    }
                    ArchiveKind.TAR -> try {
                        extractTarArchive(tempDownload, ArchiveKind.TAR)
                    } catch (e: IOException) {
                        throw e
                    } catch (e: ArchiveException) {
                        throw IOException("“$rawDisplayName” is a damaged .tar archive.", e)
                    } catch (e: Exception) {
                        throw IOException("“$rawDisplayName” is a damaged .tar archive.", e)
                    }
                    ArchiveKind.LOOSE -> {
                        val dest = resolveSafeEntry(rawDisplayName)
                        if (!tempDownload.renameTo(dest)) {
                            copyBounded(tempDownload.inputStream(), dest)
                        } else {
                            fileCount += 1
                            totalWritten += bytes
                        }
                    }
                }
            } finally {
                if (tempDownload.exists()) tempDownload.delete()
            }
        }
        return firstName ?: "Custom voice"
    }

    private fun unwrapSingleTopDirectory(stageDir: File): File {
        var current = stageDir
        repeat(3) {
            val children = current.listFiles()?.filterNot { it.name.startsWith(".") || it.name == "__MACOSX" }
                ?: return current
            if (children.size == 1 && children.first().isDirectory && children.first().name != "espeak-ng-data") {
                current = children.first()
            } else {
                return current
            }
        }
        return current
    }

    private data class PreparedVoice(
        val displayName: String,
        val engineType: CustomVoiceEngineType,
        val languageTag: String,
        val modelFile: String,
        val vocoderFile: String,
        val voicesFile: String,
        val tokensFile: String,
        val lexiconFile: String,
        val dataDir: String,
        val dictDir: String,
        val ruleFsts: String,
        val noiseScale: Float,
        val noiseScaleW: Float,
        val lengthScale: Float,
        val textEncoderFile: String = "",
        val vectorEstimatorFile: String = "",
        val ttsJsonFile: String = "",
        val unicodeIndexerFile: String = "",
        val voiceStyleFile: String = "",
        val speakerNames: List<String> = emptyList(),
        val spec: NativeVoiceValidationSpec,
    )

    private fun inspectAndPrepareStagedVoice(dir: File, sourceDisplayName: String): PreparedVoice {
        val allFiles = dir.walkTopDown()
            .filter { it.isFile && !it.name.startsWith(".") }
            .toList()
        if (allFiles.isEmpty()) {
            throw IOException("This voice package does not contain any files.")
        }

        val onnxFiles = allFiles.filter { it.name.endsWith(".onnx", ignoreCase = true) }
        if (onnxFiles.isEmpty()) {
            throw IOException(
                "No .onnx voice model was found. Choose a Sherpa-ONNX / Piper voice archive (.tar.bz2, .tar.gz, .zip) or select .onnx and tokens.txt files."
            )
        }

        val inspectedByFile = onnxFiles.associateWith { OnnxModelInspector.inspect(it) }

        val voicesBin = allFiles.firstOrNull {
            it.name.equals("voices.bin", ignoreCase = true) ||
                it.name.endsWith(".voices.bin", ignoreCase = true)
        }
        val espeakDir = dir.walkTopDown()
            .firstOrNull { it.isDirectory && it.name.equals("espeak-ng-data", ignoreCase = true) }
        val dictDir = dir.walkTopDown()
            .firstOrNull { it.isDirectory && it.name.equals("dict", ignoreCase = true) }
        val lexiconFiles = allFiles.filter {
            val lower = it.name.lowercase(Locale.US)
            lower == "lexicon.txt" || (lower.startsWith("lexicon") && lower.endsWith(".txt"))
        }.sortedBy { it.name }
        val fstFiles = allFiles.filter { it.name.endsWith(".fst", ignoreCase = true) }.sortedBy { it.name }

        // Detect Supertonic flow-matching ONNX bundles (do not require tokens.txt or espeak-ng-data).
        val supertonicDuration = onnxFiles.firstOrNull { it.name.contains("duration_predictor", ignoreCase = true) }
        val supertonicTextEnc = onnxFiles.firstOrNull { it.name.contains("text_encoder", ignoreCase = true) }
        val supertonicVectorEst = onnxFiles.firstOrNull { it.name.contains("vector_estimator", ignoreCase = true) }
        val supertonicVocoder = onnxFiles.firstOrNull { it.name.contains("vocoder", ignoreCase = true) }
        val supertonicTtsJson = allFiles.firstOrNull { it.name.equals("tts.json", ignoreCase = true) }
        val supertonicUnicodeIdx = allFiles.firstOrNull {
            it.name.equals("unicode_indexer.bin", ignoreCase = true) ||
                it.name.equals("unicode_indexer.json", ignoreCase = true)
        }
        val supertonicVoiceBin = allFiles.firstOrNull {
            val lower = it.name.lowercase(Locale.US)
            lower == "voice.bin" || (lower.endsWith(".bin") && "voice" in lower && lower != "voices.bin")
        }
        val isSupertonic = supertonicDuration != null &&
            supertonicTextEnc != null &&
            supertonicVectorEst != null &&
            supertonicVocoder != null &&
            supertonicTtsJson != null &&
            supertonicUnicodeIdx != null &&
            supertonicVoiceBin != null

        if (isSupertonic) {
            validateJsonFile(supertonicTtsJson!!, "tts.json")
            val unicodeIdxFile = supertonicUnicodeIdx!!
            if (unicodeIdxFile.name.endsWith(".json", ignoreCase = true)) {
                validateJsonFile(unicodeIdxFile, "unicode_indexer.json")
            } else if (!unicodeIdxFile.isFile || unicodeIdxFile.length() !in 64L..MAX_JSON_BYTES) {
                throw IOException("unicode_indexer.bin is missing, empty, or too large.")
            }
            validateVoicesBin(supertonicVoiceBin!!)
            val modelRel = supertonicDuration!!.relativeTo(dir).invariantSeparatorsPath
            val vocoderRel = supertonicVocoder!!.relativeTo(dir).invariantSeparatorsPath
            val textEncRel = supertonicTextEnc!!.relativeTo(dir).invariantSeparatorsPath
            val vectorEstRel = supertonicVectorEst!!.relativeTo(dir).invariantSeparatorsPath
            val ttsJsonRel = supertonicTtsJson.relativeTo(dir).invariantSeparatorsPath
            val unicodeIdxRel = unicodeIdxFile.relativeTo(dir).invariantSeparatorsPath
            val voiceStyleRel = supertonicVoiceBin.relativeTo(dir).invariantSeparatorsPath
            val durationInfo = inspectedByFile.getValue(supertonicDuration)
            val languageTag = extractLanguageTag(durationInfo.metadata, "", supertonicDuration.name, sourceDisplayName)
            val lowerSrc = sourceDisplayName.lowercase(Locale.US)
            val displayName = when {
                "supertonic-3" in lowerSrc || "supertonic_3" in lowerSrc -> "Supertonic 3 Multilingual"
                "supertonic" in lowerSrc -> "Supertonic 2 Lite"
                else -> extractDisplayName(durationInfo.metadata, "model", sourceDisplayName)
            }
            val speakerNames = extractSpeakerNames(allFiles, null)
            val spec = buildSpecFromDir(
                dir = dir,
                engineType = CustomVoiceEngineType.SUPERTONIC,
                modelFile = modelRel,
                vocoderFile = vocoderRel,
                voicesFile = "",
                tokensFile = "",
                lexiconFile = "",
                dataDir = "",
                dictDir = "",
                ruleFsts = "",
                noiseScale = 0.667f,
                noiseScaleW = 0.8f,
                lengthScale = 1.0f,
                languageTag = languageTag,
                textEncoderFile = textEncRel,
                vectorEstimatorFile = vectorEstRel,
                ttsJsonFile = ttsJsonRel,
                unicodeIndexerFile = unicodeIdxRel,
                voiceStyleFile = voiceStyleRel,
            )
            return PreparedVoice(
                displayName = displayName,
                engineType = CustomVoiceEngineType.SUPERTONIC,
                languageTag = languageTag,
                modelFile = modelRel,
                vocoderFile = vocoderRel,
                voicesFile = "",
                tokensFile = "",
                lexiconFile = "",
                dataDir = "",
                dictDir = "",
                ruleFsts = "",
                noiseScale = 0.667f,
                noiseScaleW = 0.8f,
                lengthScale = 1.0f,
                textEncoderFile = textEncRel,
                vectorEstimatorFile = vectorEstRel,
                ttsJsonFile = ttsJsonRel,
                unicodeIndexerFile = unicodeIdxRel,
                voiceStyleFile = voiceStyleRel,
                speakerNames = speakerNames,
                spec = spec,
            )
        }

        // Locate or generate tokens.txt (supporting standard Piper .onnx.json files).
        var tokensFile = allFiles.firstOrNull { it.name.equals("tokens.txt", ignoreCase = true) }
        val piperJsonFile = allFiles.firstOrNull {
            it.name.endsWith(".onnx.json", ignoreCase = true) || it.name.endsWith(".json", ignoreCase = true)
        }
        var piperNoiseScale = 0.667f
        var piperNoiseScaleW = 0.8f
        var piperLengthScale = 1.0f
        var piperLanguage = ""
        var piperUsesEspeak = false
        var parsedPiperJson: JSONObject? = null

        if (piperJsonFile != null && piperJsonFile.length() in 16L..MAX_JSON_BYTES) {
            val parsedPiper = runCatching { JSONObject(piperJsonFile.readText(Charsets.UTF_8)) }.getOrNull()
            parsedPiperJson = parsedPiper
            if (parsedPiper != null) {
                parsedPiper.optJSONObject("inference")?.let { inf ->
                    piperNoiseScale = inf.optDouble("noise_scale", 0.667).toFloat().coerceIn(0.01f, 2.0f)
                    piperNoiseScaleW = inf.optDouble("noise_w", 0.8).toFloat().coerceIn(0.01f, 2.0f)
                    piperLengthScale = inf.optDouble("length_scale", 1.0).toFloat().coerceIn(0.2f, 3.0f)
                }
                parsedPiper.optJSONObject("language")?.optString("code")?.takeIf { it.isNotBlank() }?.let {
                    piperLanguage = it
                }
                if (parsedPiper.optString("phoneme_type", "").equals("espeak", ignoreCase = true) ||
                    parsedPiper.optJSONObject("espeak")?.optString("voice")?.isNotBlank() == true
                ) {
                    piperUsesEspeak = true
                }
                if (tokensFile == null) {
                    val phonemeMap = parsedPiper.optJSONObject("phoneme_id_map")
                    if (phonemeMap != null && phonemeMap.length() >= 2) {
                        val generated = File(dir, "tokens.txt")
                        generateTokensFromPiperJson(phonemeMap, generated)
                        tokensFile = generated
                    }
                }
            }
        }

        if (tokensFile == null) {
            throw IOException(
                "Missing tokens.txt (or Piper .onnx.json) in this voice package. Choose a complete offline TTS voice archive or select both .onnx and tokens.txt."
            )
        }
        validateTokensFile(tokensFile)

        if (espeakDir != null) {
            validateEspeakDataDir(espeakDir)
        }

        // Determine model architecture from ONNX metadata, companion files, and input/output signatures.
        val engineType: CustomVoiceEngineType
        val primaryModel: File
        var vocoderModel: File? = null

        val matchaAcoustic = onnxFiles.firstOrNull { f ->
            val info = inspectedByFile.getValue(f)
            info.metadata["model_type"]?.contains("matcha", ignoreCase = true) == true ||
                f.name.contains("matcha", ignoreCase = true) ||
                f.name.startsWith("model-steps-", ignoreCase = true)
        }
        val vocoderCandidate = onnxFiles.firstOrNull { f ->
            f != matchaAcoustic && (
                f.name.contains("vocos", ignoreCase = true) ||
                    f.name.contains("hifigan", ignoreCase = true) ||
                    f.name.contains("vocoder", ignoreCase = true)
                )
        }
        val kokoroCandidate = onnxFiles.firstOrNull { f ->
            val info = inspectedByFile.getValue(f)
            info.metadata["model_type"]?.contains("kokoro", ignoreCase = true) == true ||
                f.name.contains("kokoro", ignoreCase = true)
        }
        val kittenCandidate = onnxFiles.firstOrNull { f ->
            val info = inspectedByFile.getValue(f)
            info.metadata["model_type"]?.contains("kitten", ignoreCase = true) == true ||
                f.name.contains("kitten", ignoreCase = true)
        }

        when {
            kittenCandidate != null -> {
                engineType = CustomVoiceEngineType.KITTEN
                primaryModel = kittenCandidate
                if (voicesBin == null) throw IOException("Kitten TTS voices require a voices.bin file.")
                validateVoicesBin(voicesBin)
            }
            kokoroCandidate != null || voicesBin != null -> {
                engineType = CustomVoiceEngineType.KOKORO
                primaryModel = kokoroCandidate ?: onnxFiles.maxBy { it.length() }
                if (voicesBin == null) throw IOException("Kokoro TTS voices require a voices.bin file.")
                validateVoicesBin(voicesBin)
            }
            matchaAcoustic != null && vocoderCandidate != null -> {
                engineType = CustomVoiceEngineType.MATCHA
                primaryModel = matchaAcoustic
                vocoderModel = vocoderCandidate
            }
            matchaAcoustic != null -> {
                throw IOException("Matcha TTS voices require both an acoustic model and a vocoder .onnx file.")
            }
            else -> {
                engineType = CustomVoiceEngineType.VITS
                primaryModel = onnxFiles.maxBy { it.length() }
            }
        }

        val primaryInfo = inspectedByFile.getValue(primaryModel)
        validateTtsTensorSignature(engineType, primaryInfo, primaryModel.name)

        val metaFrontend = primaryInfo.metadata["frontend"]?.lowercase(Locale.US).orEmpty()
        val metaComment = primaryInfo.metadata["comment"]?.lowercase(Locale.US).orEmpty()
        val metaVoice = primaryInfo.metadata["voice"].orEmpty()
        val requiresEspeak = metaFrontend == "espeak" ||
            "piper" in metaComment ||
            metaVoice.isNotBlank() ||
            piperUsesEspeak ||
            (engineType == CustomVoiceEngineType.KOKORO && lexiconFiles.isEmpty()) ||
            engineType == CustomVoiceEngineType.KITTEN

        if (requiresEspeak && espeakDir == null) {
            throw IOException(
                "This voice requires an espeak-ng-data folder. Install a complete Sherpa-ONNX voice archive (.tar.bz2 or .zip) that includes espeak-ng-data."
            )
        }

        val languageTag = extractLanguageTag(primaryInfo.metadata, piperLanguage, primaryModel.name, sourceDisplayName)
        val displayName = extractDisplayName(primaryInfo.metadata, primaryModel.name, sourceDisplayName)
        val speakerNames = extractSpeakerNames(allFiles, parsedPiperJson, primaryInfo.metadata)

        val modelRel = primaryModel.relativeTo(dir).invariantSeparatorsPath
        val vocoderRel = vocoderModel?.relativeTo(dir)?.invariantSeparatorsPath.orEmpty()
        val voicesRel = voicesBin?.relativeTo(dir)?.invariantSeparatorsPath.orEmpty()
        val tokensRel = tokensFile.relativeTo(dir).invariantSeparatorsPath
        val rawLexicons = lexiconFiles.map { it.relativeTo(dir).invariantSeparatorsPath }
        val orderedLexicons = if (engineType == CustomVoiceEngineType.KOKORO) {
            orderKokoroLexicons(rawLexicons, languageTag)
        } else rawLexicons
        val lexiconRel = orderedLexicons.joinToString(",")
        val dataDirRel = espeakDir?.relativeTo(dir)?.invariantSeparatorsPath.orEmpty()
        val dictDirRel = dictDir?.relativeTo(dir)?.invariantSeparatorsPath.orEmpty()
        val rawFsts = fstFiles.map { it.relativeTo(dir).invariantSeparatorsPath }
        val ruleFstsRel = filterRuleFsts(rawFsts, engineType, languageTag).joinToString(",")

        val spec = buildSpecFromDir(
            dir = dir,
            engineType = engineType,
            modelFile = modelRel,
            vocoderFile = vocoderRel,
            voicesFile = voicesRel,
            tokensFile = tokensRel,
            lexiconFile = lexiconRel,
            dataDir = dataDirRel,
            dictDir = dictDirRel,
            ruleFsts = ruleFstsRel,
            noiseScale = piperNoiseScale,
            noiseScaleW = piperNoiseScaleW,
            lengthScale = piperLengthScale,
            languageTag = languageTag,
        )

        return PreparedVoice(
            displayName = displayName,
            engineType = engineType,
            languageTag = languageTag,
            modelFile = modelRel,
            vocoderFile = vocoderRel,
            voicesFile = voicesRel,
            tokensFile = tokensRel,
            lexiconFile = lexiconRel,
            dataDir = dataDirRel,
            dictDir = dictDirRel,
            ruleFsts = ruleFstsRel,
            noiseScale = piperNoiseScale,
            noiseScaleW = piperNoiseScaleW,
            lengthScale = piperLengthScale,
            speakerNames = speakerNames,
            spec = spec,
        )
    }

    private fun validateTtsTensorSignature(
        engineType: CustomVoiceEngineType,
        info: OnnxInspection,
        fileName: String,
    ) {
        val inputsLower = info.inputs.map { it.lowercase(Locale.US) }.toSet()
        val outputsLower = info.outputs.map { it.lowercase(Locale.US) }.toSet()
        val modelType = info.metadata["model_type"]?.lowercase(Locale.US).orEmpty()
        val looksLikeTts = when (engineType) {
            CustomVoiceEngineType.VITS ->
                "vits" in modelType || "piper" in modelType ||
                    ("x" in inputsLower && ("x_length" in inputsLower || "x_lengths" in inputsLower)) ||
                    ("input" in inputsLower && "input_lengths" in inputsLower) ||
                    ("text" in inputsLower)
            CustomVoiceEngineType.KOKORO, CustomVoiceEngineType.KITTEN ->
                "kokoro" in modelType || "kitten" in modelType ||
                    ("tokens" in inputsLower || "input_ids" in inputsLower || "style" in inputsLower)
            CustomVoiceEngineType.MATCHA ->
                "matcha" in modelType || ("x" in inputsLower && ("x_length" in inputsLower || "x_lengths" in inputsLower))
            CustomVoiceEngineType.SUPERTONIC -> true
        }
        val hasAudioOutput = outputsLower.any {
            it == "y" || it == "output" || it == "audio" || it == "mel" || "wav" in it || "audio" in it
        }
        if (!looksLikeTts && !hasAudioOutput) {
            throw IOException("“$fileName” does not look like a supported TTS voice model.")
        }
    }

    private fun validateTokensFile(file: File) {
        if (!file.isFile || file.length() == 0L || file.length() > MAX_TOKENS_BYTES) {
            throw IOException("tokens.txt is missing, empty, or too large.")
        }
        val lines = file.readLines(Charsets.UTF_8)
        var validEntries = 0
        val seenIds = HashSet<Int>()
        for (rawLine in lines) {
            val line = rawLine.trimEnd('\r', '\n')
            if (line.isBlank()) continue
            val splitAt = line.lastIndexOf(' ')
            val tabSplit = line.lastIndexOf('\t')
            val sep = maxOf(splitAt, tabSplit)
            if (sep <= 0 || sep >= line.lastIndex) {
                throw IOException("tokens.txt contains an invalid line format.")
            }
            val id = line.substring(sep + 1).trim().toIntOrNull()
                ?: throw IOException("tokens.txt contains a non-numeric token ID.")
            if (id < 0 || !seenIds.add(id)) {
                throw IOException("tokens.txt contains an invalid or duplicate token ID ($id).")
            }
            validEntries += 1
        }
        if (validEntries < 2) {
            throw IOException("tokens.txt must contain at least 2 valid token entries.")
        }
    }

    private fun generateTokensFromPiperJson(phonemeMap: JSONObject, target: File) {
        val entries = mutableListOf<Pair<String, Int>>()
        val keys = phonemeMap.keys()
        while (keys.hasNext()) {
            val symbol = keys.next()
            val arr = phonemeMap.optJSONArray(symbol) ?: continue
            if (arr.length() <= 0) continue
            val id = arr.optInt(0, -1)
            if (id >= 0 && symbol.isNotEmpty() && !symbol.contains('\n') && !symbol.contains('\r')) {
                entries += symbol to id
            }
        }
        if (entries.size < 2) {
            throw IOException("The Piper .onnx.json file has an empty or invalid phoneme_id_map.")
        }
        entries.sortBy { it.second }
        target.bufferedWriter(Charsets.UTF_8).use { writer ->
            for ((symbol, id) in entries) {
                writer.write("$symbol $id\n")
            }
        }
    }

    private fun validateEspeakDataDir(dir: File) {
        for (required in REQUIRED_ESPEAK_FILES) {
            val f = File(dir, required)
            if (!f.isFile || f.length() == 0L) {
                throw IOException("espeak-ng-data is incomplete (missing $required).")
            }
        }
    }

    private fun validateVoicesBin(file: File) {
        if (!file.isFile || file.length() < 1024L || file.length() % 4L != 0L) {
            throw IOException("voices.bin is missing or corrupted.")
        }
    }

    private fun validateJsonFile(file: File, label: String) {
        if (!file.isFile || file.length() < 2L || file.length() > MAX_JSON_BYTES) {
            throw IOException("$label is missing, empty, or too large.")
        }
        val text = file.readText(Charsets.UTF_8).trim()
        val ok = (text.startsWith("{") && runCatching { JSONObject(text) }.isSuccess) ||
            (text.startsWith("[") && runCatching { JSONArray(text) }.isSuccess)
        if (!ok) {
            throw IOException("$label is corrupted or not valid JSON.")
        }
    }

    private fun extractSpeakerNames(
        allFiles: List<File>,
        piperJson: JSONObject?,
        onnxMetadata: Map<String, String> = emptyMap(),
    ): List<String> {
        // Prefer ONNX metadata speaker_names / id2speaker when embedded by sherpa-onnx add_meta_data.py.
        onnxMetadata["speaker_names"]?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
            val parsed = if (raw.startsWith("[")) {
                runCatching {
                    val arr = JSONArray(raw)
                    (0 until arr.length()).mapNotNull { arr.optString(it, "").trim().takeIf(String::isNotEmpty) }
                }.getOrDefault(emptyList())
            } else {
                raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            }
            if (parsed.isNotEmpty()) return parsed
        }
        onnxMetadata["id2speaker"]?.trim()?.takeIf { it.startsWith("{") }?.let { raw ->
            val parsed = runCatching {
                val obj = JSONObject(raw)
                val pairs = mutableListOf<Pair<Int, String>>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val id = k.toIntOrNull() ?: continue
                    val v = obj.optString(k, "").trim()
                    if (v.isNotEmpty()) pairs += id to v
                }
                pairs.sortedBy { it.first }.map { it.second }
            }.getOrDefault(emptyList())
            if (parsed.isNotEmpty()) return parsed
        }
        val speakerIdMap = piperJson?.optJSONObject("speaker_id_map")
        if (speakerIdMap != null && speakerIdMap.length() > 0) {
            val entries = mutableListOf<Pair<Int, String>>()
            val keys = speakerIdMap.keys()
            while (keys.hasNext()) {
                val name = keys.next()
                val id = speakerIdMap.optInt(name, -1)
                if (id >= 0 && name.isNotBlank()) entries += id to name
            }
            if (entries.isNotEmpty()) {
                return entries.sortedBy { it.first }.map { it.second }
            }
        }
        val speakersFile = allFiles.firstOrNull {
            it.name.equals("speakers.txt", ignoreCase = true) || it.name.equals("voices.txt", ignoreCase = true)
        }
        if (speakersFile != null && speakersFile.length() in 1L..MAX_TOKENS_BYTES) {
            val lines = runCatching {
                speakersFile.readLines(Charsets.UTF_8).map { it.trim() }.filter { it.isNotEmpty() }
            }.getOrDefault(emptyList())
            if (lines.isNotEmpty()) return lines
        }
        return emptyList()
    }

    private fun buildSpecFromDir(
        dir: File,
        engineType: CustomVoiceEngineType,
        modelFile: String,
        vocoderFile: String,
        voicesFile: String,
        tokensFile: String,
        lexiconFile: String,
        dataDir: String,
        dictDir: String,
        ruleFsts: String,
        noiseScale: Float,
        noiseScaleW: Float,
        lengthScale: Float,
        languageTag: String,
        textEncoderFile: String = "",
        vectorEstimatorFile: String = "",
        ttsJsonFile: String = "",
        unicodeIndexerFile: String = "",
        voiceStyleFile: String = "",
    ): NativeVoiceValidationSpec {
        fun resolvePath(rel: String): String =
            if (rel.isBlank()) "" else File(dir, rel).absolutePath

        fun resolveLexiconCsv(csv: String): String {
            val parts = csv.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val ordered = if (engineType == CustomVoiceEngineType.KOKORO) {
                orderKokoroLexicons(parts, languageTag)
            } else parts
            return ordered.joinToString(",") { File(dir, it).absolutePath }
        }

        fun resolveFstCsv(csv: String): String {
            val parts = csv.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            return filterRuleFsts(parts, engineType, languageTag).joinToString(",") { File(dir, it).absolutePath }
        }

        val probe = when {
            languageTag.startsWith("zh", ignoreCase = true) -> "你好。"
            languageTag.startsWith("ja", ignoreCase = true) -> "こんにちは。"
            languageTag.startsWith("ko", ignoreCase = true) -> "안녕하세요."
            languageTag.startsWith("hi", ignoreCase = true) -> "नमस्ते।"
            languageTag.startsWith("ar", ignoreCase = true) -> "مرحبا."
            else -> "Hello."
        }
        return NativeVoiceValidationSpec(
            engineType = engineType,
            modelPath = resolvePath(modelFile),
            vocoderPath = resolvePath(vocoderFile),
            voicesPath = resolvePath(voicesFile),
            tokensPath = resolvePath(tokensFile),
            lexiconPath = resolveLexiconCsv(lexiconFile),
            dataDirPath = resolvePath(dataDir),
            dictDirPath = resolvePath(dictDir),
            ruleFstsPath = resolveFstCsv(ruleFsts),
            noiseScale = noiseScale,
            noiseScaleW = noiseScaleW,
            lengthScale = lengthScale,
            sampleProbe = probe,
            textEncoderPath = resolvePath(textEncoderFile),
            vectorEstimatorPath = resolvePath(vectorEstimatorFile),
            ttsJsonPath = resolvePath(ttsJsonFile),
            unicodeIndexerPath = resolvePath(unicodeIndexerFile),
            voiceStylePath = resolvePath(voiceStyleFile),
            languageTag = languageTag,
        )
    }

    private fun hasRequiredFilesOnDisk(context: Context, voice: CustomVoice): Boolean {
        val dir = voiceDirectory(context, voice.id)
        if (!dir.isDirectory) return false
        val model = safeResolveInside(dir, voice.modelFile) ?: return false
        if (!model.isFile) return false
        if (voice.engineType == CustomVoiceEngineType.SUPERTONIC) {
            val required = listOf(
                voice.textEncoderFile,
                voice.vectorEstimatorFile,
                voice.vocoderFile,
                voice.ttsJsonFile,
                voice.unicodeIndexerFile,
                voice.voiceStyleFile,
            )
            return required.all { rel ->
                rel.isNotBlank() && safeResolveInside(dir, rel)?.isFile == true
            }
        }
        val tokens = safeResolveInside(dir, voice.tokensFile) ?: return false
        if (!tokens.isFile) return false
        if (voice.vocoderFile.isNotBlank()) {
            val vocoder = safeResolveInside(dir, voice.vocoderFile) ?: return false
            if (!vocoder.isFile) return false
        }
        if (voice.voicesFile.isNotBlank()) {
            val voices = safeResolveInside(dir, voice.voicesFile) ?: return false
            if (!voices.isFile) return false
        }
        if (voice.dataDir.isNotBlank()) {
            val data = safeResolveInside(dir, voice.dataDir) ?: return false
            if (!data.isDirectory) return false
        }
        return true
    }

    private fun safeResolveInside(baseDir: File, relativePath: String): File? {
        if (relativePath.isBlank() || relativePath.contains("..") || relativePath.startsWith("/")) return null
        val target = File(baseDir, relativePath)
        val baseCanonical = runCatching { baseDir.canonicalPath }.getOrNull() ?: return null
        val targetCanonical = runCatching { target.canonicalPath }.getOrNull() ?: return null
        return target.takeIf { targetCanonical.startsWith(baseCanonical + File.separator) }
    }

    private fun extractLanguageTag(
        metadata: Map<String, String>,
        piperLanguage: String,
        modelName: String,
        sourceName: String,
    ): String {
        val candidates = listOf(
            piperLanguage,
            metadata["language"].orEmpty(),
            metadata["lang"].orEmpty(),
            metadata["voice"].orEmpty(),
            metadata["espeak_voice"].orEmpty(),
        )
        for (raw in candidates) {
            val cleaned = raw.trim().replace('_', '-')
            if (cleaned.matches(Regex("^[a-zA-Z]{2,3}(-[a-zA-Z0-9]{2,8})*$"))) {
                return cleaned
            }
        }
        val combined = "$modelName $sourceName"
        val match = Regex("""\b([a-z]{2})[_-]([A-Z]{2})\b""").find(combined)
        if (match != null) {
            return "${match.groupValues[1]}-${match.groupValues[2]}"
        }
        return ""
    }

    private fun extractDisplayName(
        metadata: Map<String, String>,
        modelFileName: String,
        sourceDisplayName: String,
    ): String {
        val strippedModel = modelFileName.removeSuffix(".onnx")
            .removeSuffix(".int8")
            .removeSuffix(".fp16")
            .removeSuffix(".quant")
        val rawStem = strippedModel
            .takeUnless { it.equals("model", ignoreCase = true) || it.startsWith("model-steps-", ignoreCase = true) }
            ?: sourceDisplayName
                .removeSuffix(".tar.bz2")
                .removeSuffix(".tbz2")
                .removeSuffix(".tar.gz")
                .removeSuffix(".tgz")
                .removeSuffix(".tar")
                .removeSuffix(".zip")
                .removeSuffix(".onnx")
        val pretty = rawStem
            .removePrefix("vits-piper-")
            .removePrefix("vits-")
            .removePrefix("matcha-icefall-")
            .replace('_', ' ')
            .replace('-', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
            .split(' ')
            .joinToString(" ") { word ->
                if (word.length <= 2 && word.all { it.isLetter() }) word.uppercase(Locale.US)
                else word.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
            }
        val fromMeta = metadata["voice_name"]?.takeIf { it.isNotBlank() }
        return CustomFonts.sanitizeDisplayName(fromMeta ?: pretty).ifEmpty { "Custom voice" }
    }

    private fun disambiguateName(desired: String, existingNames: List<String>): String {
        val lowerExisting = existingNames.mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
        if (desired.lowercase(Locale.ROOT) !in lowerExisting) return desired
        for (n in 2..99) {
            val candidate = "$desired ($n)"
            if (candidate.lowercase(Locale.ROOT) !in lowerExisting) return candidate
        }
        return desired
    }

    private fun directorySizeBytes(dir: File): Long =
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(COPY_BUFFER_BYTES)
        DigestInputStream(BufferedInputStream(file.inputStream(), COPY_BUFFER_BYTES), digest).use { stream ->
            while (stream.read(buf) > 0) {
                // Consume stream to compute digest.
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun saveCatalog(context: Context, voices: List<CustomVoice>) {
        val root = rootDirectory(context)
        root.mkdirs()
        val array = JSONArray()
        for (voice in voices) {
            array.put(JSONObject().apply {
                put("id", voice.id)
                put("name", voice.name)
                put("engineType", voice.engineType.name)
                put("languageTag", voice.languageTag)
                put("sampleRate", voice.sampleRate)
                put("numSpeakers", voice.numSpeakers)
                put("totalBytes", voice.totalBytes)
                put("addedAt", voice.addedAt)
                put("modelFile", voice.modelFile)
                put("vocoderFile", voice.vocoderFile)
                put("voicesFile", voice.voicesFile)
                put("tokensFile", voice.tokensFile)
                put("lexiconFile", voice.lexiconFile)
                put("dataDir", voice.dataDir)
                put("dictDir", voice.dictDir)
                put("ruleFsts", voice.ruleFsts)
                put("noiseScale", voice.noiseScale.toDouble())
                put("noiseScaleW", voice.noiseScaleW.toDouble())
                put("lengthScale", voice.lengthScale.toDouble())
                if (voice.textEncoderFile.isNotBlank()) put("textEncoderFile", voice.textEncoderFile)
                if (voice.vectorEstimatorFile.isNotBlank()) put("vectorEstimatorFile", voice.vectorEstimatorFile)
                if (voice.ttsJsonFile.isNotBlank()) put("ttsJsonFile", voice.ttsJsonFile)
                if (voice.unicodeIndexerFile.isNotBlank()) put("unicodeIndexerFile", voice.unicodeIndexerFile)
                if (voice.voiceStyleFile.isNotBlank()) put("voiceStyleFile", voice.voiceStyleFile)
                if (voice.speakerNames.isNotEmpty()) put("speakerNames", JSONArray(voice.speakerNames))
            })
        }
        val target = catalogFile(context)
        val temp = File.createTempFile("voice-catalog-", ".tmp", root)
        try {
            temp.writeText(array.toString(), Charsets.UTF_8)
            if (!temp.renameTo(target)) {
                target.writeText(array.toString(), Charsets.UTF_8)
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }
}

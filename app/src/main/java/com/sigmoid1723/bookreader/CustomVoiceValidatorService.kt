package com.sigmoid1723.bookreader

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKittenModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsMatchaModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class NativeVoiceValidationSpec(
    val engineType: CustomVoiceEngineType,
    val modelPath: String,
    val vocoderPath: String,
    val voicesPath: String,
    val tokensPath: String,
    val lexiconPath: String,
    val dataDirPath: String,
    val dictDirPath: String,
    val ruleFstsPath: String,
    val noiseScale: Float,
    val noiseScaleW: Float,
    val lengthScale: Float,
    val sampleProbe: String,
    val textEncoderPath: String = "",
    val vectorEstimatorPath: String = "",
    val ttsJsonPath: String = "",
    val unicodeIndexerPath: String = "",
    val voiceStylePath: String = "",
    val languageTag: String = "",
) {
    fun toOfflineTtsConfig(numThreads: Int = 2): OfflineTtsConfig {
        val modelConfig = when (engineType) {
            CustomVoiceEngineType.VITS -> OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = modelPath,
                    lexicon = lexiconPath,
                    tokens = tokensPath,
                    dataDir = dataDirPath,
                    dictDir = dictDirPath,
                    noiseScale = noiseScale,
                    noiseScaleW = noiseScaleW,
                    lengthScale = lengthScale,
                ),
                numThreads = numThreads,
                debug = false,
                provider = "cpu",
            )
            CustomVoiceEngineType.KOKORO -> OfflineTtsModelConfig(
                kokoro = OfflineTtsKokoroModelConfig(
                    model = modelPath,
                    voices = voicesPath,
                    tokens = tokensPath,
                    dataDir = "",
                    lexicon = lexiconPath,
                    lang = "",
                    dictDir = dictDirPath,
                    lengthScale = lengthScale,
                ),
                numThreads = numThreads,
                debug = false,
                provider = "cpu",
            )
            CustomVoiceEngineType.MATCHA -> OfflineTtsModelConfig(
                matcha = OfflineTtsMatchaModelConfig(
                    acousticModel = modelPath,
                    vocoder = vocoderPath,
                    lexicon = lexiconPath,
                    tokens = tokensPath,
                    dataDir = dataDirPath,
                    dictDir = dictDirPath,
                    noiseScale = noiseScale,
                    lengthScale = lengthScale,
                ),
                numThreads = numThreads,
                debug = false,
                provider = "cpu",
            )
            CustomVoiceEngineType.KITTEN -> OfflineTtsModelConfig(
                kitten = OfflineTtsKittenModelConfig(
                    model = modelPath,
                    voices = voicesPath,
                    tokens = tokensPath,
                    dataDir = dataDirPath,
                    lengthScale = lengthScale,
                    lexicon = lexiconPath,
                ),
                numThreads = numThreads,
                debug = false,
                provider = "cpu",
            )
            CustomVoiceEngineType.SUPERTONIC -> OfflineTtsModelConfig(
                supertonic = OfflineTtsSupertonicModelConfig(
                    durationPredictor = modelPath,
                    textEncoder = textEncoderPath,
                    vectorEstimator = vectorEstimatorPath,
                    vocoder = vocoderPath,
                    ttsJson = ttsJsonPath,
                    unicodeIndexer = unicodeIndexerPath,
                    voiceStyle = voiceStylePath,
                ),
                numThreads = numThreads,
                debug = false,
                provider = "cpu",
            )
        }
        return OfflineTtsConfig(
            model = modelConfig,
            ruleFsts = ruleFstsPath,
            maxNumSentences = 1,
        )
    }

    fun toBundle(): Bundle = Bundle().apply {
        putString("engineType", engineType.name)
        putString("modelPath", modelPath)
        putString("vocoderPath", vocoderPath)
        putString("voicesPath", voicesPath)
        putString("tokensPath", tokensPath)
        putString("lexiconPath", lexiconPath)
        putString("dataDirPath", dataDirPath)
        putString("dictDirPath", dictDirPath)
        putString("ruleFstsPath", ruleFstsPath)
        putFloat("noiseScale", noiseScale)
        putFloat("noiseScaleW", noiseScaleW)
        putFloat("lengthScale", lengthScale)
        putString("sampleProbe", sampleProbe)
        putString("textEncoderPath", textEncoderPath)
        putString("vectorEstimatorPath", vectorEstimatorPath)
        putString("ttsJsonPath", ttsJsonPath)
        putString("unicodeIndexerPath", unicodeIndexerPath)
        putString("voiceStylePath", voiceStylePath)
        putString("languageTag", languageTag)
    }

    companion object {
        fun fromBundle(bundle: Bundle): NativeVoiceValidationSpec = NativeVoiceValidationSpec(
            engineType = CustomVoiceEngineType.entries.firstOrNull { it.name == bundle.getString("engineType") }
                ?: CustomVoiceEngineType.VITS,
            modelPath = bundle.getString("modelPath").orEmpty(),
            vocoderPath = bundle.getString("vocoderPath").orEmpty(),
            voicesPath = bundle.getString("voicesPath").orEmpty(),
            tokensPath = bundle.getString("tokensPath").orEmpty(),
            lexiconPath = bundle.getString("lexiconPath").orEmpty(),
            dataDirPath = bundle.getString("dataDirPath").orEmpty(),
            dictDirPath = bundle.getString("dictDirPath").orEmpty(),
            ruleFstsPath = bundle.getString("ruleFstsPath").orEmpty(),
            noiseScale = bundle.getFloat("noiseScale", 0.667f),
            noiseScaleW = bundle.getFloat("noiseScaleW", 0.8f),
            lengthScale = bundle.getFloat("lengthScale", 1.0f),
            sampleProbe = bundle.getString("sampleProbe").orEmpty().ifBlank { "Hello." },
            textEncoderPath = bundle.getString("textEncoderPath").orEmpty(),
            vectorEstimatorPath = bundle.getString("vectorEstimatorPath").orEmpty(),
            ttsJsonPath = bundle.getString("ttsJsonPath").orEmpty(),
            unicodeIndexerPath = bundle.getString("unicodeIndexerPath").orEmpty(),
            voiceStylePath = bundle.getString("voiceStylePath").orEmpty(),
            languageTag = bundle.getString("languageTag").orEmpty(),
        )
    }
}

internal data class NativeVoiceValidationResult(
    val sampleRate: Int,
    val numSpeakers: Int,
    val language: String,
)

/**
 * Runs native Sherpa-ONNX model initialization and a short smoke synthesis inside an isolated
 * `:voice_validator` process so a corrupted or incompatible ONNX model can never crash the app.
 */
class CustomVoiceValidatorService : Service() {
    companion object {
        internal const val MSG_VALIDATE = 1
        internal const val MSG_RESULT = 2
    }

    private lateinit var workerThread: HandlerThread
    private lateinit var messenger: Messenger

    override fun onCreate() {
        super.onCreate()
        workerThread = HandlerThread("VoiceValidatorWorker").apply { start() }
        messenger = Messenger(ValidationHandler(workerThread.looper))
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onDestroy() {
        workerThread.quitSafely()
        super.onDestroy()
    }

    private class ValidationHandler(looper: Looper) : Handler(looper) {
        override fun handleMessage(msg: Message) {
            if (msg.what != MSG_VALIDATE) return
            val replyTo = msg.replyTo ?: return
            val spec = NativeVoiceValidationSpec.fromBundle(msg.data)
            val resultBundle = validateInProcess(spec)
            val reply = Message.obtain(null, MSG_RESULT).apply { data = resultBundle }
            runCatching { replyTo.send(reply) }
        }
    }

    internal object InProcessRunner {
        fun run(spec: NativeVoiceValidationSpec): Bundle = validateInProcess(spec)
    }
}

private fun validateInProcess(spec: NativeVoiceValidationSpec): Bundle {
    var tts: OfflineTts? = null
    return try {
        val config = spec.toOfflineTtsConfig(numThreads = 2)
        tts = OfflineTts(assetManager = null, config = config)
        val sampleRate = tts.sampleRate()
        val numSpeakers = tts.numSpeakers().coerceAtLeast(1)
        val lang = runCatching { tts.lang() }.getOrDefault("").trim()
        if (sampleRate !in 8_000..96_000) {
            return Bundle().apply {
                putBoolean("ok", false)
                putString("error", "This voice reported an unsupported sample rate ($sampleRate Hz).")
            }
        }
        val audio = if (spec.engineType == CustomVoiceEngineType.SUPERTONIC) {
            val genConfig = GenerationConfig(
                sid = 0,
                speed = 1.0f,
                numSteps = 5,
                extra = mapOf("lang" to CustomVoices.supertonicLanguageCode(spec.languageTag)),
            )
            tts.generateWithConfig(text = spec.sampleProbe, config = genConfig)
        } else {
            tts.generate(text = spec.sampleProbe, sid = 0, speed = 1.0f)
        }
        val samples = audio.samples
        if (samples.isEmpty()) {
            return Bundle().apply {
                putBoolean("ok", false)
                putString("error", "This voice did not generate any audio during verification.")
            }
        }
        val outputRate = audio.sampleRate.takeIf { it in 8_000..96_000 } ?: sampleRate
        var hasFiniteSample = false
        for (i in samples.indices) {
            val v = samples[i]
            if (!v.isFinite()) {
                return Bundle().apply {
                    putBoolean("ok", false)
                    putString("error", "This voice generated invalid audio samples and was not installed.")
                }
            }
            if (v != 0f) hasFiniteSample = true
        }
        if (!hasFiniteSample && samples.size < 64) {
            return Bundle().apply {
                putBoolean("ok", false)
                putString("error", "This voice generated an empty audio signal.")
            }
        }
        Bundle().apply {
            putBoolean("ok", true)
            putInt("sampleRate", outputRate)
            putInt("numSpeakers", numSpeakers)
            putString("language", lang)
        }
    } catch (t: Throwable) {
        Bundle().apply {
            putBoolean("ok", false)
            putString("error", t.message?.takeIf { it.isNotBlank() }
                ?: "This voice model could not be initialized and was not installed.")
        }
    } finally {
        runCatching { tts?.release() }
    }
}

internal object CustomVoiceValidatorClient {
    private const val VALIDATION_TIMEOUT_MS = 45_000L

    // Instrumentation can override validation when testing UI/lifecycle without bundling a multi-MB ONNX file.
    internal var validationOverride: ((NativeVoiceValidationSpec) -> NativeVoiceValidationResult)? = null

    suspend fun validate(context: Context, spec: NativeVoiceValidationSpec): NativeVoiceValidationResult {
        validationOverride?.let { return it(spec) }
        return withContext(Dispatchers.IO) {
            val appContext = context.applicationContext
            val outcome = CompletableDeferred<Result<NativeVoiceValidationResult>>()
            val replyThread = HandlerThread("VoiceValidatorReply").apply { start() }
            val replyMessenger = Messenger(object : Handler(replyThread.looper) {
                override fun handleMessage(msg: Message) {
                    if (msg.what != CustomVoiceValidatorService.MSG_RESULT) return
                    val data = msg.data
                    if (data.getBoolean("ok", false)) {
                        outcome.complete(
                            Result.success(
                                NativeVoiceValidationResult(
                                    sampleRate = data.getInt("sampleRate", 22_050),
                                    numSpeakers = data.getInt("numSpeakers", 1).coerceAtLeast(1),
                                    language = data.getString("language").orEmpty(),
                                )
                            )
                        )
                    } else {
                        val error = data.getString("error")
                            ?: "This voice model failed verification and was not installed."
                        outcome.complete(Result.failure(IOException(error)))
                    }
                }
            })

            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                    if (service == null) {
                        outcome.complete(Result.failure(IOException("Could not connect to the voice verifier.")))
                        return
                    }
                    try {
                        val request = Message.obtain(null, CustomVoiceValidatorService.MSG_VALIDATE).apply {
                            data = spec.toBundle()
                            replyTo = replyMessenger
                        }
                        Messenger(service).send(request)
                    } catch (e: RemoteException) {
                        outcome.complete(
                            Result.failure(
                                IOException("This voice model crashed during safety verification and was not installed.", e)
                            )
                        )
                    }
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    if (!outcome.isCompleted) {
                        outcome.complete(
                            Result.failure(
                                IOException("This voice model crashed during safety verification and was not installed.")
                            )
                        )
                    }
                }

                override fun onBindingDied(name: ComponentName?) {
                    if (!outcome.isCompleted) {
                        outcome.complete(
                            Result.failure(
                                IOException("This voice model crashed during safety verification and was not installed.")
                            )
                        )
                    }
                }
            }

            val intent = Intent(appContext, CustomVoiceValidatorService::class.java)
            var bound = false
            try {
                bound = appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
                if (!bound) {
                    throw IOException("Could not start isolated voice verification.")
                }
                val result = withTimeoutOrNull(VALIDATION_TIMEOUT_MS) { outcome.await() }
                    ?: throw IOException("Voice verification timed out. Choose a valid offline TTS voice model.")
                result.getOrThrow()
            } finally {
                if (bound) {
                    runCatching { appContext.unbindService(connection) }
                }
                replyThread.quitSafely()
            }
        }
    }
}

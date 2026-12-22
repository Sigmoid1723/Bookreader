package com.sigmoid1723.bookreader

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.speech.tts.Voice
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.app.TaskStackBuilder
import androidx.core.content.ContextCompat
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import org.readium.navigator.media.tts.AndroidTtsNavigator
import org.readium.navigator.media.tts.TtsNavigatorFactory
import org.readium.navigator.media.tts.TtsEngineProvider
import org.readium.navigator.media.tts.android.AndroidTtsEngine
import org.readium.navigator.media.tts.android.AndroidTtsEngineProvider
import org.readium.navigator.media.tts.android.AndroidTtsPreferencesEditor
import org.readium.navigator.media.tts.android.AndroidTtsSettings
import org.readium.navigator.media.tts.TtsNavigator
import org.readium.navigator.media.tts.android.AndroidTtsPreferences
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.epub.EpubLayout
import org.readium.r2.shared.publication.presentation.presentation
import org.readium.r2.shared.util.Language
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.getOrElse

internal enum class SpeechCommand { SELECT, START, PAUSE, PLAY, STOP, SPEED, VOICE, CAST, PREVIOUS_SENTENCE, NEXT_SENTENCE, SLEEP_TIMER, SLEEP_OPTIONS }
internal enum class SpeechStatus { IDLE, PREPARING, LOADING, READY, PLAYING, PAUSED, ERROR }
internal data class SpeechState(
    val bookId: String? = null,
    val status: SpeechStatus = SpeechStatus.IDLE,
    val message: String? = null,
    val passage: Locator? = null,
    val pendingPassage: Locator? = null,
    val wordOffset: Int = 0,
    val language: Locale? = null,
    val sleepTimer: SleepTimer = SleepTimer.OFF,
    val sleepTimerDeadlineMs: Long? = null,
    val chapterTimerAvailable: Boolean = false,
    val needsVoiceSetup: Boolean = false,
    val sectionLabel: String? = null,
    val activeSpeaker: String? = null,
    val activeVoiceLabel: String? = null,
)

private class VoiceSetupRequired(language: Locale?) : IOException(voiceSetupMessage(language))

@OptIn(ExperimentalReadiumApi::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class ReadAloudService : MediaSessionService(), TtsNavigator.Listener {
    companion object {
        internal const val ACTION_CLOSE_APP = "com.sigmoid1723.bookreader.CLOSE_APP"
        private const val TIMER_OPTION = "sleep_timer"
        private const val UTTERANCE_WAKE_TIMEOUT_MS = 30 * 60 * 1000L
        private val previousSentence = SessionCommand(SpeechCommand.PREVIOUS_SENTENCE.name, Bundle.EMPTY)
        private val nextSentence = SessionCommand(SpeechCommand.NEXT_SENTENCE.name, Bundle.EMPTY)
        private val closeApp = SessionCommand(ACTION_CLOSE_APP, Bundle.EMPTY)
        private val mutableState = MutableStateFlow(SpeechState())
        internal val state = mutableState.asStateFlow()
        private var activeInstance: ReadAloudService? = null
        // Instrumentation can shorten the countdown while exercising the real foreground service.
        internal var sleepTimerDurationMillis: (SleepTimer) -> Long = { it.minutes * 60_000L }
        internal var sleepTimerFadeDurationMillis: Long = SleepTimerVolumeFader.DEFAULT_FADE_DURATION_MS
        internal var smartResumePauseThresholdMillis: Long = CallAwarePlayer.DEFAULT_LONG_PAUSE_MS
        internal var streamVolumeControlFactory: (Context) -> StreamVolumeControl = {
            AudioManagerStreamVolumeControl(it.getSystemService(AudioManager::class.java))
        }

        internal fun setSleepTimer(context: Context, bookId: String, timer: SleepTimer) {
            context.startService(Intent(context, ReadAloudService::class.java).setAction(SpeechCommand.SLEEP_TIMER.name)
                .putExtra(ReaderActivity.BOOK_ID, bookId).putExtra(TIMER_OPTION, timer.name))
        }

        internal fun setSleepFadeOut(context: Context, bookId: String, enabled: Boolean) {
            ReadAloudPrefs.setSleepFadeOutEnabled(context, enabled)
            val current = state.value
            if (current.bookId == bookId && current.status != SpeechStatus.IDLE && current.status != SpeechStatus.ERROR) {
                context.startService(Intent(context, ReadAloudService::class.java).setAction(SpeechCommand.SLEEP_OPTIONS.name)
                    .putExtra(ReaderActivity.BOOK_ID, bookId))
            }
        }

        internal fun settings(context: Context) = context.getSharedPreferences("read_aloud", Context.MODE_PRIVATE)

        internal fun selectBook(context: Context, book: Book) {
            val current = state.value
            if (current.bookId == null || current.status == SpeechStatus.ERROR) return
            if (book.format in BookFormats.comics) {
                // Image-only pages have no narration target. Keep the prior book resumable.
                send(context, current.bookId, SpeechCommand.PAUSE)
                return
            }
            context.startService(Intent(context, ReadAloudService::class.java).setAction(SpeechCommand.SELECT.name)
                .putExtra(ReaderActivity.BOOK_ID, book.id).putExtra("title", book.title))
        }

        internal fun clearError() {
            mutableState.update { if (it.status == SpeechStatus.ERROR) SpeechState() else it }
        }

        internal fun send(context: Context, bookId: String, command: SpeechCommand, locator: Locator? = null) {
            // Fast in-process dispatch avoids startService Binder IPC overhead on jumps and playback toggles.
            if (Looper.myLooper() == Looper.getMainLooper() &&
                activeInstance?.dispatchDirect(bookId, command) == true
            ) {
                return
            }
            val intent = Intent(context, ReadAloudService::class.java).setAction(command.name)
                .putExtra(ReaderActivity.BOOK_ID, bookId)
                .putExtra("locator", locator?.toJSON()?.toString())
            if (command == SpeechCommand.START) ContextCompat.startForegroundService(context, intent)
            else context.startService(intent)
        }
    }

    private val scope = MainScope()
    private val playbackLock = Mutex()
    private var playbackJob: Job? = null
    private var currentRequest = 0
    private var session: MediaSession? = null
    private var updateVoice: (() -> Unit)? = null
    private var updateCast: (() -> Unit)? = null
    private var selectTimer: ((SleepTimer) -> Unit)? = null
    private var updateOptions: (() -> Unit)? = null
    private var timerJob: Job? = null
    private var deadline: Long? = null
    private var chapterRange: IntRange? = null
    private var fadeDurationMs: Long = 0L
    private var activeFader: SleepTimerVolumeFader? = null
    private var sharedCustomBackend: CustomTtsBackend? = null

    private fun customBackend(): CustomTtsBackend =
        sharedCustomBackend ?: CustomTtsBackend(applicationContext).also { sharedCustomBackend = it }

    private fun clearTimer(restoreVolume: Boolean = true) {
        timerJob?.cancel()
        timerJob = null
        deadline = null
        chapterRange = null
        fadeDurationMs = 0L
        if (restoreVolume) activeFader?.restoreImmediately()
        mutableState.update { it.copy(sleepTimer = SleepTimer.OFF, sleepTimerDeadlineMs = null) }
    }
    private val closeButton by lazy {
        mediaButton(closeApp, R.drawable.close, R.string.close_app, CommandButton.SLOT_OVERFLOW)
    }
    private val playbackButtons by lazy {
        listOf(
            mediaButton(previousSentence, R.drawable.previous_sentence, R.string.previous_sentence, CommandButton.SLOT_BACK),
            mediaButton(nextSentence, R.drawable.next_sentence, R.string.next_sentence, CommandButton.SLOT_FORWARD),
            closeButton,
        )
    }

    private val mediaCallback = object : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(previousSentence).add(nextSentence).add(closeApp).build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailableSessionCommands(commands).build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ) = Futures.immediateFuture(SessionResult(when (customCommand) {
            closeApp -> {
                scope.launch { closeFromNotification() }
                SessionResult.RESULT_SUCCESS
            }
            previousSentence, nextSentence -> {
                val player = session.player as? SpeechNotificationPlayer
                if (player == null) SessionResult.RESULT_ERROR_INVALID_STATE
                else {
                    player.skipSentence(forward = customCommand == nextSentence)
                    SessionResult.RESULT_SUCCESS
                }
            }
            else -> SessionResult.RESULT_ERROR_NOT_SUPPORTED
        }))
    }

    private fun mediaButton(command: SessionCommand, icon: Int, label: Int, slot: Int) =
        CommandButton.Builder(CommandButton.ICON_UNDEFINED).setCustomIconResId(icon)
            .setDisplayName(getString(label)).setSessionCommand(command)
            .setSlots(slot).build()

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        setMediaNotificationProvider(object : DefaultMediaNotificationProvider(this) {
            override fun addNotificationActions(
                session: MediaSession,
                buttons: ImmutableList<CommandButton>,
                builder: NotificationCompat.Builder,
                actionFactory: MediaNotification.ActionFactory,
            ): IntArray = super.addNotificationActions(session, buttons, builder,
                object : MediaNotification.ActionFactory by actionFactory {
                    override fun createCustomActionFromCustomCommandButton(
                        session: MediaSession,
                        button: CommandButton,
                    ): NotificationCompat.Action =
                        if (button.sessionCommand == closeApp) closeNotificationAction()
                        else actionFactory.createCustomActionFromCustomCommandButton(session, button)
                })
        }.apply {
            setSmallIcon(R.drawable.bookreader_notification)
        })
    }

    private fun dispatchDirect(bookId: String, command: SpeechCommand): Boolean {
        if (bookId != state.value.bookId || playbackJob?.isActive != true) return false
        when (command) {
            SpeechCommand.PAUSE -> session?.player?.pause()
            SpeechCommand.PLAY -> session?.player?.play()
            SpeechCommand.SPEED -> session?.player?.setPlaybackSpeed(speechSpeed())
            SpeechCommand.VOICE -> {
                updateVoice?.invoke()
                updateCast?.invoke()
            }
            SpeechCommand.CAST -> updateCast?.invoke()
            SpeechCommand.PREVIOUS_SENTENCE, SpeechCommand.NEXT_SENTENCE ->
                (session?.player as? SpeechNotificationPlayer)?.skipSentence(forward = command == SpeechCommand.NEXT_SENTENCE)
            SpeechCommand.STOP -> onStopRequested()
            else -> return false
        }
        return true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CLOSE_APP) {
            closeFromNotification()
            return START_NOT_STICKY
        }
        if (intent?.action == null) {
            if (playbackJob?.isActive != true) {
                showLoadingNotification()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
                return START_NOT_STICKY
            }
            return super.onStartCommand(intent, flags, startId)
        }
        val command = SpeechCommand.entries.find { it.name == intent?.action }
            ?: return super.onStartCommand(intent, flags, startId)
        val id = intent?.getStringExtra(ReaderActivity.BOOK_ID) ?: return START_NOT_STICKY
        if (command == SpeechCommand.START || command == SpeechCommand.SELECT) {
            if (command == SpeechCommand.SELECT && (playbackJob?.isActive != true || state.value.bookId == id)) {
                if (playbackJob?.isActive != true) stopSelf(startId)
                return START_NOT_STICKY
            }
            showLoadingNotification()
            val locatorJson = intent.getStringExtra("locator")
            val startPlaying = command == SpeechCommand.START
            val opening = OpeningSpeechPlayer(id, intent.getStringExtra("title"), startPlaying, ::onStopRequested)
            session?.let {
                it.player.pause()
                it.setSessionActivity(readerIntent(id))
                it.player = opening
                it.setMediaButtonPreferences(listOf(closeButton))
            }
            if (state.value.bookId != id) clearTimer() else activeFader?.restoreImmediately()
            val chosenTimer = state.value.sleepTimer
            val chosenDeadline = deadline
            timerJob?.cancel()
            timerJob = null
            currentRequest = startId
            updateVoice = null
            updateCast = null
            selectTimer = null
            updateOptions = null
            playbackJob?.cancel()
            val pendingPassage = if (startPlaying) {
                SpeechResume.parseSavedLocator(locatorJson)
                    ?.takeIf { !it.text.highlight.isNullOrEmpty() && it.locations["speechOffset"] != null }
            } else null
            mutableState.value = SpeechState(
                id,
                if (startPlaying) SpeechStatus.LOADING else SpeechStatus.PREPARING,
                pendingPassage = pendingPassage,
                sleepTimer = chosenTimer,
                sleepTimerDeadlineMs = chosenDeadline,
            )
            playbackJob = scope.launch {
                playbackLock.withLock { read(id, locatorJson, startId, opening) }
            }
        } else if (dispatchDirect(id, command)) {
            return START_NOT_STICKY
        } else if (id == state.value.bookId && playbackJob?.isActive == true) {
            when (command) {
                SpeechCommand.SLEEP_TIMER -> SleepTimer.entries.firstOrNull { it.name == intent.getStringExtra(TIMER_OPTION) }
                    ?.let { selectTimer?.invoke(it) }
                SpeechCommand.SLEEP_OPTIONS -> updateOptions?.invoke()
                else -> Unit
            }
        } else if (playbackJob?.isActive != true) {
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private suspend fun read(id: String, start: String?, startId: Int, opening: OpeningSpeechPlayer) {
        var opened: Publication? = null
        var speech: AndroidTtsNavigator? = null
        val prefs = settings(this)
        var hasStartedPlayback = opening.playWhenReady
        val restoreWakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Bookreader:SleepRestore").apply { setReferenceCounted(false) }
        try {
            val library = (application as BookreaderApp).library
            val book = library.books.find(id) ?: throw IOException("This book is unavailable.")
            val installedVoices = coroutineScope {
                val voices = async {
                    SpeechVoiceCache.getOrLoad(this@ReadAloudService)
                }
                withContext(Dispatchers.IO) {
                    val file = library.file(book)
                    opened = if (book.format == "PDF") PdfSpeech.open(this@ReadAloudService, file, book) else library.open(book, forSpeech = true)
                }
                voices.await()
            }
            val publication = requireNotNull(opened)
            val bookLocale = publication.metadata.language?.locale?.takeIf { it.language.isNotEmpty() }
            val preferred = ReadAloudPrefs.effectiveNarratorVoice(this@ReadAloudService, id)
            val customVoices = withContext(Dispatchers.IO) { CustomVoices.list(this@ReadAloudService) }
            val preferredCustomSel = CustomVoices.parsePreference(preferred)
            val preferredCustom = preferredCustomSel
                ?.let { sel -> customVoices.firstOrNull { it.id == sel.voiceId } }
                ?.takeIf { withContext(Dispatchers.IO) { CustomVoices.verifyIntegrity(this@ReadAloudService, it) } }
            val preferredCustomSid = preferredCustom?.let { pack ->
                (preferredCustomSel?.speakerId ?: 0).coerceIn(0, (pack.numSpeakers - 1).coerceAtLeast(0))
            } ?: 0
            val hasSystemVoice = installedVoices.isNotEmpty() &&
                (bookLocale == null || installedVoices.any { it.name == preferred } ||
                    rankedSpeechVoices(installedVoices, bookLocale).isNotEmpty())
            val fallbackCustom = if (preferredCustom == null && !hasSystemVoice) {
                pickBestCustomVoice(customVoices, bookLocale)
                    ?.takeIf { withContext(Dispatchers.IO) { CustomVoices.verifyIntegrity(this@ReadAloudService, it) } }
            } else null
            val initialCustomVoice = preferredCustom ?: fallbackCustom
            val initialCustomSpeakerId = if (preferredCustom != null) preferredCustomSid else 0
            if (initialCustomVoice == null && !hasSystemVoice) {
                throw VoiceSetupRequired(bookLocale)
            }
            val voiceSelector = AndroidTtsEngine.VoiceSelector { language, available ->
                val locale = language?.locale ?: Locale.getDefault()
                val target = bookLocale?.takeIf {
                    it.language == locale.language && locale.country.isEmpty() && locale.script.isEmpty()
                } ?: locale
                rankedSpeechVoices(installedVoices, preferredSpeechLocale(target))
                    .firstNotNullOfOrNull { candidate ->
                        available.firstOrNull { it.id.value == candidate.name && !it.requiresNetwork }
                    }
            }
            val androidProvider = AndroidTtsEngineProvider(this, voiceSelector = voiceSelector)
            var prepareUtterance: (String) -> Int? = { 0 }
            var hybridEngine: HybridSpeechEngine? = null
            val engineProvider = object : TtsEngineProvider<AndroidTtsSettings, AndroidTtsPreferences,
                AndroidTtsPreferencesEditor, AndroidTtsEngine.Error, AndroidTtsEngine.Voice> by androidProvider {
                override suspend fun createEngine(publication: Publication, preferences: AndroidTtsPreferences) =
                    if (installedVoices.isNotEmpty()) {
                        val androidResult = androidProvider.createEngine(publication, preferences)
                        val androidEngine = androidResult.getOrNull()
                        if (androidEngine != null) {
                            val hybrid = HybridSpeechEngine(
                                context = this@ReadAloudService,
                                androidEngine = androidEngine,
                                initialCustomVoice = initialCustomVoice,
                                initialCustomSpeakerId = initialCustomSpeakerId,
                                initialLanguage = bookLocale ?: Locale.getDefault(),
                                initialPreferences = preferences,
                                sharedCustomBackend = customBackend(),
                            )
                            hybrid.onActiveSpeakerChanged = { speaker, voiceLabel ->
                                mutableState.update {
                                    if (it.bookId == id) it.copy(activeSpeaker = speaker, activeVoiceLabel = voiceLabel) else it
                                }
                            }
                            hybridEngine = hybrid
                            Try.success(SleepTimerSpeechEngine(hybrid, scope) { prepareUtterance(it) })
                        } else if (initialCustomVoice != null) {
                            val hybrid = HybridSpeechEngine(
                                context = this@ReadAloudService,
                                androidEngine = null,
                                initialCustomVoice = initialCustomVoice,
                                initialCustomSpeakerId = initialCustomSpeakerId,
                                initialLanguage = bookLocale ?: Locale.getDefault(),
                                initialPreferences = preferences,
                                sharedCustomBackend = customBackend(),
                            )
                            hybrid.onActiveSpeakerChanged = { speaker, voiceLabel ->
                                mutableState.update {
                                    if (it.bookId == id) it.copy(activeSpeaker = speaker, activeVoiceLabel = voiceLabel) else it
                                }
                            }
                            hybridEngine = hybrid
                            Try.success(SleepTimerSpeechEngine(hybrid, scope) { prepareUtterance(it) })
                        } else {
                            androidResult
                        }
                    } else if (initialCustomVoice != null) {
                        val hybrid = HybridSpeechEngine(
                            context = this@ReadAloudService,
                            androidEngine = null,
                            initialCustomVoice = initialCustomVoice,
                            initialCustomSpeakerId = initialCustomSpeakerId,
                            initialLanguage = bookLocale ?: Locale.getDefault(),
                            initialPreferences = preferences,
                            sharedCustomBackend = customBackend(),
                        )
                        hybrid.onActiveSpeakerChanged = { speaker, voiceLabel ->
                            mutableState.update {
                                if (it.bookId == id) it.copy(activeSpeaker = speaker, activeVoiceLabel = voiceLabel) else it
                            }
                        }
                        hybridEngine = hybrid
                        Try.success(SleepTimerSpeechEngine(hybrid, scope) { prepareUtterance(it) })
                    } else {
                        androidProvider.createEngine(publication, preferences)
                    }
            }
            val factory = TtsNavigatorFactory(application, publication, engineProvider,
                tokenizerFactory = SpeechPassage::tokenizer) ?: throw IOException("This book has no readable text.")
            val saved = start ?: prefs.getString(id, null)
            val initial = when {
                saved != null -> Locator.fromJSON(JSONObject(saved))
                book.format == "PDF" -> PdfSpeech.locator(book.locator?.toIntOrNull() ?: 1)
                else -> book.locator?.let { Locator.fromJSON(JSONObject(it)) }
            }
            val savedOffset = initial?.let(SpeechResume::savedWordOffset) ?: 0
            val startPassage = initial?.copyWithLocations(
                otherLocations = initial.locations.otherLocations - SpeechResume.SLEEP_WORD_OFFSET)
            val initialPrefs = initialSpeechPreferences(preferred, initialCustomVoice, installedVoices, bookLocale)
            val player = factory.createNavigator(this, startPassage, initialPrefs)
                .getOrElse { error ->
                    if (error !is org.readium.navigator.media.tts.TtsNavigatorFactory.Error.UnsupportedPublication) {
                        throw VoiceSetupRequired(bookLocale)
                    }
                    val message = when {
                        book.format == "PDF" ->
                            "No readable text from this page onward. Scan recognition supports Latin-script text."
                        else -> "No readable text at this position."
                    }
                    throw IOException(message)
                }
            speech = player
            currentCoroutineContext().ensureActive()
            val bookLanguage = player.settings.value.language.locale
            val navigation = if (book.format != "PDF") BookNavigation(publication) else null
            val fixedLayout = publication.metadata.presentation.layout == EpubLayout.FIXED
            var lastSectionLabel: String? = null
            fun recordSection(locator: Locator): String? {
                val label = if (book.format == "PDF") {
                    SpeechResume.pdfPage(locator)?.let { "Page $it" }
                } else {
                    navigation?.let { chapterTitleForLocator(it, locator, fixedLayout) }?.takeIf { it.isNotBlank() }
                }
                if (label != null && label != lastSectionLabel) {
                    lastSectionLabel = label
                    ReadAloudPrefs.setListeningSection(this@ReadAloudService, id, label)
                }
                return label
            }
            val initialSection = recordSection(startPassage ?: player.location.value.utteranceLocator)
            var controlsRef: CallAwarePlayer? = null
            updateVoice = { applyVoice(id, player, hybridEngine, installedVoices, bookLanguage, controlsRef) }
            updateCast = {
                val engine = hybridEngine
                if (engine != null) {
                    val enabled = ReadAloudPrefs.isLiveCastEnabled(this@ReadAloudService, id)
                    if (!enabled) {
                        engine.setLiveCastRouter(null)
                        mutableState.update { if (it.bookId == id) it.copy(activeSpeaker = null, activeVoiceLabel = null) else it }
                    } else {
                        scope.launch {
                            val chars = withContext(Dispatchers.IO) { library.books.charactersForBook(id) }
                            val validCustom = withContext(Dispatchers.IO) { CustomVoices.list(this@ReadAloudService) }
                            if (currentRequest == startId && ReadAloudPrefs.isLiveCastEnabled(this@ReadAloudService, id) && chars.isNotEmpty()) {
                                engine.setLiveCastRouter(LiveCastRouter(chars), validCustom)
                            } else if (currentRequest == startId) {
                                engine.setLiveCastRouter(null)
                                mutableState.update { if (it.bookId == id) it.copy(activeSpeaker = null, activeVoiceLabel = null) else it }
                            }
                        }
                    }
                }
            }
            updateVoice?.invoke()
            hybridEngine?.warmUpIfCustom()
            updateCast?.invoke()
            mutableState.update {
                it.copy(
                    language = bookLanguage.takeIf { locale -> locale.language.isNotEmpty() },
                    sectionLabel = initialSection ?: it.sectionLabel,
                )
            }
            val fader = SleepTimerVolumeFader(streamVolumeControlFactory(this), scope)
            activeFader?.restoreImmediately()
            activeFader = fader
            val chapters = if (book.format != "PDF" && book.format != "TXT") SpeechChapters(publication) else null
            var checkpoint = if (savedOffset > 0) startPassage else null
            var checkpointOffset = savedOffset
            var frozenCheckpoint: Pair<Locator, Int>? = null
            var savedPassage: Locator? = null
            var pausingForTimer = false

            val controls = CallAwarePlayer(
                player = player.asMedia3Player(),
                smartResumeEnabled = { ReadAloudPrefs.isSmartResumeEnabled(this@ReadAloudService) },
                longPauseThresholdMs = { smartResumePauseThresholdMillis },
                onBeforePlay = {
                    frozenCheckpoint = null
                    fader.restoreImmediately()
                },
                onSmartRewind = {
                    checkpoint = null
                    checkpointOffset = 0
                    frozenCheckpoint = null
                    player.skipToPreviousUtterance()
                },
                onPaused = { _ ->
                    if (!prefs.contains(ReadAloudPrefs.pausedAtKey(id))) {
                        prefs.edit().putLong(ReadAloudPrefs.pausedAtKey(id), System.currentTimeMillis()).apply()
                    }
                    if (!pausingForTimer) fader.restoreAfterPause()
                },
            ).apply { setPlaybackSpeed(speechSpeed()) }
            controlsRef = controls

            if (start != null) {
                prefs.edit().remove(ReadAloudPrefs.pausedAtKey(id)).apply()
            } else if (saved != null) {
                val savedPausedAt = prefs.getLong(ReadAloudPrefs.pausedAtKey(id), -1L)
                if (savedPausedAt > 0L) {
                    controls.seedPauseElapsed(System.currentTimeMillis() - savedPausedAt)
                }
            }

            fun passage() = SpeechPassage.withContext(player.location.value.utteranceLocator)

            fun savePassage(passage: Locator, offset: Int = 0) {
                val savedPosition = if (offset > 0) passage.copyWithLocations(
                    otherLocations = passage.locations.otherLocations + (SpeechResume.SLEEP_WORD_OFFSET to offset)) else passage
                if (savedPosition != savedPassage) {
                    prefs.edit().putString(id, savedPosition.toJSON().toString()).apply()
                    savedPassage = savedPosition
                }
            }

            fun pauseForTimer(passage: Locator, offset: Int, restoreVolumeAfterPause: Boolean = false) {
                checkpoint = passage
                checkpointOffset = offset
                frozenCheckpoint = passage to offset
                savePassage(passage, offset)
                pausingForTimer = true
                try {
                    controls.pause()
                } finally {
                    pausingForTimer = false
                }
                if (restoreVolumeAfterPause) {
                    restoreWakeLock.acquire(2_000L)
                    fader.restoreAfterPause {
                        if (restoreWakeLock.isHeld) restoreWakeLock.release()
                    }
                }
                mutableState.update { it.copy(passage = passage, wordOffset = offset) }
                clearTimer(restoreVolume = !restoreVolumeAfterPause)
            }

            fun countdown() {
                val end = deadline ?: return
                timerJob?.cancel()
                timerJob = scope.launch {
                    while (true) {
                        val remaining = end - SystemClock.elapsedRealtime()
                        if (remaining <= 0L) break
                        val fadeSpan = fadeDurationMs
                        val fadeEnabled = fadeSpan > 0L && ReadAloudPrefs.isSleepFadeOutEnabled(this@ReadAloudService)
                        if (fadeEnabled && remaining <= fadeSpan) {
                            if (player.playback.value.playWhenReady) fader.applyFade(remaining)
                            else fader.restoreImmediately()
                            delay(minOf(SleepTimerVolumeFader.FADE_STEP_INTERVAL_MS, remaining).coerceAtLeast(1L))
                        } else {
                            fader.restoreImmediately()
                            val waitMs = if (fadeEnabled) remaining - fadeSpan else remaining
                            delay(waitMs.coerceAtLeast(1L))
                        }
                    }
                    val current = passage()
                    pauseForTimer(
                        current,
                        player.location.value.range?.first
                            ?: checkpointOffset.takeIf { checkpoint == current } ?: 0,
                        restoreVolumeAfterPause = true,
                    )
                }
            }

            selectTimer = select@{ choice ->
                val range = if (choice == SleepTimer.CHAPTER) chapters?.chapterAt(passage().href)
                    ?: return@select else null
                clearTimer()
                chapterRange = range
                val durationMs = if (choice.minutes > 0) sleepTimerDurationMillis(choice) else 0L
                val end = if (durationMs > 0L) SystemClock.elapsedRealtime() + durationMs else null
                fadeDurationMs = SleepTimerVolumeFader.effectiveFadeDurationMs(durationMs, sleepTimerFadeDurationMillis)
                deadline = end
                if (end != null) countdown()
                mutableState.update { it.copy(sleepTimer = choice, sleepTimerDeadlineMs = end) }
            }

            updateOptions = {
                if (deadline != null) {
                    if (!ReadAloudPrefs.isSleepFadeOutEnabled(this@ReadAloudService)) fader.restoreImmediately()
                    countdown()
                } else {
                    fader.restoreImmediately()
                }
            }

            val lookahead = ChapterSentenceLookahead(publication, scope, bookLocale).also {
                it.preload((startPassage ?: player.location.value.utteranceLocator).href)
            }
            prepareUtterance = prepare@{ text ->
                if (currentRequest != startId) return@prepare null
                val current = passage()
                val resumeAt = checkpoint?.takeIf {
                    it.href.isEquivalent(current.href) && it.text.highlight == current.text.highlight &&
                        it.text.before == current.text.before
                }?.let { checkpointOffset.takeIf { offset -> offset in text.indices } } ?: 0
                val reachedChapter = chapterRange?.let { range ->
                    val index = chapters?.indexOf(current.href) ?: -1
                    index > range.last
                } == true
                val timerExpired = deadline?.let { SystemClock.elapsedRealtime() >= it } == true
                if (reachedChapter || timerExpired) {
                    pauseForTimer(current, resumeAt, restoreVolumeAfterPause = timerExpired)
                    return@prepare null
                }
                if (resumeAt > 0) checkpoint = current else {
                    checkpoint = null
                    checkpointOffset = 0
                }
                val upcoming = lookahead.nextAfter(current.href, text, count = 2)
                hybridEngine?.setNextUtteranceContext(
                    href = current.href.toString(),
                    fullText = text,
                    dropOffset = resumeAt,
                    upcomingTexts = upcoming,
                )
                resumeAt
            }
            countdown()
            val notificationPlayer = SpeechNotificationPlayer(controls, player) {
                checkpoint = null
                checkpointOffset = 0
                frozenCheckpoint = null
                controls.clearPendingSmartResume()
            }
            val media = session
            if (media == null) {
                session = MediaSession.Builder(this, notificationPlayer).setSessionActivity(readerIntent(id))
                    .setCallback(mediaCallback).setMediaButtonPreferences(playbackButtons).build()
                    .also(::addSession)
            } else {
                media.player = notificationPlayer
                media.setMediaButtonPreferences(playbackButtons)
            }
            coroutineScope {
                val notification = launch {
                    val metadata = controls.mediaMetadata
                    if (metadata.artworkData == null && metadata.artworkUri == null) {
                        launch { notificationArtwork(library, book)?.let(notificationPlayer::setCover) }
                    }
                    updateListeningDetails(library, book, publication, player, notificationPlayer)
                }
                val calls = launch(start = CoroutineStart.UNDISPATCHED) {
                    controls.monitorAudioMode(this@ReadAloudService)
                }
                val wakeLock = getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Bookreader:ReadAloud").apply { setReferenceCounted(false) }
                val power = launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        // Renew at each utterance so a stalled engine cannot keep the CPU awake indefinitely.
                        combine(player.playback.map { it.playWhenReady }.distinctUntilChanged(),
                            player.location.map { it.utteranceLocator }.distinctUntilChanged()) { playing, _ -> playing }
                            .collect { playing ->
                                if (playing) wakeLock.acquire(UTTERANCE_WAKE_TIMEOUT_MS)
                                else if (wakeLock.isHeld) wakeLock.release()
                            }
                    } finally {
                        if (wakeLock.isHeld) wakeLock.release()
                    }
                }
                val positions = launch {
                    player.playback.first { it.playWhenReady }
                    player.location.collect { location ->
                        if (currentRequest != startId) return@collect
                        val passage = SpeechPassage.withContext(location.utteranceLocator)
                        val frozen = frozenCheckpoint?.takeIf { it.first == passage }?.second
                        val offset = frozen ?: checkpointOffset.takeIf { checkpoint == passage } ?: 0
                        savePassage(passage, offset)
                        val section = recordSection(passage)
                        mutableState.update {
                            if (it.bookId == id) it.copy(
                                passage = passage,
                                pendingPassage = null,
                                wordOffset = frozen ?: location.range?.first ?: offset,
                                chapterTimerAvailable = chapters?.chapterAt(passage.href) != null,
                                sectionLabel = section ?: it.sectionLabel,
                            ) else it
                        }
                    }
                }
                var started = opening.playWhenReady
                if (started) controls.play()
                val terminal = player.playback.first { playback ->
                    when (playback.state) {
                        is TtsNavigator.State.Failure, TtsNavigator.State.Ended -> true
                        else -> {
                            if (playback.playWhenReady) {
                                started = true
                                hasStartedPlayback = true
                                frozenCheckpoint = null
                                if (prefs.contains(ReadAloudPrefs.pausedAtKey(id))) {
                                    prefs.edit().remove(ReadAloudPrefs.pausedAtKey(id)).apply()
                                }
                            }
                            val status = when {
                                playback.playWhenReady -> SpeechStatus.PLAYING
                                started -> SpeechStatus.PAUSED
                                else -> SpeechStatus.READY
                            }
                            val resolvedPassage = if (status == SpeechStatus.PLAYING) {
                                SpeechPassage.withContext(player.location.value.utteranceLocator)
                            } else null
                            mutableState.update {
                                it.copy(
                                    status = status,
                                    passage = it.passage ?: resolvedPassage,
                                    pendingPassage = null,
                                    activeSpeaker = if (status == SpeechStatus.PLAYING) it.activeSpeaker else null,
                                    activeVoiceLabel = if (status == SpeechStatus.PLAYING) it.activeVoiceLabel else null,
                                )
                            }
                            false
                        }
                    }
                }
                power.cancelAndJoin()
                calls.cancelAndJoin()
                positions.cancelAndJoin()
                notification.cancelAndJoin()
                val failure = terminal.state as? TtsNavigator.State.Failure
                if (failure != null) {
                    when (failure.error.cause) {
                        is AndroidTtsEngine.Error.LanguageMissingData, AndroidTtsEngine.Error.NotInstalledYet ->
                            throw VoiceSetupRequired(bookLocale ?: bookLanguage)
                    }
                    val reason = failure.error.cause?.message ?: failure.error.message
                    throw IOException("Read-aloud stopped. $reason")
                }
                prefs.edit()
                    .remove(id)
                    .remove(ReadAloudPrefs.pausedAtKey(id))
                    .remove(ReadAloudPrefs.listeningSectionKey(id))
                    .apply()
                mutableState.value = SpeechState()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (currentRequest == startId) {
                mutableState.update { it.copy(status = SpeechStatus.ERROR, pendingPassage = null,
                    needsVoiceSetup = e is VoiceSetupRequired,
                    message = (e as? IOException)?.message ?: "Could not start read-aloud.") }
            }
        } finally {
            if (hasStartedPlayback && prefs.contains(id) && !prefs.contains(ReadAloudPrefs.pausedAtKey(id))) {
                prefs.edit().putLong(ReadAloudPrefs.pausedAtKey(id), System.currentTimeMillis()).apply()
            }
            if (restoreWakeLock.isHeld) restoreWakeLock.release()
            if (currentRequest == startId) {
                clearTimer()
                activeFader = null
                selectTimer = null
                updateOptions = null
                updateVoice = null
                releaseMediaSession()
            }
            speech?.close()
            withContext(NonCancellable + Dispatchers.IO) { opened?.close() }
            // A newer start may already own the foreground notification.
            if (currentRequest == startId) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private suspend fun notificationArtwork(library: Library, book: Book): ByteArray? = withContext(Dispatchers.IO) {
        val cover = library.covers.load(book) ?: return@withContext null
        val size = maxOf(cover.width, cover.height)
        val artwork = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        try {
            // The same artwork can appear as a thumbnail or a backdrop on a single device.
            val canvas = Canvas(artwork)
            canvas.drawColor(getColor(R.color.media_cover_paper))
            val scale = .96f
            val coverWidth = cover.width * scale
            val coverHeight = cover.height * scale
            val left = (size - coverWidth) / 2f
            val top = (size - coverHeight) / 2f
            val bounds = RectF(left, top, left + coverWidth, top + coverHeight)
            canvas.drawBitmap(cover, null, bounds, Paint(Paint.FILTER_BITMAP_FLAG))
            val output = ByteArrayOutputStream()
            if (artwork.compress(Bitmap.CompressFormat.PNG, 100, output)) output.toByteArray() else null
        } finally {
            artwork.recycle()
        }
    }

    private suspend fun updateListeningDetails(
        library: Library,
        book: Book,
        publication: Publication,
        speech: AndroidTtsNavigator,
        notification: SpeechNotificationPlayer,
    ) {
        val readingOrder = speech.readingOrder.items
        val sectionIndices = readingOrder.mapIndexed { index, item -> item.href to index }.toMap()
        val bookLengthFlow = MutableStateFlow<BookReadingLength?>(null)
        val rateTracker = SpeechRateTracker()
        val utterances = speech.location
            .map { Triple(it.href, it.utterance, it.utteranceLocator) }
            .distinctUntilChanged()
        val speeds = speech.settings.map { it.speed }.distinctUntilChanged()
        val playing = speech.playback.map {
            it.playWhenReady && it.state is TtsNavigator.State.Ready
        }.distinctUntilChanged()

        coroutineScope {
            launch {
                bookLengthFlow.value = ListeningEstimate.measure(this@ReadAloudService, library, book, publication)
            }
            var lastHref: Url? = null
            var lastProgression: Double? = null
            var lastUtteranceLocator: Locator? = null
            var lastUtteranceText: String? = null
            var lastUtteranceStartMs: Long? = null
            var lastUtteranceSpeed = speech.settings.value.speed
            var wasPlaying = false
            var spokenInBlock = 0.0
            val blockOffsets = LinkedHashMap<Locator, Double>()

            combine(utterances, speeds, playing, bookLengthFlow) { utterance, speed, isPlaying, bookLength ->
                ListeningSnapshot(utterance.first, utterance.second, utterance.third, speed, isPlaying, bookLength)
            }.collect { snapshot ->
                val (href, utteranceText, utteranceLocator, speed, isPlaying, bookLength) = snapshot
                val positions = utteranceLocator.locations
                val utteranceChanged = href != lastHref || utteranceLocator != lastUtteranceLocator
                if (utteranceChanged) {
                    val prevText = lastUtteranceText
                    val prevStart = lastUtteranceStartMs
                    val prevUnits = prevText?.let(ListeningEstimate::countTextUnits) ?: 0.0
                    if (wasPlaying && isPlaying && prevStart != null && lastUtteranceSpeed == speed) {
                        rateTracker.record(prevUnits, SystemClock.elapsedRealtime() - prevStart, speed)
                    }
                    if (href != lastHref || positions.progression != lastProgression) {
                        blockOffsets.clear()
                        spokenInBlock = 0.0
                        blockOffsets[utteranceLocator] = 0.0
                    } else {
                        val existing = blockOffsets[utteranceLocator]
                        if (existing != null) {
                            spokenInBlock = existing
                        } else {
                            spokenInBlock += prevUnits
                            blockOffsets[utteranceLocator] = spokenInBlock
                        }
                    }
                    lastHref = href
                    lastProgression = positions.progression
                    lastUtteranceLocator = utteranceLocator
                    lastUtteranceText = utteranceText
                    lastUtteranceSpeed = speed
                    lastUtteranceStartMs = if (isPlaying) SystemClock.elapsedRealtime() else null
                } else if (!isPlaying || !wasPlaying || speed != lastUtteranceSpeed) {
                    lastUtteranceSpeed = speed
                    lastUtteranceStartMs = null
                }
                wasPlaying = isPlaying

                val sectionIndex = sectionIndices[href]
                    ?: readingOrder.indexOfFirst { it.href.isEquivalent(href) }.takeIf { it >= 0 }
                val percent: Int?
                val remainingSeconds: Long?
                val totalSeconds: Long?
                val baseTotalMs: Long?
                val basePositionMs: Long?
                if (bookLength != null && bookLength.totalUnits > 0.0) {
                    val total = bookLength.totalUnits
                    val completed = if (sectionIndex != null) {
                        bookLength.completedUnits(sectionIndex, positions.progression ?: 0.0, spokenInBlock)
                    } else {
                        positions.totalProgression?.let { total * it.coerceIn(0.0, 1.0) }
                    }
                    val fraction = completed?.let { (it / total).coerceIn(0.0, 1.0) }
                    percent = fraction?.let { (it * 100.0).toInt() }
                    totalSeconds = rateTracker.estimatedSeconds(total, speed)
                    remainingSeconds = completed?.let {
                        rateTracker.estimatedSeconds((total - it).coerceAtLeast(0.0), speed)
                    }
                    val totalMs = rateTracker.estimatedMillis(total, 1.0)
                    baseTotalMs = totalMs
                    basePositionMs = completed?.let { rateTracker.estimatedMillis(it, 1.0).coerceIn(0L, totalMs) }
                } else {
                    val fraction = positions.totalProgression ?: sectionIndex?.let { index ->
                        (index + (positions.progression ?: 0.0)) / readingOrder.size
                    }
                    percent = fraction?.let { (it.coerceIn(0.0, 1.0) * 100.0).toInt() }
                    totalSeconds = null
                    remainingSeconds = null
                    baseTotalMs = null
                    basePositionMs = null
                }
                val details = ListeningEstimate.formatNotificationDetails(
                    this@ReadAloudService, percent, remainingSeconds, totalSeconds, speed,
                )
                notification.updateProgress(details, basePositionMs, baseTotalMs)
            }
        }
    }

    private data class ListeningSnapshot(
        val href: Url,
        val utterance: String,
        val utteranceLocator: Locator,
        val speed: Double,
        val isPlaying: Boolean,
        val bookLength: BookReadingLength?,
    )

    private fun readerIntent(id: String): PendingIntent {
        val target = Intent(this, ReaderActivity::class.java).setData(Uri.fromParts("bookreader", id, null))
            .putExtra(ReaderActivity.BOOK_ID, id)
        return requireNotNull(TaskStackBuilder.create(this).addNextIntentWithParentStack(target)
            .getPendingIntent(0, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    }

    private fun releaseMediaSession() {
        val media = session ?: return
        session = null
        removeSession(media)
        // Clear the posted notification and invalidate pending artwork updates.
        onUpdateNotification(media, false)
        media.release()
    }

    private fun speechSpeed() = SpeechSpeed.sanitize(settings(this).getFloat("speed", SpeechSpeed.DEFAULT))

    private fun speechPreferences() = AndroidTtsPreferences(speed = speechSpeed().toDouble())

    private fun initialSpeechPreferences(
        preferred: String?,
        initialCustomVoice: CustomVoice?,
        installedVoices: List<Voice>,
        bookLocale: Locale?,
    ): AndroidTtsPreferences {
        if (initialCustomVoice != null || preferred.isNullOrBlank()) return speechPreferences()
        val match = installedVoices.firstOrNull { it.name == preferred } ?: return speechPreferences()
        val voiceLang = Language(match.locale.toLanguageTag())
        val voices = mapOf(Language(match.locale.language) to AndroidTtsEngine.Voice.Id(match.name))
        val overrideLang = if (bookLocale != null && speechVoiceLanguageOverride(bookLocale, match.locale)) voiceLang else null
        return AndroidTtsPreferences(
            language = overrideLang,
            speed = speechSpeed().toDouble(),
            voices = voices,
        )
    }

    private fun pickBestCustomVoice(voices: List<CustomVoice>, bookLocale: Locale?): CustomVoice? {
        if (voices.isEmpty()) return null
        if (bookLocale != null && bookLocale.language.isNotEmpty()) {
            voices.firstOrNull { it.locale == bookLocale }?.let { return it }
            voices.firstOrNull { it.locale.language.equals(bookLocale.language, ignoreCase = true) }?.let { return it }
        }
        return voices.first()
    }

    private fun applyVoice(
        bookId: String,
        speech: AndroidTtsNavigator,
        hybrid: HybridSpeechEngine?,
        installed: List<Voice>,
        bookLanguage: Locale,
        controls: CallAwarePlayer?,
    ) {
        val preferred = ReadAloudPrefs.effectiveNarratorVoice(this, bookId)
        val customSel = CustomVoices.parsePreference(preferred)
        val custom = customSel?.let { CustomVoices.findValid(this, it.voiceId) }
            ?.takeIf { CustomVoices.verifyIntegrity(this, it) }
        val customSid = custom?.let { pack ->
            (customSel?.speakerId ?: 0).coerceIn(0, (pack.numSpeakers - 1).coerceAtLeast(0))
        } ?: 0
        val wasPlaying = controls?.playWhenReady == true
        val wasCustom = hybrid?.isUsingCustomVoice() == true
        val prevVoiceId = hybrid?.currentCustomVoiceId()
        val prevSpeakerId = hybrid?.currentCustomSpeakerId()
        if (custom != null) {
            val changed = !wasCustom || prevVoiceId != custom.id || prevSpeakerId != customSid
            hybrid?.setCustomVoice(custom, customSid)
            if (wasPlaying && changed) {
                controls?.pause()
                controls?.play()
            }
            return
        }
        if (installed.isEmpty()) {
            val fallback = pickBestCustomVoice(CustomVoices.list(this), bookLanguage)
                ?.takeIf { CustomVoices.verifyIntegrity(this, it) }
            hybrid?.setCustomVoice(fallback, 0)
            return
        }
        hybrid?.setCustomVoice(null, 0)
        val voice = if (installed.any { it.name == preferred }) {
            speech.voices.firstOrNull { it.id.value == preferred && !it.requiresNetwork }
        } else null
        val current = speech.settings.value
        val voices = voice?.let {
            mapOf(Language(it.language.locale.language) to it.id)
        }.orEmpty()
        val language = voice?.language?.takeIf { speechVoiceLanguageOverride(bookLanguage, it.locale) }
        if (voices != current.voices || language != current.language.takeIf { current.overrideContentLanguage }) {
            speech.submitPreferences(AndroidTtsPreferences(
                language = language, pitch = current.pitch, speed = current.speed, voices = voices,
            ))
        }
        if (wasPlaying && wasCustom) {
            controls?.pause()
            controls?.play()
        }
    }

    private fun showLoadingNotification() {
        val channel = DefaultMediaNotificationProvider.DEFAULT_CHANNEL_ID
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(channel, "Read aloud", NotificationManager.IMPORTANCE_LOW))
        }
        val notification = NotificationCompat.Builder(this, channel)
            .setSmallIcon(R.drawable.bookreader_notification).setContentTitle("Opening read-aloud…").setOnlyAlertOnce(true)
            .addAction(closeNotificationAction())
            .build()
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else 0
        ServiceCompat.startForeground(this, DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID,
            notification, serviceType)
    }

    private fun closeNotificationAction(): NotificationCompat.Action {
        val intent = Intent(this, CloseFromNotificationActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pendingIntent = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Action(R.drawable.close, getString(R.string.close_app), pendingIntent)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    private fun closeFromNotification() {
        onStopRequested()
        (application as BookreaderApp).closeActivities()
    }

    override fun onStopRequested() {
        currentRequest = 0
        clearTimer()
        activeFader = null
        selectTimer = null
        updateOptions = null
        updateVoice = null
        updateCast = null
        mutableState.value = SpeechState()
        val player = session?.player
        releaseMediaSession()
        stopForeground(STOP_FOREGROUND_REMOVE)
        player?.pause()
        playbackJob?.cancel()
        sharedCustomBackend?.releaseModel()
        stopSelf()
    }

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        scope.cancel()
        sharedCustomBackend?.close()
        sharedCustomBackend = null
        activeFader?.restoreImmediately()
        activeFader = null
        releaseMediaSession()
        if (state.value.status != SpeechStatus.ERROR) mutableState.value = SpeechState()
        super.onDestroy()
    }
}

/**
 * Asynchronously indexes the tokenized sentences of the active chapter so CustomTtsBackend
 * can pre-synthesize sentence N+1 while sentence N plays, cutting inter-sentence gaps to ~0 ms.
 */
@OptIn(ExperimentalReadiumApi::class)
private class ChapterSentenceLookahead(
    private val publication: Publication,
    private val scope: CoroutineScope,
    private val language: Locale?,
) {
    @Volatile private var cachedHref: String? = null
    @Volatile private var sentences: List<String> = emptyList()
    @Volatile private var normalizedSentences: List<String> = emptyList()
    @Volatile private var loadingHref: String? = null
    private var lastIndex: Int = -1

    private fun normalize(text: String): String =
        text.trim().replace(Regex("\\s+"), " ")

    fun preload(href: Url) {
        val hrefKey = href.removeFragment().toString()
        if (cachedHref == hrefKey || loadingHref == hrefKey) return
        loadingHref = hrefKey
        lastIndex = -1
        scope.launch(Dispatchers.IO) {
            val loaded = runCatching {
                val link = publication.readingOrder.firstOrNull {
                    it.url().removeFragment().isEquivalent(href.removeFragment())
                } ?: return@runCatching emptyList()
                val res = publication.get(link) ?: return@runCatching emptyList()
                val html = try {
                    res.read().getOrNull()?.decodeToString().orEmpty()
                } finally {
                    res.close()
                }
                if (html.isBlank()) return@runCatching emptyList()
                val doc = org.jsoup.Jsoup.parse(html)
                doc.select("script, style, nav").remove()
                val tokenizer = SpeechPassage.tokenizer(language?.let(::Language))
                val out = ArrayList<String>()
                val blocks = doc.select("p, blockquote, h1, h2, h3, h4, h5, h6")
                for (el in blocks) {
                    val blockText = el.text().trim()
                    if (blockText.isEmpty()) continue
                    for (range in tokenizer.tokenize(blockText)) {
                        val s = blockText.substring(range).trim()
                        if (s.isNotEmpty()) out += s
                    }
                }
                out
            }.getOrDefault(emptyList())
            if (loadingHref == hrefKey) {
                cachedHref = hrefKey
                sentences = loaded
                normalizedSentences = loaded.map(::normalize)
                lastIndex = -1
            }
        }
    }

    fun nextAfter(href: Url, currentText: String, count: Int = 2): List<String> {
        val hrefKey = href.removeFragment().toString()
        if (cachedHref != hrefKey) {
            preload(href)
            return emptyList()
        }

        val normList = normalizedSentences
        val rawList = sentences
        if (normList.isEmpty()) return emptyList()
        val target = normalize(currentText)
        if (target.isEmpty()) return emptyList()

        // First search forward from last matched position for O(1) monotonic lookup.
        var found = -1
        val startIdx = (lastIndex + 1).coerceIn(0, normList.lastIndex)
        for (i in startIdx until minOf(normList.size, startIdx + 24)) {
            if (normList[i] == target) {
                found = i
                break
            }
        }
        if (found < 0) {
            found = normList.indexOfFirst { it == target }
        }
        if (found < 0) return emptyList()
        lastIndex = found
        return (1..count).mapNotNull { offset -> rawList.getOrNull(found + offset) }
    }
}

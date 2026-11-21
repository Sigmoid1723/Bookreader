package com.sigmoid1723.bookreader

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.app.TaskStackBuilder
import androidx.core.content.ContextCompat
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import org.readium.navigator.media.tts.AndroidTtsNavigator
import org.readium.navigator.media.tts.AndroidTtsNavigatorFactory
import org.readium.navigator.media.tts.TtsNavigator
import org.readium.navigator.media.tts.android.AndroidTtsPreferences
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.getOrElse

internal enum class SpeechCommand { START, PAUSE, PLAY, STOP, SPEED }
internal enum class SpeechStatus { IDLE, LOADING, PLAYING, PAUSED, ERROR }
internal data class SpeechState(
    val bookId: String? = null,
    val status: SpeechStatus = SpeechStatus.IDLE,
    val message: String? = null,
)

@OptIn(ExperimentalReadiumApi::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class ReadAloudService : MediaSessionService(), TtsNavigator.Listener {
    companion object {
        private val mutableState = MutableStateFlow(SpeechState())
        internal val state = mutableState.asStateFlow()
        internal fun settings(context: Context) = context.getSharedPreferences("read_aloud", Context.MODE_PRIVATE)

        internal fun send(context: Context, bookId: String, command: SpeechCommand, locator: Locator? = null) {
            val intent = Intent(context, ReadAloudService::class.java).setAction(command.name)
                .putExtra(ReaderActivity.BOOK_ID, bookId)
                .putExtra("locator", locator?.toJSON()?.toString())
            if (command == SpeechCommand.START) ContextCompat.startForegroundService(context, intent)
            else context.startService(intent)
        }
    }

    private val scope = MainScope()
    private var playbackJob: Job? = null
    private var currentRequest = 0
    private var session: MediaSession? = null
    private var navigator: AndroidTtsNavigator? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val command = SpeechCommand.entries.find { it.name == intent?.action }
            ?: return super.onStartCommand(intent, flags, startId)
        val id = intent?.getStringExtra(ReaderActivity.BOOK_ID) ?: return START_NOT_STICKY
        if (command == SpeechCommand.START) {
            val previous = playbackJob
            currentRequest = startId
            previous?.cancel()
            showLoadingNotification()
            mutableState.value = SpeechState(id, SpeechStatus.LOADING)
            playbackJob = scope.launch {
                previous?.join()
                read(id, intent.getStringExtra("locator"), startId)
            }
        } else if (id == state.value.bookId && playbackJob?.isActive == true) {
            when (command) {
                SpeechCommand.PAUSE -> session?.player?.pause()
                SpeechCommand.PLAY -> session?.player?.play()
                SpeechCommand.SPEED -> navigator?.submitPreferences(speechPreferences())
                SpeechCommand.STOP -> onStopRequested()
                else -> Unit
            }
        } else if (playbackJob?.isActive != true) {
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private suspend fun read(id: String, start: String?, startId: Int) {
        var opened: Publication? = null
        var speech: AndroidTtsNavigator? = null
        var media: MediaSession? = null
        val prefs = settings(this)
        try {
            val library = (application as BookreaderApp).library
            val book = library.books.find(id) ?: throw IOException("This book is unavailable.")
            withContext(Dispatchers.IO) {
                val file = library.file(book)
                opened = if (book.format == "PDF") PdfSpeech.open(this@ReadAloudService, file, book) else library.open(file)
            }
            val factory = AndroidTtsNavigatorFactory(application, requireNotNull(opened))
                ?: throw IOException("This book has no readable text.")
            val initial = start ?: prefs.getString(id, null)
            val player = factory.createNavigator(this, initial?.let { Locator.fromJSON(JSONObject(it)) }, speechPreferences())
                .getOrElse { error ->
                    val message = when {
                        error !is org.readium.navigator.media.tts.TtsNavigatorFactory.Error.UnsupportedPublication ->
                            "Check that an Android speech engine and voice are installed."
                        book.format == "PDF" ->
                            "No readable text from this page onward. Scanned pages need a text layer for read-aloud."
                        else -> "No readable text at this position."
                    }
                    throw IOException(message)
                }
            speech = player
            currentCoroutineContext().ensureActive()
            val target = Intent(this, ReaderActivity::class.java).putExtra(ReaderActivity.BOOK_ID, id)
            val activity = TaskStackBuilder.create(this).addNextIntentWithParentStack(target)
                .getPendingIntent(0, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val controls = CallAwarePlayer(player.asMedia3Player())
            media = MediaSession.Builder(this, controls)
                .setSessionActivity(requireNotNull(activity)).build()
            session = media
            navigator = player
            addSession(media)
            coroutineScope {
                val calls = launch(start = CoroutineStart.UNDISPATCHED) {
                    controls.monitorAudioMode(this@ReadAloudService)
                }
                val positions = launch {
                    player.location.map { it.utteranceLocator }.distinctUntilChanged().collect {
                        prefs.edit().putString(id, it.toJSON().toString()).apply()
                    }
                }
                controls.play()
                val terminal = player.playback.first { playback ->
                    when (playback.state) {
                        is TtsNavigator.State.Failure, TtsNavigator.State.Ended -> true
                        else -> {
                            mutableState.value = SpeechState(id,
                                if (playback.playWhenReady) SpeechStatus.PLAYING else SpeechStatus.PAUSED)
                            false
                        }
                    }
                }
                calls.cancelAndJoin()
                positions.cancelAndJoin()
                val failure = terminal.state as? TtsNavigator.State.Failure
                if (failure != null) {
                    val reason = failure.error.cause?.message ?: failure.error.message
                    throw IOException("Read-aloud stopped. $reason")
                }
                prefs.edit().remove(id).apply()
                mutableState.value = SpeechState()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            mutableState.value = SpeechState(id, SpeechStatus.ERROR, (e as? IOException)?.message ?: "Could not start read-aloud.")
        } finally {
            media?.let { removeSession(it); it.release() }
            if (session === media) session = null
            if (navigator === speech) navigator = null
            speech?.close()
            withContext(NonCancellable + Dispatchers.IO) { opened?.close() }
            // A newer start may already own the foreground notification.
            if (currentRequest == startId) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }


    private fun speechPreferences() = AndroidTtsPreferences(speed = settings(this).getFloat("speed", 1f).toDouble())

    private fun showLoadingNotification() {
        val channel = DefaultMediaNotificationProvider.DEFAULT_CHANNEL_ID
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel, "Read aloud", NotificationManager.IMPORTANCE_LOW))
        val notification = NotificationCompat.Builder(this, channel)
            .setSmallIcon(android.R.drawable.ic_media_play).setContentTitle("Opening read-aloud…").setOnlyAlertOnce(true).build()
        ServiceCompat.startForeground(this, DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID,
            notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onStopRequested() {
        mutableState.value = SpeechState()
        playbackJob?.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        if (state.value.status != SpeechStatus.ERROR) mutableState.value = SpeechState()
        super.onDestroy()
    }
}

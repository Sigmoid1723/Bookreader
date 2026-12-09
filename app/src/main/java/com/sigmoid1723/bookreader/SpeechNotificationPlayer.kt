package com.sigmoid1723.bookreader

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.FlagSet
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import kotlin.math.abs
import kotlin.math.roundToLong
import org.readium.navigator.media.tts.AndroidTtsNavigator
import org.readium.r2.shared.ExperimentalReadiumApi

/** Exposes sentence navigation, listening metadata, and estimated book progress through the media session. */
@OptIn(ExperimentalReadiumApi::class)
@androidx.annotation.OptIn(UnstableApi::class)
internal class SpeechNotificationPlayer(
    player: Player,
    private val speech: AndroidTtsNavigator,
    private val onSkipSentence: () -> Unit = {},
) : ForwardingPlayer(player) {
    private val listeners = LinkedHashSet<Player.Listener>()
    private val metadataChanged = Player.Events(FlagSet.Builder().add(Player.EVENT_MEDIA_METADATA_CHANGED).build())
    private val timelineChanged = Player.Events(FlagSet.Builder().add(Player.EVENT_TIMELINE_CHANGED).build())
    private val positionChanged = Player.Events(FlagSet.Builder().add(Player.EVENT_POSITION_DISCONTINUITY).build())
    private val playbackParametersChanged = Player.Events(FlagSet.Builder().add(Player.EVENT_PLAYBACK_PARAMETERS_CHANGED).build())
    private var listeningDetails: String? = null
    private var cover: ByteArray? = null
    private var bookDurationMs: Long? = null
    private var anchorPositionMs: Long? = null
    private var anchorRealtimeMs: Long? = null
    private var activePlaybackParameters: PlaybackParameters = player.playbackParameters
    private var trackedSpeed: Float = activePlaybackParameters.speed

    private val progressSync = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val current = interpolatedPositionMs() ?: return
            anchorPositionMs = current
            anchorRealtimeMs = if (isPlaying) SystemClock.elapsedRealtime() else null
            trackedSpeed = activePlaybackParameters.speed
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            syncPlaybackParameters(playbackParameters)
        }
    }

    init {
        super.addListener(progressSync)
    }

    fun skipSentence(forward: Boolean) {
        onSkipSentence()
        if (forward) speech.skipToNextUtterance() else speech.skipToPreviousUtterance()
    }

    override fun getPlaybackParameters(): PlaybackParameters = activePlaybackParameters

    override fun setPlaybackSpeed(speed: Float) {
        setPlaybackParameters(activePlaybackParameters.withSpeed(speed))
    }

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        val previous = activePlaybackParameters
        super.setPlaybackParameters(playbackParameters)
        if (playbackParameters == previous) return
        syncPlaybackParameters(playbackParameters)
        // Readium 3.1.2's TtsSessionAdapter omits launchIn() on playbackParametersState,
        // so MediaSession listeners would otherwise miss live speed changes.
        notifyPlaybackParametersChanged(playbackParameters)
    }

    override fun addListener(listener: Player.Listener) {
        if (listeners.add(listener)) super.addListener(listener)
    }

    override fun removeListener(listener: Player.Listener) {
        if (listeners.remove(listener)) super.removeListener(listener)
    }

    fun updateProgress(details: String?, positionMs: Long?, durationMs: Long?) {
        val oldDuration = bookDurationMs
        val oldPosition = currentPosition
        val validDuration = durationMs?.takeIf { it > 0L }
        val durationChanged = validDuration != oldDuration
        val detailsChanged = details != null && details != listeningDetails
        if (details != null) listeningDetails = details
        bookDurationMs = validDuration

        val clampedPosition = if (validDuration != null && positionMs != null) {
            positionMs.coerceIn(0L, validDuration)
        } else null
        val positionJumped = if (clampedPosition != null) {
            oldDuration == null || abs(clampedPosition - oldPosition) >= POSITION_SYNC_THRESHOLD_MS
        } else {
            oldDuration != null
        }

        if (clampedPosition != null) {
            anchorPositionMs = clampedPosition
            anchorRealtimeMs = if (isPlaying) SystemClock.elapsedRealtime() else null
            trackedSpeed = activePlaybackParameters.speed
        } else if (validDuration == null) {
            anchorPositionMs = null
            anchorRealtimeMs = null
        }

        if (durationChanged) notifyTimelineChanged()
        if (detailsChanged || durationChanged) notifyMetadataChanged()
        if (durationChanged || positionJumped) notifyPositionDiscontinuity(oldPosition, currentPosition)
    }

    fun setCover(artwork: ByteArray) {
        cover = artwork
        notifyMetadataChanged()
    }

    override fun getDuration(): Long = bookDurationMs ?: super.getDuration()

    override fun getContentDuration(): Long = bookDurationMs ?: super.getContentDuration()

    override fun getCurrentPosition(): Long = interpolatedPositionMs() ?: super.getCurrentPosition()

    override fun getContentPosition(): Long = interpolatedPositionMs() ?: super.getContentPosition()

    override fun getBufferedPosition(): Long = interpolatedPositionMs() ?: super.getBufferedPosition()

    override fun getContentBufferedPosition(): Long = interpolatedPositionMs() ?: super.getContentBufferedPosition()

    override fun isCurrentMediaItemLive(): Boolean = if (bookDurationMs != null) false else super.isCurrentMediaItemLive()

    override fun getCurrentTimeline(): Timeline {
        val timeline = super.getCurrentTimeline()
        val duration = bookDurationMs ?: return timeline
        if (timeline.isEmpty) return timeline
        return BookDurationTimeline(timeline, Util.msToUs(duration))
    }

    override fun getMediaMetadata(): MediaMetadata {
        val current = super.getMediaMetadata()
        if (listeningDetails == null && cover == null && bookDurationMs == null) return current
        val metadata = current.buildUpon()
        listeningDetails?.let(metadata::setArtist)
        cover?.let { metadata.setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) }
        bookDurationMs?.let(metadata::setDurationMs)
        return metadata.build()
    }

    private fun interpolatedPositionMs(): Long? {
        val duration = bookDurationMs ?: return null
        val base = anchorPositionMs ?: return null
        val started = anchorRealtimeMs
        if (started == null || !isPlaying) return base.coerceIn(0L, duration)
        val elapsed = (SystemClock.elapsedRealtime() - started).coerceAtLeast(0L)
        val advanced = (elapsed * trackedSpeed.coerceAtLeast(0f).toDouble()).roundToLong()
        return (base + advanced).coerceIn(0L, duration)
    }

    private fun positionInfo(positionMs: Long): Player.PositionInfo = Player.PositionInfo(
        null,
        currentMediaItemIndex,
        currentMediaItem,
        null,
        currentPeriodIndex,
        positionMs,
        positionMs,
        C.INDEX_UNSET,
        C.INDEX_UNSET,
    )

    private fun notifyMetadataChanged() {
        val metadata = mediaMetadata
        for (listener in listeners.toList()) {
            listener.onMediaMetadataChanged(metadata)
            listener.onEvents(this, metadataChanged)
        }
    }

    private fun notifyTimelineChanged() {
        val timeline = currentTimeline
        for (listener in listeners.toList()) {
            listener.onTimelineChanged(timeline, Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE)
            listener.onEvents(this, timelineChanged)
        }
    }

    private fun syncPlaybackParameters(playbackParameters: PlaybackParameters) {
        val current = interpolatedPositionMs()
        if (current != null) {
            anchorPositionMs = current
            anchorRealtimeMs = if (isPlaying) SystemClock.elapsedRealtime() else null
        }
        activePlaybackParameters = playbackParameters
        trackedSpeed = playbackParameters.speed
    }

    private fun notifyPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
        for (listener in listeners.toList()) {
            listener.onPlaybackParametersChanged(playbackParameters)
            listener.onEvents(this, playbackParametersChanged)
        }
    }

    private fun notifyPositionDiscontinuity(oldPositionMs: Long, newPositionMs: Long) {
        val oldInfo = positionInfo(oldPositionMs)
        val newInfo = positionInfo(newPositionMs)
        for (listener in listeners.toList()) {
            listener.onPositionDiscontinuity(oldInfo, newInfo, Player.DISCONTINUITY_REASON_INTERNAL)
            listener.onEvents(this, positionChanged)
        }
    }

    private class BookDurationTimeline(
        private val source: Timeline,
        private val durationUs: Long,
    ) : Timeline() {
        override fun getWindowCount(): Int = source.windowCount

        override fun getWindow(windowIndex: Int, window: Window, defaultPositionProjectionUs: Long): Window {
            source.getWindow(windowIndex, window, defaultPositionProjectionUs)
            window.durationUs = durationUs
            window.isDynamic = false
            return window
        }

        override fun getPeriodCount(): Int = source.periodCount

        override fun getPeriod(periodIndex: Int, period: Period, setIds: Boolean): Period {
            source.getPeriod(periodIndex, period, setIds)
            if (source.periodCount == source.windowCount) period.durationUs = durationUs
            return period
        }

        override fun getIndexOfPeriod(uid: Any): Int = source.getIndexOfPeriod(uid)

        override fun getUidOfPeriod(periodIndex: Int): Any = source.getUidOfPeriod(periodIndex)

        override fun getNextWindowIndex(windowIndex: Int, repeatMode: Int, shuffleModeEnabled: Boolean): Int =
            source.getNextWindowIndex(windowIndex, repeatMode, shuffleModeEnabled)

        override fun getPreviousWindowIndex(windowIndex: Int, repeatMode: Int, shuffleModeEnabled: Boolean): Int =
            source.getPreviousWindowIndex(windowIndex, repeatMode, shuffleModeEnabled)

        override fun getFirstWindowIndex(shuffleModeEnabled: Boolean): Int =
            source.getFirstWindowIndex(shuffleModeEnabled)

        override fun getLastWindowIndex(shuffleModeEnabled: Boolean): Int =
            source.getLastWindowIndex(shuffleModeEnabled)
    }

    private companion object {
        const val POSITION_SYNC_THRESHOLD_MS = 1_500L
    }
}

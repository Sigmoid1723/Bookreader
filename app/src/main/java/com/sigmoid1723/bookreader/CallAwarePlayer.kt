package com.sigmoid1723.bookreader

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@androidx.annotation.OptIn(UnstableApi::class)
internal class CallAwarePlayer(
    player: Player,
    private val smartResumeEnabled: () -> Boolean = { false },
    private val longPauseThresholdMs: () -> Long = { DEFAULT_LONG_PAUSE_MS },
    private val onBeforePlay: () -> Unit = {},
    private val onSmartRewind: () -> Unit = {},
    private val onPaused: (byCall: Boolean) -> Unit = {},
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) : ForwardingPlayer(player) {
    private var inCall = false
    private var resumeAfterCall = false
    private var hasPlayed = false
    private var pausedAtMs: Long? = null
    private var pausedByCall = false
    private var handlingPlaybackChange = false

    private val externalPlaybackObserver = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (handlingPlaybackChange) return
            if (!playWhenReady) {
                if (hasPlayed && pausedAtMs == null && !inCall) {
                    pausedAtMs = clock()
                    onPaused(false)
                }
            } else {
                val shouldRewind = smartResumeEnabled() &&
                    (pausedByCall || (pausedAtMs?.let { clock() - it >= longPauseThresholdMs() } == true))
                pausedAtMs = null
                pausedByCall = false
                hasPlayed = true
                if (shouldRewind) onSmartRewind()
            }
        }
    }

    init {
        super.addListener(externalPlaybackObserver)
    }

    override fun play() {
        if (inCall) resumeAfterCall = true else resumePlayback()
    }

    override fun pause() {
        val wasPlaying = playWhenReady
        resumeAfterCall = false
        if (hasPlayed && pausedAtMs == null) pausedAtMs = clock()
        handlingPlaybackChange = true
        try {
            super.pause()
        } finally {
            handlingPlaybackChange = false
        }
        if (wasPlaying) onPaused(false)
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (playWhenReady) play() else pause()
    }

    override fun stop() {
        resumeAfterCall = false
        pausedByCall = false
        pausedAtMs = null
        handlingPlaybackChange = true
        try {
            super.stop()
        } finally {
            handlingPlaybackChange = false
        }
    }

    fun clearPendingSmartResume() {
        pausedAtMs = null
        pausedByCall = false
    }

    fun seedPauseElapsed(elapsedMs: Long) {
        hasPlayed = true
        pausedAtMs = clock() - elapsedMs.coerceAtLeast(0L)
    }

    private fun resumePlayback() {
        onBeforePlay()
        val shouldRewind = !playWhenReady && smartResumeEnabled() &&
            (pausedByCall || (pausedAtMs?.let { clock() - it >= longPauseThresholdMs() } == true))
        pausedAtMs = null
        pausedByCall = false
        hasPlayed = true
        if (shouldRewind) onSmartRewind()
        handlingPlaybackChange = true
        try {
            super.play()
        } finally {
            handlingPlaybackChange = false
        }
    }

    fun audioModeChanged(mode: Int) {
        val active = when (mode) {
            AudioManager.MODE_RINGTONE, AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION,
            AudioManager.MODE_CALL_SCREENING, AudioManager.MODE_CALL_REDIRECT,
            AudioManager.MODE_COMMUNICATION_REDIRECT -> true
            AudioManager.MODE_NORMAL -> false
            else -> return
        }
        if (active == inCall) return
        inCall = active
        if (active) {
            val wasPlaying = playWhenReady
            resumeAfterCall = wasPlaying
            if (wasPlaying) {
                pausedByCall = true
                pausedAtMs = clock()
            }
            handlingPlaybackChange = true
            try {
                super.pause()
            } finally {
                handlingPlaybackChange = false
            }
            if (wasPlaying) onPaused(true)
        } else if (resumeAfterCall) {
            resumeAfterCall = false
            resumePlayback()
        }
    }

    suspend fun monitorAudioMode(context: Context) {
        val audio = context.getSystemService(AudioManager::class.java)
        if (Build.VERSION.SDK_INT >= 31) {
            listenForModeChanges(context, audio)
        } else {
            // Before Android 12 there is no audio-mode listener.
            while (true) {
                audioModeChanged(audio.mode)
                delay(400)
            }
        }
    }

    @RequiresApi(31)
    private suspend fun listenForModeChanges(context: Context, audio: AudioManager) {
        val owner = currentCoroutineContext()
        val listener = AudioManager.OnModeChangedListener { if (owner.isActive) audioModeChanged(it) }
        audio.addOnModeChangedListener(ContextCompat.getMainExecutor(context), listener)
        try {
            audioModeChanged(audio.mode)
            awaitCancellation()
        } finally {
            audio.removeOnModeChangedListener(listener)
        }
    }

    companion object {
        const val DEFAULT_LONG_PAUSE_MS = 30_000L
    }
}

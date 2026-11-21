package com.sigmoid1723.bookreader

import android.content.Context
import android.media.AudioManager
import android.os.Build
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
internal class CallAwarePlayer(player: Player) : ForwardingPlayer(player) {
    private var inCall = false
    private var resumeAfterCall = false

    override fun play() {
        if (inCall) resumeAfterCall = true else super.play()
    }

    override fun pause() {
        resumeAfterCall = false
        super.pause()
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (playWhenReady) play() else pause()
    }

    override fun stop() {
        resumeAfterCall = false
        super.stop()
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
            resumeAfterCall = playWhenReady
            super.pause()
        } else if (resumeAfterCall) {
            resumeAfterCall = false
            super.play()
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
}

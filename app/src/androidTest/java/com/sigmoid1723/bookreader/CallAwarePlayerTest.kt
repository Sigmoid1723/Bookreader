package com.sigmoid1723.bookreader

import android.media.AudioManager
import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class CallAwarePlayerTest {
    private class RecordingPlayer : SimpleBasePlayer(Looper.getMainLooper()) {
        private var playback = State.Builder().setAvailableCommands(
            Player.Commands.Builder().add(Player.COMMAND_PLAY_PAUSE).add(Player.COMMAND_STOP).build()
        ).build()

        override fun getState() = playback

        override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
            playback = playback.buildUpon()
                .setPlayWhenReady(playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST).build()
            return Futures.immediateVoidFuture()
        }

        override fun handleStop() = handleSetPlayWhenReady(false)
    }

    @Test fun incomingCallHoldsPlaybackThroughAnswerAndResumesOnHangup() = runBlocking(Dispatchers.Main) {
        val player = CallAwarePlayer(RecordingPlayer())
        player.play()
        assertTrue(player.playWhenReady)
        player.audioModeChanged(AudioManager.MODE_RINGTONE)
        assertFalse(player.playWhenReady)
        player.audioModeChanged(AudioManager.MODE_IN_CALL)
        assertFalse(player.playWhenReady)
        player.audioModeChanged(AudioManager.MODE_NORMAL)
        assertTrue(player.playWhenReady)
    }

    @Test fun callDoesNotOverrideAnExplicitPauseOrStop() = runBlocking(Dispatchers.Main) {
        val player = CallAwarePlayer(RecordingPlayer())
        player.audioModeChanged(AudioManager.MODE_RINGTONE)
        player.audioModeChanged(AudioManager.MODE_NORMAL)
        assertFalse(player.playWhenReady)

        player.play()
        player.audioModeChanged(AudioManager.MODE_RINGTONE)
        player.playWhenReady = false
        player.audioModeChanged(AudioManager.MODE_NORMAL)
        assertFalse(player.playWhenReady)

        player.audioModeChanged(AudioManager.MODE_IN_COMMUNICATION)
        player.playWhenReady = true
        assertFalse(player.playWhenReady)
        player.stop()
        player.audioModeChanged(AudioManager.MODE_NORMAL)
        assertFalse(player.playWhenReady)
    }

    @Test fun playDuringAnExistingCallWaitsForNormalAudioMode() = runBlocking(Dispatchers.Main) {
        val player = CallAwarePlayer(RecordingPlayer())
        player.audioModeChanged(AudioManager.MODE_IN_CALL)
        player.play()
        assertFalse(player.playWhenReady)
        player.audioModeChanged(AudioManager.MODE_NORMAL)
        assertTrue(player.playWhenReady)
    }
}

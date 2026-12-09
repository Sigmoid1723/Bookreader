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
import org.junit.Assert.assertEquals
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

    @Test fun smartResumeRewindsOnceAfterCallOnlyWhenEnabled() = runBlocking(Dispatchers.Main) {
        var enabled = false
        var rewinds = 0
        val events = mutableListOf<String>()
        val player = CallAwarePlayer(
            player = RecordingPlayer(),
            smartResumeEnabled = { enabled },
            onBeforePlay = { events += "beforePlay" },
            onSmartRewind = {
                rewinds++
                events += "rewind"
            },
            onPaused = { byCall -> events += if (byCall) "pausedByCall" else "paused" },
        )
        player.play()
        player.audioModeChanged(AudioManager.MODE_RINGTONE)
        player.audioModeChanged(AudioManager.MODE_NORMAL)
        assertTrue(player.playWhenReady)
        assertEquals(0, rewinds)

        enabled = true
        events.clear()
        player.audioModeChanged(AudioManager.MODE_IN_CALL)
        assertFalse(player.playWhenReady)
        player.audioModeChanged(AudioManager.MODE_NORMAL)
        assertTrue(player.playWhenReady)
        assertEquals(1, rewinds)
        assertEquals(listOf("pausedByCall", "beforePlay", "rewind"), events)

        player.pause()
        player.play()
        assertEquals(1, rewinds)
    }

    @Test fun smartResumeRewindsAfterLongPauseAndSkipsShortPause() = runBlocking(Dispatchers.Main) {
        var now = 1_000L
        var rewinds = 0
        var pausedEvents = 0
        val player = CallAwarePlayer(
            player = RecordingPlayer(),
            smartResumeEnabled = { true },
            longPauseThresholdMs = { 30_000L },
            onSmartRewind = { rewinds++ },
            onPaused = { byCall -> if (!byCall) pausedEvents++ },
            clock = { now },
        )
        player.play()
        assertEquals(0, rewinds)

        now = 5_000L
        player.pause()
        assertEquals(1, pausedEvents)
        now = 34_999L
        player.play()
        assertEquals(0, rewinds)

        now = 40_000L
        player.pause()
        assertEquals(2, pausedEvents)
        now = 70_000L
        player.play()
        assertEquals(1, rewinds)
    }

    @Test fun smartResumeHandlesExternalPauseAndSeededColdStart() = runBlocking(Dispatchers.Main) {
        var now = 10_000L
        var rewinds = 0
        var externalPauses = 0
        val inner = RecordingPlayer()
        val player = CallAwarePlayer(
            player = inner,
            smartResumeEnabled = { true },
            longPauseThresholdMs = { 30_000L },
            onSmartRewind = { rewinds++ },
            onPaused = { byCall -> if (!byCall) externalPauses++ },
            clock = { now },
        )
        player.play()
        inner.playWhenReady = false
        assertEquals(1, externalPauses)
        now += 31_000L
        player.play()
        assertEquals(1, rewinds)

        var coldRewinds = 0
        val coldLong = CallAwarePlayer(
            player = RecordingPlayer(),
            smartResumeEnabled = { true },
            longPauseThresholdMs = { 30_000L },
            onSmartRewind = { coldRewinds++ },
            clock = { now },
        )
        coldLong.seedPauseElapsed(35_000L)
        coldLong.play()
        assertEquals(1, coldRewinds)

        var coldShortRewinds = 0
        val coldShort = CallAwarePlayer(
            player = RecordingPlayer(),
            smartResumeEnabled = { true },
            longPauseThresholdMs = { 30_000L },
            onSmartRewind = { coldShortRewinds++ },
            clock = { now },
        )
        coldShort.seedPauseElapsed(10_000L)
        coldShort.play()
        assertEquals(0, coldShortRewinds)
    }

    @Test fun clearPendingSmartResumeSuppressesRewindOnNextPlay() = runBlocking(Dispatchers.Main) {
        var now = 1_000L
        var rewinds = 0
        val player = CallAwarePlayer(
            player = RecordingPlayer(),
            smartResumeEnabled = { true },
            longPauseThresholdMs = { 30_000L },
            onSmartRewind = { rewinds++ },
            clock = { now },
        )
        player.play()
        player.pause()
        now += 45_000L
        player.clearPendingSmartResume()
        player.play()
        assertEquals(0, rewinds)
    }
}

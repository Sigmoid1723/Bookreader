package com.sigmoid1723.bookreader

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/** Keeps connected media controls pointed at the selected book while its speech engine opens. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class OpeningSpeechPlayer(id: String, title: String?, play: Boolean, private val stopSpeech: () -> Unit) :
    SimpleBasePlayer(Looper.getMainLooper()) {
    private val item = MediaItem.Builder().setMediaId(id)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build()).build()
    private var playback = State.Builder()
        .setAvailableCommands(Player.Commands.Builder().addAll(Player.COMMAND_PLAY_PAUSE, Player.COMMAND_STOP,
            Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_TIMELINE).build())
        .setPlaylist(listOf(MediaItemData.Builder(id).setMediaItem(item).build()))
        .setPlaybackState(Player.STATE_BUFFERING)
        .setPlayWhenReady(play, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        .build()

    override fun getState() = playback

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        playback = playback.buildUpon()
            .setPlayWhenReady(playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST).build()
        return Futures.immediateVoidFuture()
    }

    override fun handleStop(): ListenableFuture<*> {
        stopSpeech()
        return Futures.immediateVoidFuture()
    }
}

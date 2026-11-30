package com.sigmoid1723.bookreader

import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.FlagSet
import androidx.media3.common.util.UnstableApi
import org.readium.navigator.media.tts.AndroidTtsNavigator
import org.readium.r2.shared.ExperimentalReadiumApi

/** Exposes section navigation and listening metadata through the media session. */
@OptIn(ExperimentalReadiumApi::class)
@androidx.annotation.OptIn(UnstableApi::class)
internal class SpeechNotificationPlayer(player: Player, private val speech: AndroidTtsNavigator) : ForwardingPlayer(player) {
    private val sectionCommands = super.getAvailableCommands().buildUpon()
        .addAll(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM).build()
    private val listeners = LinkedHashSet<Player.Listener>()
    private val metadataChanged = Player.Events(FlagSet.Builder().add(Player.EVENT_MEDIA_METADATA_CHANGED).build())
    private var listeningDetails: String? = null
    private var cover: ByteArray? = null

    override fun getAvailableCommands(): Player.Commands = sectionCommands

    override fun isCommandAvailable(command: Int): Boolean = sectionCommands.contains(command)

    fun skipSentence(forward: Boolean) {
        if (forward) speech.skipToNextUtterance() else speech.skipToPreviousUtterance()
    }

    override fun addListener(listener: Player.Listener) {
        if (listeners.add(listener)) super.addListener(listener)
    }

    override fun removeListener(listener: Player.Listener) {
        if (listeners.remove(listener)) super.removeListener(listener)
    }

    fun updateListeningDetails(details: String) {
        if (details == listeningDetails) return
        listeningDetails = details
        notifyMetadataChanged()
    }

    fun setCover(artwork: ByteArray) {
        cover = artwork
        notifyMetadataChanged()
    }

    override fun getMediaMetadata(): MediaMetadata {
        val current = super.getMediaMetadata()
        if (listeningDetails == null && cover == null) return current
        val metadata = current.buildUpon()
        listeningDetails?.let(metadata::setArtist)
        cover?.let { metadata.setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) }
        return metadata.build()
    }

    private fun notifyMetadataChanged() {
        val metadata = mediaMetadata
        for (listener in listeners.toList()) {
            listener.onMediaMetadataChanged(metadata)
            listener.onEvents(this, metadataChanged)
        }
    }
}

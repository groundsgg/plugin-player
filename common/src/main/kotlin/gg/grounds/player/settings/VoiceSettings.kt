package gg.grounds.player.settings

import java.util.UUID
import net.kyori.adventure.audience.Audience

/**
 * A player's voice settings, stored by service-social: [partyVoice] puts them into their party's
 * voice group, [hints] shows the line above the hotbar when their voice changes.
 */
data class VoicePreferences(val partyVoice: Boolean, val hints: Boolean)

/** Where the player's voice is: no mod connected, or [group] (null for proximity voice). */
data class VoiceStatus(val connected: Boolean, val group: String?)

/**
 * The voice chat on this server, as /settings sees it. plugin-voice registers one; a server without
 * voice chat has none, and the menu says so.
 */
interface VoiceSettings {
    fun status(player: UUID): VoiceStatus

    /** Legacy hook keyed by player ID. It cannot bind an application to a connection. */
    fun preferencesChanged(player: UUID, preferences: VoicePreferences)
}

/** Voice providers implement this capability to apply successful saves to a live connection. */
interface ConnectionVoiceSettings : VoiceSettings {
    /**
     * Apply off the game thread. The provider must match [connection] to its current voice owner at
     * the preference and group mutations so a reconnect cannot redirect the update.
     */
    fun preferencesChanged(connection: Audience, preferences: VoicePreferences)

    override fun preferencesChanged(player: UUID, preferences: VoicePreferences) = Unit
}

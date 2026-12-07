package gg.grounds.player.settings

import com.google.gson.JsonObject

internal object SettingsSnapshotFixtures {
    fun player(locale: String? = "en", region: String? = null, sidebar: Boolean = true): String =
        JsonObject()
            .apply {
                addProperty("locale", locale)
                addProperty("region", region)
                addProperty("sidebar", sidebar)
            }
            .toString()

    fun social(
        voice: VoicePreferences = VoicePreferences(true, true),
        vararg flags: Pair<String, Boolean>,
    ): String =
        JsonObject()
            .apply {
                listOf(
                        "friendRequests",
                        "privateMessages",
                        "globalChat",
                        "mentionSounds",
                        "friendAlerts",
                        "partyInvites",
                        "matchSounds",
                    )
                    .forEach { addProperty(it, true) }
                flags.forEach { (key, value) -> addProperty(key, value) }
                add(
                    "voice",
                    JsonObject().apply {
                        addProperty("partyVoice", voice.partyVoice)
                        addProperty("hints", voice.hints)
                    },
                )
            }
            .toString()
}

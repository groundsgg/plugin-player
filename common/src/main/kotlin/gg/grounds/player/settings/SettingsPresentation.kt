package gg.grounds.player.settings

import gg.grounds.player.settings.PlayerSettingsClient.Flag
import net.kyori.adventure.key.Key

internal sealed interface SettingsCard {
    val title: SettingsMessage
    val hint: SettingsMessage

    data class Toggle(
        override val title: SettingsMessage,
        override val hint: SettingsMessage,
        val flag: Flag? = null,
        val action: Key? = null,
    ) : SettingsCard

    data class LanguageChoice(
        override val title: SettingsMessage = SettingsMessage.SETTINGS_LANGUAGE,
        override val hint: SettingsMessage = SettingsMessage.SETTINGS_LANGUAGE_HINT,
    ) : SettingsCard

    data class VoiceStatus(
        override val title: SettingsMessage = SettingsMessage.SETTINGS_VOICE,
        override val hint: SettingsMessage = SettingsMessage.SETTINGS_VOICE_HINT,
    ) : SettingsCard

    data class Preview(override val title: SettingsMessage, override val hint: SettingsMessage) :
        SettingsCard
}

/**
 * Pure, ordered descriptions of the settings pages; contains no persistence or network behavior.
 */
internal object SettingsPresentation {
    private val general = listOf(SettingsCard.LanguageChoice())
    private val social =
        listOf(
            SettingsCard.Toggle(
                SettingsMessage.SETTINGS_FRIEND_REQUESTS,
                SettingsMessage.SETTINGS_FRIEND_REQUESTS_HINT,
                Flag.FRIEND_REQUESTS,
            ),
            SettingsCard.Toggle(
                SettingsMessage.SETTINGS_PRIVATE_MESSAGES,
                SettingsMessage.SETTINGS_PRIVATE_MESSAGES_HINT,
                Flag.PRIVATE_MESSAGES,
            ),
            SettingsCard.Toggle(
                SettingsMessage.SETTINGS_PARTY_INVITES,
                SettingsMessage.SETTINGS_PARTY_INVITES_HINT,
                Flag.PARTY_INVITES,
                SettingsMenu.Alert.PARTY_INVITES.key,
            ),
        )
    private val chat =
        listOf(
            SettingsCard.Toggle(
                SettingsMessage.SETTINGS_GLOBAL_CHAT,
                SettingsMessage.SETTINGS_GLOBAL_CHAT_HINT,
                Flag.GLOBAL_CHAT,
            ),
            SettingsCard.Toggle(
                SettingsMessage.SETTINGS_PARTY_VOICE,
                SettingsMessage.SETTINGS_PARTY_VOICE_HINT,
                action = Key.key(ClickTokens.NAMESPACE, "menu/settings/party-voice"),
            ),
            SettingsCard.Toggle(
                SettingsMessage.SETTINGS_VOICE_HINTS,
                SettingsMessage.SETTINGS_VOICE_HINTS_HINT,
                action = Key.key(ClickTokens.NAMESPACE, "menu/settings/voice-hints"),
            ),
            SettingsCard.VoiceStatus(),
            SettingsCard.Toggle(
                SettingsMessage.SETTINGS_MENTION_SOUND,
                SettingsMessage.SETTINGS_MENTION_SOUND_HINT,
                Flag.MENTION_SOUNDS,
            ),
            SettingsCard.Preview(
                SettingsMessage.SETTINGS_CHAT_FILTER,
                SettingsMessage.SETTINGS_CHAT_FILTER_HINT,
            ),
        )
    private val alerts =
        listOf(
            SettingsCard.Toggle(
                SettingsMessage.SETTINGS_FRIEND_ALERTS,
                SettingsMessage.SETTINGS_FRIEND_ALERTS_HINT,
                Flag.FRIEND_ALERTS,
            ),
            SettingsCard.Toggle(
                SettingsMessage.SETTINGS_MATCH_SOUND,
                SettingsMessage.SETTINGS_MATCH_SOUND_HINT,
                Flag.MATCH_SOUND,
            ),
        )
    private val gameplay =
        listOf(
            SettingsCard.Toggle(
                SettingsMessage.SETTINGS_SIDEBAR,
                SettingsMessage.SETTINGS_SIDEBAR_HINT,
                Flag.SIDEBAR,
            ),
            SettingsCard.Preview(
                SettingsMessage.SETTINGS_PARTICLES,
                SettingsMessage.SETTINGS_PARTICLES_HINT,
            ),
            SettingsCard.Preview(
                SettingsMessage.SETTINGS_AUTO_REQUEUE,
                SettingsMessage.SETTINGS_AUTO_REQUEUE_HINT,
            ),
        )
    private val region =
        listOf(
            SettingsCard.Toggle(
                SettingsMessage.SETTINGS_REGION,
                SettingsMessage.SETTINGS_REGION_HINT,
                action = RegionTab.AUTOMATIC,
            )
        )

    fun cards(tab: SettingsMenu.Tab): List<SettingsCard> =
        when (tab) {
            SettingsMenu.Tab.GENERAL -> general
            SettingsMenu.Tab.REGION -> region
            SettingsMenu.Tab.SOCIAL -> social
            SettingsMenu.Tab.CHAT -> chat
            SettingsMenu.Tab.ALERTS -> alerts
            SettingsMenu.Tab.GAMEPLAY -> gameplay
        }

    fun compactHint(card: SettingsCard): SettingsMessage =
        when (card) {
            is SettingsCard.VoiceStatus -> SettingsMessage.SETTINGS_VOICE_COMPACT_HINT
            is SettingsCard.Preview -> SettingsMessage.SETTINGS_PREVIEW_COMPACT_HINT
            else -> card.hint
        }

    data class DisplayValue(val value: String, val tooltip: String?)

    fun voiceStatus(group: String?): DisplayValue {
        if (group == null) return DisplayValue("", null)
        return displayValue(group, VALUE_COLUMN_WIDTH)
    }

    fun regionValue(code: String?): String = regionDisplay(code).value

    fun regionDisplay(code: String?): DisplayValue {
        val raw = code?.uppercase() ?: return DisplayValue("", null)
        return displayValue(raw, VALUE_COLUMN_WIDTH, code)
    }

    fun displayValue(
        raw: String,
        maxWidth: Int = VALUE_COLUMN_WIDTH,
        tooltipValue: String = raw,
    ): DisplayValue {
        val points =
            raw.codePoints()
                .map { if (it == 0x00a0) ' '.code else it }
                .filter(MenuFonts::hasGlyph)
                .toArray()
        val filtered = String(points, 0, points.size)
        val result = StringBuilder()
        var width = 0
        for (codePoint in filtered.codePoints().toArray()) {
            val glyph = String(Character.toChars(codePoint))
            val advance = MenuFonts.textWidth(glyph)
            if (width + advance > maxWidth) break
            result.append(glyph)
            width += advance
        }
        val value = result.toString()
        return DisplayValue(value, tooltipValue.takeIf { value != tooltipValue })
    }

    private const val VALUE_COLUMN_WIDTH = 79
}

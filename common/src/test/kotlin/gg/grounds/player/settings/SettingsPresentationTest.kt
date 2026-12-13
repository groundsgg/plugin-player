package gg.grounds.player.settings

import gg.grounds.player.settings.PlayerSettingsClient.Flag
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SettingsPresentationTest {
    @Test
    fun `all pages have their specified fixed card order`() {
        assertEquals(
            listOf(SettingsMessage.SETTINGS_LANGUAGE),
            SettingsPresentation.cards(SettingsMenu.Tab.GENERAL).map { it.title },
        )
        assertEquals(
            listOf(
                SettingsMessage.SETTINGS_FRIEND_REQUESTS,
                SettingsMessage.SETTINGS_PRIVATE_MESSAGES,
                SettingsMessage.SETTINGS_PARTY_INVITES,
            ),
            SettingsPresentation.cards(SettingsMenu.Tab.SOCIAL).map { it.title },
        )
        assertEquals(
            listOf(Flag.FRIEND_REQUESTS, Flag.PRIVATE_MESSAGES, Flag.PARTY_INVITES),
            SettingsPresentation.cards(SettingsMenu.Tab.SOCIAL).map {
                (it as SettingsCard.Toggle).flag
            },
        )
        assertEquals(
            listOf(
                SettingsMessage.SETTINGS_GLOBAL_CHAT,
                SettingsMessage.SETTINGS_PARTY_VOICE,
                SettingsMessage.SETTINGS_VOICE_HINTS,
                SettingsMessage.SETTINGS_VOICE,
                SettingsMessage.SETTINGS_MENTION_SOUND,
                SettingsMessage.SETTINGS_CHAT_FILTER,
            ),
            SettingsPresentation.cards(SettingsMenu.Tab.CHAT).map { it.title },
        )
        assertIs<SettingsCard.VoiceStatus>(SettingsPresentation.cards(SettingsMenu.Tab.CHAT)[3])
        assertEquals(
            listOf(SettingsMessage.SETTINGS_FRIEND_ALERTS, SettingsMessage.SETTINGS_MATCH_SOUND),
            SettingsPresentation.cards(SettingsMenu.Tab.ALERTS).map { it.title },
        )
        assertTrue(
            SettingsPresentation.cards(SettingsMenu.Tab.ALERTS).none {
                it is SettingsCard.Toggle && it.flag == Flag.PARTY_INVITES
            }
        )
        assertEquals(
            listOf(
                SettingsMessage.SETTINGS_SIDEBAR,
                SettingsMessage.SETTINGS_PARTICLES,
                SettingsMessage.SETTINGS_AUTO_REQUEUE,
            ),
            SettingsPresentation.cards(SettingsMenu.Tab.GAMEPLAY).map { it.title },
        )
        assertEquals(
            listOf(SettingsMessage.SETTINGS_REGION),
            SettingsPresentation.cards(SettingsMenu.Tab.REGION).map { it.title },
        )
        assertIs<SettingsCard.Toggle>(SettingsPresentation.cards(SettingsMenu.Tab.REGION).single())
    }

    @Test
    fun `card bounds are shared across page types and long foreign values are safe`() {
        val metrics = SettingsLayout.measure(emptyMap())
        val bounds = (0 until 6).map { SettingsLayout.cardBounds(it, metrics).height }.distinct()
        assertEquals(listOf(metrics.cardHeight), bounds)
        val status = SettingsPresentation.voiceStatus("超長い foreign voice group name".repeat(10))
        assertTrue(status.value.codePoints().allMatch { it in MenuFonts.LABEL_RANGE })
        assertEquals("超長い foreign voice group name".repeat(10), status.tooltip)
        assertEquals("UNKNOWN", SettingsPresentation.regionValue("unknown"))
        val region = SettingsPresentation.regionDisplay("長い未知の地域".repeat(10))
        assertTrue(region.value.codePoints().allMatch { it in MenuFonts.LABEL_RANGE })
        assertEquals("長い未知の地域".repeat(10), region.tooltip)
    }

    @Test
    fun `all four language bundles share one measured card height`() {
        val base = "/gg/grounds/player/settings/messages"
        val localized =
            listOf("", "_de", "_fr", "_es").associate { suffix ->
                val properties =
                    Properties().apply {
                        SettingsPresentationTest::class
                            .java
                            .getResourceAsStream("$base$suffix.properties")!!
                            .bufferedReader(Charsets.UTF_8)
                            .use(::load)
                    }
                suffix.ifEmpty { "en" } to
                    { key: SettingsMessage ->
                        properties.getProperty(key.id, key.id)
                    }
            }
        val metrics = SettingsLayout.measure(localized)
        assertEquals(54, metrics.cardHeight)
        assertEquals(0, metrics.cardHeight % 9)
        assertEquals(
            metrics.cardHeight,
            (0 until 6).map { SettingsLayout.cardBounds(it, metrics).height }.distinct().single(),
        )
        val columns = SettingsLayout.columns(0, metrics)
        assertEquals(238, columns.text.width)
        assertEquals(96, columns.value.width)
    }
}

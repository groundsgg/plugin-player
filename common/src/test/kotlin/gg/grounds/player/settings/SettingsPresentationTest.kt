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
        assertEquals(1, SettingsPresentation.cards(SettingsMenu.Tab.GENERAL).size)
        assertEquals(
            listOf(Flag.FRIEND_REQUESTS, Flag.PRIVATE_MESSAGES, Flag.PARTY_INVITES),
            SettingsPresentation.cards(SettingsMenu.Tab.SOCIAL).map {
                (it as SettingsCard.Toggle).flag
            },
        )
        assertEquals(6, SettingsPresentation.cards(SettingsMenu.Tab.CHAT).size)
        assertIs<SettingsCard.VoiceStatus>(SettingsPresentation.cards(SettingsMenu.Tab.CHAT)[3])
        assertEquals(2, SettingsPresentation.cards(SettingsMenu.Tab.ALERTS).size)
        assertTrue(
            SettingsPresentation.cards(SettingsMenu.Tab.ALERTS).none {
                it is SettingsCard.Toggle && it.flag == Flag.PARTY_INVITES
            }
        )
        assertEquals(3, SettingsPresentation.cards(SettingsMenu.Tab.GAMEPLAY).size)
        assertEquals(1, SettingsPresentation.cards(SettingsMenu.Tab.REGION).size)
        assertIs<SettingsCard.Toggle>(SettingsPresentation.cards(SettingsMenu.Tab.REGION).single())
    }

    @Test
    fun `card bounds are shared across page types and long foreign values are safe`() {
        val metrics = SettingsLayout.measure(emptyMap())
        val bounds = (0 until 6).map { SettingsLayout.cardBounds(it, metrics).height }.distinct()
        assertEquals(listOf(metrics.cardHeight), bounds)
        val status = SettingsPresentation.voiceStatus("超長い foreign voice group name".repeat(10))
        assertTrue(status.value.codePoints().allMatch { it in MenuFonts.LABEL_RANGE })
        assertTrue(status.tooltip != null)
        assertEquals("UNKNOWN", SettingsPresentation.regionValue("unknown"))
        val region = SettingsPresentation.regionDisplay("長い未知の地域".repeat(10))
        assertTrue(region.value.codePoints().allMatch { it in MenuFonts.LABEL_RANGE })
        assertTrue(region.tooltip!!.codePoints().allMatch { it in MenuFonts.LABEL_RANGE })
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
                            .use(::load)
                    }
                suffix.ifEmpty { "en" } to
                    { key: SettingsMessage ->
                        properties.getProperty(key.id, key.id)
                    }
            }
        val metrics = SettingsLayout.measure(localized)
        assertEquals(45, metrics.cardHeight)
        assertEquals(0, metrics.cardHeight % 9)
        assertEquals(6, SettingsPresentation.cards(SettingsMenu.Tab.CHAT).size)
        assertEquals(
            metrics.cardHeight,
            (0 until 6).map { SettingsLayout.cardBounds(it, metrics).height }.distinct().single(),
        )
        val columns = SettingsLayout.columns(0, metrics)
        assertEquals(160, columns.text.width)
        assertEquals(79, columns.value.width)
    }
}

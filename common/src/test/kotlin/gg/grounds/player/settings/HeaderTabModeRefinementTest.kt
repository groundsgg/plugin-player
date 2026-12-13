package gg.grounds.player.settings

import gg.grounds.i18n.Translations
import java.util.Locale
import kotlin.math.abs
import kotlin.test.*
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.format.ShadowColor
import org.junit.jupiter.api.Test

class HeaderTabModeRefinementTest {
    private val texts =
        listOf("en", "de", "fr", "es").associateWith {
            SettingsMenu.textFor(
                Translations.forBundle(
                    "gg.grounds.player.settings.messages",
                    SettingsMenu::class.java.classLoader,
                ),
                Locale.forLanguageTag(it),
            )
        }

    @Test
    fun `main header ink and close center on the full dark interior including its shadow row`() {
        for (text in texts.values) {
            val canvas =
                SettingsRenderer.render(
                    SettingsMenu.State(2, "eu", true, false),
                    SettingsUiState(SettingsMenu.Tab.GENERAL),
                    SettingsRenderer.metrics,
                    text,
                )
            val title =
                canvas.elements.filterIsInstance<Element.Label>().single {
                    it.role == MenuFonts.Role.HEADER
                }
            val ink = MenuFonts.roleInk(title.text, MenuFonts.Role.HEADER)
            assertTrue(abs(title.y + ink.y + ink.height / 2.0 - 19.0) <= .5)
            val close =
                canvas.elements.filterIsInstance<Element.Art>().single {
                    it.sprite == MenuArt.materialClose
                }
            assertEquals(19.0, close.y + 9.0)
            ClientSim.assertHitsExact(canvas)
        }
    }

    @Test
    fun `visible tabs follow the smaller square correction inside unchanged grid hits`() {
        val text = texts.getValue("de")
        val canvas =
            SettingsRenderer.render(
                SettingsMenu.State(2, "eu", true, false),
                SettingsUiState(SettingsMenu.Tab.GENERAL),
                SettingsRenderer.metrics,
                text,
            )
        val hits =
            canvas.elements.filterIsInstance<Element.Hit>().filter { hit ->
                SettingsMenu.Tab.entries.any { it.key == hit.action }
            }
        for (hit in hits) {
            val button =
                canvas.elements.filterIsInstance<Element.Art>().single {
                    it.x == hit.x + 4 && it.y == 49 && it.sprite.width == 28
                }
            assertEquals(28, button.sprite.height)
            assertEquals(36, hit.h)
            assertEquals(45, hit.y)
            assertTrue(abs(button.y + 14.0 - (hit.y + 18.0)) <= .5)
            val icon =
                canvas.elements.filterIsInstance<Element.Art>().single {
                    it.x == hit.x + 8 && it.sprite in MenuArt.currentNavigationIcons.values
                }
            assertEquals(20, icon.sprite.width)
            assertEquals(20, icon.sprite.height)
            assertTrue(abs(icon.y + 10.0 - (button.y + 14.0)) <= .5)
        }
        ClientSim.assertNoCoveredText(canvas)
        ClientSim.assertHitsExact(canvas)
    }

    @Test
    fun `mode labels keep native eight pixels with white shadowed inactive and black active states`() {
        for (text in texts.values) for (region in listOf(null, "eu")) {
            val canvas =
                SettingsRenderer.render(
                    SettingsMenu.State(2, region, true, false),
                    SettingsUiState(SettingsMenu.Tab.REGION),
                    SettingsRenderer.metrics,
                    text,
                )
            val names =
                listOf(
                    text(SettingsMessage.REGION_MODE_AUTOMATIC),
                    text(SettingsMessage.REGION_MODE_MANUAL),
                )
            val nodes = nodes(canvas.render()).filterIsInstance<TextComponent>().toList()
            for ((index, name) in names.withIndex()) {
                val selected = (index == 0) == (region == null)
                val label =
                    canvas.elements.filterIsInstance<Element.Label>().single {
                        it.text == name && it.x >= 207 && it.y >= SettingsRenderer.REGION_CARD_TOP
                    }
                assertFalse(label.bold)
                assertNull(label.role)
                assertEquals(!selected, label.shadow)
                assertEquals(if (selected) 0x101010 else 0xffffff, label.color.value())
                val node =
                    nodes.single {
                        it.content() == name && it.font() == MenuFonts.text(label.y % 9)
                    }
                if (selected) assertEquals(ShadowColor.none(), node.shadowColor())
                else
                    assertNull(
                        node.shadowColor(),
                        "Native default shadow must not inherit ART's explicit suppression",
                    )
                val ink = MenuFonts.inkBounds(name)
                assertTrue(ink.width + (if (selected) 0 else 1) <= 64)
            }
            assertTrue(
                nodes
                    .filter { it.font() == MenuFonts.ART }
                    .all { it.shadowColor() == ShadowColor.none() }
            )
            ClientSim.assertWellFormed(canvas)
            ClientSim.assertNoCoveredText(canvas)
            ClientSim.assertHitsExact(canvas)
        }
    }

    @Test
    fun `native bitmap evidence includes the real inactive white text shadow`() {
        val text = texts.getValue("de")
        val canvas =
            SettingsRenderer.render(
                SettingsMenu.State(2, "eu", true, false),
                SettingsUiState(SettingsMenu.Tab.REGION),
                SettingsRenderer.metrics,
                text,
            )
        val label =
            canvas.elements.filterIsInstance<Element.Label>().single {
                it.text == text(SettingsMessage.REGION_MODE_AUTOMATIC) && it.x >= 207
            }
        val ink = MenuFonts.inkBounds(label.text)
        val image = ConceptCompositionPreviewTest().nativePreview(canvas)
        val pixels =
            (label.y + ink.y until label.y + ink.y + ink.height + 1).flatMap { y ->
                (label.x + ink.x until label.x + ink.x + ink.width + 1).map { x ->
                    image.getRGB(x, y) and 0xffffff
                }
            }
        assertTrue(pixels.count { it == 0xffffff } > 10)
        assertTrue(
            pixels.count { it == 0x3f3f3f } > 10,
            "Genuine white/4 one-pixel shadow must appear in evidence",
        )
    }

    private fun nodes(c: Component): Sequence<Component> = sequence {
        yield(c)
        for (child in c.children()) yieldAll(nodes(child))
    }
}

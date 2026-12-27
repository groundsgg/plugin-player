package gg.grounds.player.settings

import gg.grounds.i18n.Translations
import java.util.Locale
import kotlin.test.*
import org.junit.jupiter.api.Test

class SettingsRendererTest {
    private val messages =
        Translations.forBundle(
            "gg.grounds.player.settings.messages",
            SettingsMenu::class.java.classLoader,
        )
    private val texts =
        listOf("en", "de", "fr", "es").associateWith {
            SettingsMenu.textFor(messages, Locale.forLanguageTag(it))
        }
    private val metrics = SettingsLayout.measure(texts)

    @Test
    fun `all pages retain shared cards permanent navigation and exact client geometry`() {
        for (text in texts.values) for (tab in SettingsMenu.Tab.entries) for (on in
            listOf(false, true)) {
            val state =
                SettingsMenu.State(
                    2,
                    if (on) "eu" else null,
                    on,
                    !on,
                    tab = tab,
                    voice = VoicePreferences(on, !on),
                    voiceStatus = VoiceStatus(true, "Team Red"),
                )
            val canvas = SettingsRenderer.render(state, SettingsUiState(tab), metrics, text)
            assertEquals(384, canvas.width)
            val labels = canvas.elements.filterIsInstance<Element.Label>()
            assertTrue(
                labels.any {
                    it.text == text(SettingsMessage.SETTINGS_TITLE) &&
                        it.role == MenuFonts.Role.HEADER &&
                        !it.title
                }
            )
            assertFalse(labels.any { it.text == "?" })
            val art = canvas.elements.filterIsInstance<Element.Art>()
            val heading =
                labels.single {
                    it.text == text(SettingsMessage.SETTINGS_TITLE) &&
                        it.role == MenuFonts.Role.HEADER &&
                        !it.title
                }
            val headingInk = MenuFonts.roleInk(heading.text, MenuFonts.Role.HEADER, heading.bold)
            assertTrue(
                kotlin.math.abs(
                    heading.x + headingInk.x + headingInk.width / 2.0 -
                        (3 + (canvas.width - 7) / 2.0)
                ) <= .5
            )
            assertTrue(
                art.single { it.sprite == MenuArt.materialClose }.x >= heading.x + heading.width + 9
            )
            assertEquals(
                6,
                art.count { it.y == 46 && it.sprite in MenuArt.currentNavigationIcons.values },
            )
            assertEquals(tab == SettingsMenu.Tab.REGION, art.any { it.sprite == MenuArt.iconHand })
            assertFalse(art.any { it.sprite == MenuArt.divider })
            for (switch in
                art.filter { it.sprite == MenuArt.toggleOn || it.sprite == MenuArt.toggleOff }) {
                assertTrue(
                    canvas.elements.filterIsInstance<Element.Hit>().any {
                        it.action != null &&
                            switch.x >= it.x &&
                            switch.x + switch.sprite.width <= it.x + it.w &&
                            switch.y >= it.y &&
                            switch.y + switch.sprite.height <= it.y + it.h
                    }
                )
            }
            for (other in SettingsMenu.Tab.entries) {
                val hover =
                    canvas.elements
                        .filterIsInstance<Element.Hit>()
                        .single { it.outlined && it.action == other.key }
                        .hover
                assertEquals(
                    text(other.label),
                    net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
                        .plainText()
                        .serialize(assertNotNull(hover)),
                )
                assertTrue(
                    canvas.elements.filterIsInstance<Element.Hit>().any { it.action == other.key }
                )
            }
            assertEquals(372, metrics.cardWidth)
            assertEquals(54, metrics.cardHeight)
            assertTrue(
                canvas.elements
                    .filterIsInstance<Element.Hit>()
                    .filter { it.action != null }
                    .all {
                        if (it.outlined)
                            it.h in setOf(14, 18, 28) &&
                                ((it.hover == null) == (it.w in setOf(99, 190)))
                        else it.y % 9 == 0 && it.h % 9 == 0
                    }
            )
            ClientSim.assertWellFormed(canvas)
            ClientSim.assertHitsExact(canvas)
            ClientSim.assertNoCoveredText(canvas)
        }
    }

    @Test
    fun `previews and voice status expose no writable controls`() {
        for (tab in listOf(SettingsMenu.Tab.CHAT, SettingsMenu.Tab.GAMEPLAY)) {
            val canvas =
                SettingsRenderer.render(
                    SettingsMenu.State(0, null, true, true, tab = tab),
                    SettingsUiState(tab),
                    metrics,
                    texts.getValue("en"),
                )
            val hits = canvas.elements.filterIsInstance<Element.Hit>()
            SettingsPresentation.cards(tab).forEachIndexed { index, card ->
                if (card is SettingsCard.Preview || card is SettingsCard.VoiceStatus) {
                    val bounds = SettingsLayout.cardBounds(index, metrics)
                    assertTrue(
                        hits.none {
                            it.action != null && it.y >= bounds.y && it.y < bounds.y + bounds.height
                        }
                    )
                    assertTrue(
                        canvas.elements.filterIsInstance<Element.Art>().none {
                            it.y >= bounds.y &&
                                it.y < bounds.y + bounds.height &&
                                it.sprite in listOf(MenuArt.toggleOn, MenuArt.toggleOff)
                        }
                    )
                }
            }
        }
    }

    @Test
    fun `height follows card count and opening shares general art`() {
        val text = texts.getValue("de")
        val general = SettingsMenu.layout(SettingsMenu.State(2, null, true, true), text)
        val chat =
            SettingsMenu.layout(
                SettingsMenu.State(2, null, true, true, tab = SettingsMenu.Tab.CHAT),
                text,
            )
        assertTrue(chat.lineCount > general.lineCount)
        val opening = SettingsMenu.openingLayout(SettingsMenu.Tab.GENERAL, text, 2)
        assertEquals(
            general.elements.filterIsInstance<Element.Art>(),
            opening.elements.filterIsInstance<Element.Art>(),
        )
        assertEquals(
            general.elements.filterIsInstance<Element.Label>(),
            opening.elements.filterIsInstance<Element.Label>(),
        )
        assertEquals(
            listOf(SettingsRenderer.CLOSE_MENU),
            opening.elements.filterIsInstance<Element.Hit>().map { it.action },
        )
    }

    @Test
    fun `later background rows cannot erase icons switches controls or map art`() {
        for (tab in SettingsMenu.Tab.entries) {
            val canvas =
                SettingsRenderer.render(
                    SettingsMenu.State(2, "eu", true, false, tab = tab),
                    SettingsUiState(tab),
                    metrics,
                    texts.getValue("de"),
                )
            val art = canvas.elements.filterIsInstance<Element.Art>()
            val fills =
                art.filter {
                    it.sprite.name.startsWith("v4_padded_card_") ||
                        it.sprite.name.startsWith("v4_aligned_navigation") ||
                        it.sprite.name.startsWith("v4_concept_card") ||
                        it.sprite.name.startsWith("v4_concept_map_backdrop") ||
                        it.sprite.name.startsWith("v4_frame_") ||
                        it.sprite.name.startsWith("v4_header") ||
                        it.sprite.name.startsWith("v4_card") ||
                        it.sprite.name.startsWith("v4_compact_card") ||
                        it.sprite.name.startsWith("v4_compact_frame") ||
                        it.sprite.name.startsWith("v4_map_backdrop")
                }
            for (foreground in art - fills.toSet()) {
                for (background in fills) {
                    val later = background.y / 9 > foreground.y / 9
                    val intersects =
                        background.x < foreground.x + foreground.sprite.width &&
                            foreground.x < background.x + background.sprite.width &&
                            background.y < foreground.y + foreground.sprite.height &&
                            foreground.y < background.y + background.sprite.height
                    assertFalse(
                        later && intersects,
                        "${tab}: ${background.sprite.name}@${background.y} erases ${foreground.sprite.name}@${foreground.y}",
                    )
                }
            }
            val scale = 3
            val image =
                java.awt.image.BufferedImage(
                    canvas.width * scale,
                    canvas.lineCount * 9 * scale,
                    java.awt.image.BufferedImage.TYPE_INT_ARGB,
                )
            val g = image.createGraphics()
            for (line in 0 until canvas.lineCount) {
                val elements = canvas.elements.filter { it.y / 9 == line }
                for (element in elements.sortedBy { if (it is Element.Art) 0 else 1 }) when (
                    element
                ) {
                    is Element.Art ->
                        g.drawImage(
                            MenuPack.image(element.sprite),
                            element.x * scale,
                            element.y * scale,
                            element.sprite.width * scale,
                            element.sprite.height * scale,
                            null,
                        )
                    is Element.Label -> {
                        g.color = java.awt.Color(element.color.value())
                        g.font =
                            java.awt.Font(
                                java.awt.Font.SANS_SERIF,
                                java.awt.Font.PLAIN,
                                (if (element.title) 16 else 8) * scale,
                            )
                        g.drawString(
                            element.text,
                            element.x * scale,
                            (element.y + if (element.title) 14 else 7) * scale,
                        )
                    }
                    is Element.Hit -> Unit
                }
            }
            g.dispose()
            val path = java.nio.file.Path.of("build/settings-preview-${tab.name.lowercase()}.png")
            java.nio.file.Files.createDirectories(path.parent)
            javax.imageio.ImageIO.write(image, "png", path.toFile())
        }
    }

    @Test
    fun `popup preparation preserves opaque partitions and explicitly dims both visual kinds`() {
        val popup = UiRect(100, 117, 200, 54)
        val canvas =
            SettingsRenderer.render(
                SettingsMenu.State(2, null, true, true),
                SettingsUiState(SettingsMenu.Tab.GENERAL),
                metrics,
                texts.getValue("de"),
                opaquePopup = popup,
            )
        val surfaces =
            canvas.elements.filterIsInstance<Element.Art>().filter {
                it.sprite.name.startsWith("v4_padded_card_") ||
                    it.sprite.name.startsWith("v4_aligned_navigation") ||
                    it.sprite.name.startsWith("v4_frame_fill") ||
                    it.sprite.name.startsWith("v4_card") ||
                    it.sprite.name.startsWith("v4_compact_card") ||
                    it.sprite.name.startsWith("v4_compact_frame") ||
                    it.sprite.name.startsWith("v4_map_backdrop")
            }
        for (y in 108 until canvas.lineCount * 9) for (x in 3 until canvas.width - 4) {
            val inside =
                x >= popup.x &&
                    x < popup.x + popup.width &&
                    y >= popup.y &&
                    y < popup.y + popup.height
            if (!inside)
                assertTrue(
                    surfaces.any {
                        x >= it.x &&
                            x < it.x + it.sprite.width &&
                            y >= it.y &&
                            y < it.y + it.sprite.height
                    } || y >= canvas.lineCount * 9 - 9
                )
        }
        val originalLabels = canvas.elements.filterIsInstance<Element.Label>().map { it.color }
        canvas.tintBase(
            net.kyori.adventure.text.format.TextColor.color(0x888888),
            net.kyori.adventure.text.format.TextColor.color(0x666666),
        )
        assertTrue(
            canvas.elements.filterIsInstance<Element.Art>().all { it.tint.value() == 0x888888 }
        )
        assertTrue(
            canvas.elements.filterIsInstance<Element.Label>().zip(originalLabels).all {
                (label, original) ->
                label.color.red() == original.red() * 102 / 255 &&
                    label.color.green() == original.green() * 102 / 255 &&
                    label.color.blue() == original.blue() * 102 / 255
            }
        )
    }

    @Test
    fun `every status and preview value stays inside its card across all runtime locales`() {
        for (text in texts.values) for (tab in SettingsMenu.Tab.entries) for (status in
            listOf(
                null,
                VoiceStatus(false, null),
                VoiceStatus(true, null),
                VoiceStatus(true, "A very long group <red> name"),
            )) {
            val canvas =
                SettingsRenderer.render(
                    SettingsMenu.State(0, null, true, true, tab = tab, voiceStatus = status),
                    SettingsUiState(tab),
                    metrics,
                    text,
                )
            val page =
                if (tab == SettingsMenu.Tab.REGION)
                    metrics.copy(contentTop = SettingsRenderer.REGION_CARD_TOP)
                else metrics
            SettingsPresentation.cards(tab).forEachIndexed { index, _ ->
                val bounds = SettingsLayout.cardBounds(index, page)
                for (label in
                    canvas.elements.filterIsInstance<Element.Label>().filter {
                        it.y >= bounds.y && it.y < bounds.y + bounds.height
                    }) {
                    assertTrue(
                        label.x >= bounds.x && label.x + label.width <= bounds.x + bounds.width,
                        "${tab}: '${label.text}' escapes horizontally",
                    )
                    assertTrue(
                        label.y + 8 <= bounds.y + bounds.height,
                        "${tab}: '${label.text}' escapes vertically",
                    )
                }
            }
        }
    }

    @Test
    fun `dynamic status and region tooltips preserve original plain data`() {
        val raw = "<red>Very long foreign group name 東京"
        val text = texts.getValue("en")
        val voice =
            SettingsRenderer.render(
                SettingsMenu.State(0, null, true, true, voiceStatus = VoiceStatus(true, raw)),
                SettingsUiState(SettingsMenu.Tab.CHAT),
                metrics,
                text,
            )
        val region =
            SettingsRenderer.render(
                SettingsMenu.State(0, raw, true, true),
                SettingsUiState(SettingsMenu.Tab.REGION),
                metrics,
                text,
            )
        val plain =
            net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
        for (canvas in listOf(voice, region)) {
            assertTrue(
                canvas.elements.filterIsInstance<Element.Hit>().any {
                    it.action == null && it.hover?.let(plain::serialize) == raw
                }
            )
        }
    }

    @Test
    fun `in range missing external glyphs render safe group and region text with exact original hovers`() {
        val plain =
            net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
        for (raw in listOf("Raid\u00a0Team", "Raid\u00b8Team", "na\u00a0\u00b8")) {
            for (tab in listOf(SettingsMenu.Tab.CHAT, SettingsMenu.Tab.REGION)) {
                val state =
                    SettingsMenu.State(0, raw, true, true, voiceStatus = VoiceStatus(true, raw))
                val canvas =
                    SettingsRenderer.render(
                        state,
                        SettingsUiState(tab),
                        metrics,
                        texts.getValue("en"),
                    )
                val body = canvas.render()
                val visible = plain.serialize(body)
                assertFalse('\u00a0' in visible || '\u00b8' in visible)
                assertTrue(
                    ClientSim.lines(body).flatten().any { it.hover?.let(plain::serialize) == raw },
                    "Exact original external value must survive in the rendered hover",
                )
                ClientSim.assertWellFormed(canvas)
            }
        }
    }

    @Test
    fun `language popup locks background and keeps five full names clear of selected checks`() {
        for (text in texts.values) for (selected in SettingsMenu.LANGUAGES.indices) {
            val canvas =
                SettingsRenderer.render(
                    SettingsMenu.State(selected, null, true, true),
                    SettingsUiState(SettingsMenu.Tab.GENERAL, SettingsModal.Language),
                    metrics,
                    text,
                )
            val p = SettingsRenderer.LANGUAGE_POPUP
            ClientSim.assertWellFormed(canvas)
            assertNull(ClientSim.clickAt(canvas, canvas.width - 22, 18))
            assertEquals(
                SettingsRenderer.CLOSE_MODAL,
                ClientSim.clickAt(canvas, p.x + p.width - 20, p.y + 18),
            )
            SettingsMenu.LANGUAGES.forEachIndexed { index, language ->
                val name =
                    if (language.code == null) text(SettingsMessage.SETTINGS_CLIENT_DEFAULT)
                    else language.name
                assertTrue(
                    MenuFonts.textWidth(name) <= MenuArt.materialPopupOption.width - 48,
                    name,
                )
                val optionY = p.y + 63 + index * 27
                val label =
                    canvas.drawingLayers().last().filterIsInstance<Element.Label>().single {
                        it.text == name && it.y in optionY until optionY + 18
                    }
                assertEquals(if (index == selected) 0x101010 else 0xffffff, label.color.value())
                val nameInk = MenuFonts.inkBounds(name, false)
                assertTrue(
                    kotlin.math.abs(label.x + nameInk.x + nameInk.width / 2.0 - (p.x + 117)) <= .5
                )
                assertTrue(label.x + nameInk.x + nameInk.width <= p.x + 22 + 166)
                assertEquals(
                    SettingsRenderer.languageChoice(index),
                    ClientSim.clickAt(canvas, p.x + 30, p.y + 63 + index * 27 + 9),
                )
            }
            assertTrue(
                canvas.elements
                    .filterIsInstance<Element.Label>()
                    .filter { it.role == MenuFonts.Role.SECTION }
                    .all { it.color.value() == 0x080808 }
            )
        }
    }
}

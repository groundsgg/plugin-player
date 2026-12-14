package gg.grounds.player.settings

import gg.grounds.i18n.Translations
import java.util.Locale
import kotlin.math.abs
import kotlin.test.*
import org.junit.jupiter.api.Test

class CardPaddingAlignmentTest {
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

    private fun ink(label: Element.Label): UiRect =
        label.role?.let { MenuFonts.roleInk(label.text, it, label.bold) }
            ?: MenuFonts.inkBounds(label.text, label.bold)

    @Test
    fun `all pages share comfortable visible ink padding including three lines and accents`() {
        val metrics = SettingsRenderer.metrics
        assertTrue(metrics.cardHeight >= 45, "Three native text lines need face padding")
        for (text in texts.values) for (tab in SettingsMenu.Tab.entries) {
            val canvas =
                SettingsRenderer.render(
                    SettingsMenu.State(
                        2,
                        "eu",
                        true,
                        false,
                        voiceStatus = VoiceStatus(false, null),
                    ),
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
                val lines =
                    canvas.elements.filterIsInstance<Element.Label>().filter {
                        it.x == bounds.x + 37 && it.y in bounds.y until bounds.y + bounds.height
                    }
                assertTrue(lines.isNotEmpty())
                val top = lines.minOf { it.y + ink(it).y }
                val bottom = lines.maxOf { it.y + ink(it).y + ink(it).height }
                assertTrue(top - bounds.y >= 5, "${tab}: top padding ${top-bounds.y}")
                assertTrue(
                    bounds.y + bounds.height - 5 - bottom >= 5,
                    "${tab}: bottom padding ${bounds.y+bounds.height-5-bottom}",
                )
                val faceCenter = bounds.y + (bounds.height - 5) / 2.0
                assertTrue(abs((top + bottom) / 2.0 - faceCenter) <= .5)
            }
            ClientSim.assertWellFormed(canvas)
            ClientSim.assertNoCoveredText(canvas)
            ClientSim.assertHitsExact(canvas)
        }
    }

    @Test
    fun `unavailable stays complete on one line and all values share the visible right edge`() {
        val metrics = SettingsRenderer.metrics
        for (text in texts.values) {
            val trackPositions = mutableSetOf<Int>()
            for (on in listOf(false, true)) for (tab in
                listOf(SettingsMenu.Tab.CHAT, SettingsMenu.Tab.GAMEPLAY)) {
                val canvas =
                    SettingsRenderer.render(
                        SettingsMenu.State(
                            2,
                            "eu",
                            on,
                            on,
                            tab = tab,
                            globalChat = on,
                            voice = VoicePreferences(on, on),
                            mentionSounds = on,
                            sidebar = on,
                        ),
                        SettingsUiState(tab),
                        metrics,
                        text,
                    )
                val labels = canvas.elements.filterIsInstance<Element.Label>()
                if (tab == SettingsMenu.Tab.CHAT) {
                    val status =
                        labels.single {
                            it.text == text(SettingsMessage.SETTINGS_VOICE_COMPACT_UNAVAILABLE)
                        }
                    assertEquals(369, status.x + ink(status).x + ink(status).width)
                    val row = SettingsLayout.cardBounds(3, metrics)
                    assertTrue(
                        abs(
                            status.y + ink(status).y + ink(status).height / 2.0 -
                                (row.y + (row.height - 5) / 2.0)
                        ) <= .5
                    )
                }
                for (switch in
                    canvas.elements.filterIsInstance<Element.Art>().filter {
                        it.sprite == MenuArt.toggleOn || it.sprite == MenuArt.toggleOff
                    }) {
                    trackPositions += switch.x
                    val index = (switch.y - metrics.contentTop) / metrics.cardHeight
                    val row = SettingsLayout.cardBounds(index, metrics)
                    val value =
                        labels.single {
                            it.text ==
                                text(
                                    if (on) SettingsMessage.SETTINGS_ON_LABEL
                                    else SettingsMessage.SETTINGS_OFF_LABEL
                                ) && it.x > switch.x && it.y in row.y until row.y + row.height
                        }
                    assertEquals(369, value.x + ink(value).x + ink(value).width)
                    assertTrue(abs(switch.y + 7.0 - (row.y + (row.height - 5) / 2.0)) <= .5)
                    assertTrue(
                        abs(
                            value.y + ink(value).y + ink(value).height / 2.0 -
                                (row.y + (row.height - 5) / 2.0)
                        ) <= .5
                    )
                }
                if (tab == SettingsMenu.Tab.GAMEPLAY)
                    for (label in
                        labels.filter {
                            it.text == text(SettingsMessage.SETTINGS_PREVIEW_LABEL)
                        }) assertEquals(369, label.x + ink(label).x + ink(label).width)
            }
            assertEquals(1, trackPositions.size)
        }
    }

    @Test
    fun `record the native shared height bound across locale content variants`() {
        val rows = mutableListOf("locale,card,width,inkHeight,title,hint")
        for ((locale, text) in texts) for (tab in SettingsMenu.Tab.entries) for (card in
            SettingsPresentation.cards(tab)) {
            val widths =
                if (card is SettingsCard.LanguageChoice)
                    SettingsMenu.LANGUAGES.indices.map {
                        372 - 37 - SettingsRenderer.languageField(it, text).width - 18
                    }
                else listOf(SettingsLayout.textWidth(card))
            val titles =
                if (card.title == SettingsMessage.SETTINGS_REGION)
                    (listOf<String?>(null) + WorldMap.Continent.entries.map { it.code }).map {
                        text(card.title) + ": " + SettingsMenu.regionName(it, text)
                    }
                else listOf(text(card.title))
            for (width in widths) for (title in titles) for (key in
                listOf(
                    SettingsPresentation.compactHint(card),
                    SettingsMessage.SETTINGS_SAVING,
                    SettingsMessage.SETTINGS_SAVED,
                    SettingsMessage.SETTINGS_CHECK_VALUE,
                    SettingsMessage.SETTINGS_CHECKING,
                )) {
                val hint = text(key).replace("…", "...")
                val block =
                    SettingsLayout.textBlock(
                        SettingsRenderer.wrap(
                            title,
                            if (card.title == SettingsMessage.SETTINGS_REGION) 317 else width,
                            true,
                            MenuFonts.Role.LABEL,
                        ),
                        SettingsRenderer.wrap(hint, width, role = MenuFonts.Role.HINT),
                    )
                rows += "$locale,${card.title},$width,${block.height},$title,$hint"
                assertTrue(block.height + 15 <= SettingsRenderer.metrics.cardHeight)
            }
        }
        val path = java.nio.file.Path.of("build/card-padding-measurements.csv")
        java.nio.file.Files.createDirectories(path.parent)
        java.nio.file.Files.writeString(path, rows.joinToString("\n"))
    }

    @Test
    fun `accented long copy grows every card together and multiline values center their whole ink`() {
        val base = texts.getValue("fr")
        val text: (SettingsMessage) -> String = { key ->
            when (key) {
                SettingsMessage.SETTINGS_FRIEND_REQUESTS,
                SettingsMessage.SETTINGS_FRIEND_REQUESTS_HINT ->
                    "Éléphant über groß français español détails supplémentaires pour ton groupe de joueurs et tes préférences de messages répétés répétés répétés"
                SettingsMessage.SETTINGS_VOICE_COMPACT_UNAVAILABLE ->
                    "Très indisponible pour le moment"
                else -> base(key)
            }
        }
        val metrics = SettingsLayout.measure(mapOf("long" to text))
        assertTrue(metrics.cardHeight > 54)
        for (tab in SettingsMenu.Tab.entries) {
            val canvas =
                SettingsRenderer.render(
                    SettingsMenu.State(2, "eu", true, false),
                    SettingsUiState(tab),
                    metrics,
                    text,
                )
            ClientSim.assertWellFormed(canvas)
            ClientSim.assertNoCoveredText(canvas)
            ClientSim.assertHitsExact(canvas)
            val page =
                if (tab == SettingsMenu.Tab.REGION)
                    metrics.copy(contentTop = SettingsRenderer.REGION_CARD_TOP)
                else metrics
            SettingsPresentation.cards(tab).forEachIndexed { index, _ ->
                val bounds = SettingsLayout.cardBounds(index, page)
                val labels =
                    canvas.elements.filterIsInstance<Element.Label>().filter {
                        it.x == bounds.x + 37 && it.y in bounds.y until bounds.y + bounds.height
                    }
                assertTrue(labels.minOf { it.y + ink(it).y } >= bounds.y + 5)
                assertTrue(
                    labels.maxOf { it.y + ink(it).y + ink(it).height } <=
                        bounds.y + bounds.height - 10
                )
                assertEquals(metrics.cardHeight, bounds.height)
            }
            if (tab == SettingsMenu.Tab.CHAT) {
                val row = SettingsLayout.cardBounds(3, metrics)
                val values =
                    canvas.elements.filterIsInstance<Element.Label>().filter {
                        it.x >= 273 && it.y in row.y until row.y + row.height
                    }
                assertTrue(values.size > 1)
                val top = values.minOf { it.y + ink(it).y }
                val bottom = values.maxOf { it.y + ink(it).y + ink(it).height }
                assertTrue(abs((top + bottom) / 2.0 - (row.y + (row.height - 5) / 2.0)) <= .5)
                assertTrue(values.all { it.x + ink(it).x + ink(it).width == 369 })
            }
        }
    }

    @Test
    fun `larger gray faces keep centered icons fields modes and grid hits in every locale`() {
        for (text in texts.values) for (index in SettingsMenu.LANGUAGES.indices) {
            val metrics = SettingsRenderer.metrics
            val canvas =
                SettingsRenderer.render(
                    SettingsMenu.State(index, "eu", true, false),
                    SettingsUiState(SettingsMenu.Tab.GENERAL),
                    metrics,
                    text,
                )
            val row = SettingsLayout.cardBounds(0, metrics)
            val image = ConceptCompositionPreviewTest().nativePreview(canvas)
            for (y in row.y until row.y + row.height - 5) assertEquals(
                175,
                image.getRGB(row.x + 2, y) and 255,
            )
            for (y in row.y + row.height - 5 until row.y + row.height) assertEquals(
                198,
                image.getRGB(row.x + 2, y) and 255,
            )
            val field =
                canvas.elements.filterIsInstance<Element.Art>().single {
                    it.sprite == SettingsRenderer.languageField(index, text).sprite
                }
            assertEquals(369, field.x + field.sprite.width)
            assertTrue(abs(field.y + 9.0 - (row.y + (row.height - 5) / 2.0)) <= .5)
            val icon =
                canvas.elements.filterIsInstance<Element.Art>().single {
                    it.sprite == MenuArt.currentIcons.getValue("language")
                }
            assertTrue(abs(icon.y + 12.0 - (row.y + (row.height - 5) / 2.0)) <= .5)
            ClientSim.assertHitsExact(canvas)
        }
    }
}

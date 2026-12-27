package gg.grounds.player.settings

import gg.grounds.i18n.Translations
import java.util.Locale
import kotlin.test.*
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.junit.jupiter.api.Test

class ConceptNavigationTest {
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
    private val metrics = SettingsLayout.measure(texts)

    @Test
    fun `new font advances match independent pinned bitmap scans`() {
        for (role in MenuFonts.Role.entries) for (cp in
            MenuFonts.LABEL_RANGE.filter { MenuFonts.hasGlyph(it) }) {
            assertEquals(
                ClientSim.roleAdvance(cp.toChar(), role),
                MenuFonts.roleWidth(cp.toChar().toString(), role),
                "$role U+${cp.toString(16)}",
            )
        }
    }

    @Test
    fun `icon tabs retain full localized hover names alongside compact captions`() {
        val plain = PlainTextComponentSerializer.plainText()
        for (text in texts.values) {
            val canvas =
                SettingsRenderer.render(
                    SettingsMenu.State(2, "eu", true, false),
                    SettingsUiState(SettingsMenu.Tab.GENERAL),
                    metrics,
                    text,
                )
            val tabs =
                canvas.elements.filterIsInstance<Element.Hit>().filter { hit ->
                    hit.outlined && SettingsMenu.Tab.entries.any { it.key == hit.action }
                }
            assertEquals(6, tabs.size)
            assertEquals(List(6) { 28 }, tabs.map { it.w })
            assertEquals(List(6) { 28 }, tabs.map { it.h })
            assertEquals(
                SettingsMenu.Tab.entries.map { text(it.label) },
                tabs.map { plain.serialize(assertNotNull(it.hover)) },
            )
            val captions =
                canvas.elements.filterIsInstance<Element.Label>().filter { it.y in 70..81 }
            assertEquals(6, captions.size)
            val hits =
                canvas.elements.filterIsInstance<Element.Hit>().filter {
                    it.y == 72 && !it.outlined
                }
            assertEquals(tabs.map { it.action }, hits.map { it.action })
            captions.forEachIndexed { index, caption ->
                assertTrue(caption.width <= 60, caption.text)
                assertEquals(tabs[index].x + 14, hits[index].x + hits[index].w / 2)
            }
        }
        assertEquals(108, metrics.contentTop)
    }

    @Test
    fun `all selected language names fit inside their field before the chevron`() {
        for (text in texts.values) for (index in SettingsMenu.LANGUAGES.indices) {
            val canvas =
                SettingsRenderer.render(
                    SettingsMenu.State(index, "eu", true, false),
                    SettingsUiState(SettingsMenu.Tab.GENERAL),
                    metrics,
                    text,
                )
            val hit =
                canvas.elements.filterIsInstance<Element.Hit>().single {
                    it.action == SettingsRenderer.OPEN_LANGUAGE
                }
            val name =
                if (index == 0) text(SettingsMessage.SETTINGS_CLIENT_DEFAULT)
                else SettingsMenu.LANGUAGES[index].name
            val label = canvas.elements.filterIsInstance<Element.Label>().single { it.text == name }
            assertTrue(label.x >= hit.x + 4, name)
            assertTrue(label.x + label.width <= hit.x + hit.w - 13, name)
        }
    }

    @Test
    fun `all pages keep exact native line advances and non overlapping hit areas`() {
        for (text in texts.values) for (tab in SettingsMenu.Tab.entries) {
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
        }
    }

    @Test
    fun `tab grid rows keep deliberate gaps and centered native icon ink`() {
        val canvas =
            SettingsRenderer.render(
                SettingsMenu.State(2, "eu", true, false),
                SettingsUiState(SettingsMenu.Tab.GENERAL),
                metrics,
                texts.getValue("de"),
            )
        val tabs =
            canvas.elements.filterIsInstance<Element.Hit>().filter { hit ->
                hit.outlined && SettingsMenu.Tab.entries.any { it.key == hit.action }
            }
        assertEquals(6, tabs.first().y - 36)
        assertEquals(20, 90 - (tabs.first().y + tabs.first().h))
        assertTrue(
            kotlin.math.abs(tabs.first().x - (canvas.width - tabs.last().x - tabs.last().w)) <= 1
        )
        for (tab in tabs) {
            val art =
                canvas.elements.filterIsInstance<Element.Art>().single {
                    it.x == tab.x + 4 && it.y == tab.y + 4
                }
            val image = MenuPack.image(art.sprite)
            val pixels =
                (0 until image.height).flatMap { y ->
                    (0 until image.width)
                        .filter { x -> image.getRGB(x, y) ushr 24 > 1 }
                        .map { x -> x to y }
                }
            val left = pixels.minOf { it.first }
            val right = pixels.maxOf { it.first }
            val top = pixels.minOf { it.second }
            val bottom = pixels.maxOf { it.second }
            assertTrue(kotlin.math.abs(left - (19 - right)) <= 1)
            assertTrue(kotlin.math.abs(top - (19 - bottom)) <= 1)
        }
        val close =
            canvas.elements.filterIsInstance<Element.Art>().single {
                it.sprite == MenuArt.materialClose
            }
        assertTrue(kotlin.math.abs((close.y * 2 + close.sprite.height) - (3 + 35)) <= 1)
    }

    @Test
    fun `mode labels and selected check have independent padded surfaces in every locale`() {
        for (text in texts.values) for (region in listOf(null, "eu")) {
            val canvas =
                SettingsRenderer.render(
                    SettingsMenu.State(2, region, true, false),
                    SettingsUiState(SettingsMenu.Tab.REGION),
                    metrics,
                    text,
                )
            val mode =
                canvas.elements.filterIsInstance<Element.Art>().single {
                    it.sprite == MenuArt.materialModeWideAutomatic ||
                        it.sprite == MenuArt.materialModeWideManual
                }
            val labels =
                listOf(
                    text(SettingsMessage.REGION_MODE_AUTOMATIC),
                    text(SettingsMessage.REGION_MODE_MANUAL),
                )
            for ((index, value) in labels.withIndex()) {
                val matching =
                    canvas.elements.filterIsInstance<Element.Label>().filter {
                        it.text == value && it.y >= mode.y && it.x >= mode.x
                    }
                assertEquals(1, matching.size, "$value matches=$matching")
                val label = matching.single()
                val ink = MenuFonts.inkBounds(value)
                assertTrue(label.x + ink.x >= mode.x + index * 99 + 9)
                assertTrue(label.x + ink.x + ink.width <= mode.x + index * 99 + 82)
                assertTrue(
                    kotlin.math.abs(
                        label.x + ink.x + ink.width / 2.0 - (mode.x + index * 99 + 49.5)
                    ) <= 1.0
                )
                assertTrue(
                    kotlin.math.abs(label.y + ink.y + ink.height / 2.0 - (mode.y + 10.0)) <= 1.0
                )
                assertTrue(label.y + ink.y >= mode.y + 2)
                assertTrue(label.y + ink.y + ink.height <= mode.y + 16)
            }
            val check =
                canvas.elements.filterIsInstance<Element.Art>().single {
                    it.sprite == MenuArt.materialModeCheckDark
                }
            assertTrue(
                check.x + check.sprite.width <= mode.x + (if (region == null) 99 else 198) - 9
            )
            ClientSim.assertNoCoveredText(canvas)
            ClientSim.assertHitsExact(canvas)
        }
    }

    @Test
    fun `language modal preserves native advances full labels and exclusive exact hits`() {
        for (text in texts.values) for (index in SettingsMenu.LANGUAGES.indices) {
            val canvas =
                SettingsRenderer.render(
                    SettingsMenu.State(index, "eu", true, false),
                    SettingsUiState(SettingsMenu.Tab.GENERAL, modal = SettingsModal.Language),
                    metrics,
                    text,
                )
            ClientSim.assertWellFormed(canvas)
            ClientSim.assertNoCoveredText(canvas)
            val p = SettingsRenderer.LANGUAGE_POPUP
            for (choice in SettingsMenu.LANGUAGES.indices) {
                val y = p.y + 63 + choice * 27
                for (py in y until y + 18) for (x in listOf(p.x + 22, p.x + 117, p.x + 211)) {
                    assertEquals(
                        SettingsRenderer.languageChoice(choice),
                        ClientSim.clickAt(canvas, x, py),
                    )
                    assertNull(ClientSim.hoverAt(canvas, x, py))
                }
            }
            assertEquals(
                SettingsRenderer.CLOSE_MODAL,
                ClientSim.clickAt(canvas, p.x + p.width - 20, p.y + 15),
            )
            assertNull(ClientSim.clickAt(canvas, 360, 18))
            assertNull(ClientSim.clickAt(canvas, 320, 120))
        }
    }

    @Test
    fun `switch tracks stay fixed while value ink shares the right edge across states`() {
        for (text in texts.values) {
            val positions = mutableSetOf<Pair<Int, Int>>()
            val reserved =
                maxOf(
                    MenuFonts.textWidth(text(SettingsMessage.SETTINGS_ON_LABEL), true),
                    MenuFonts.textWidth(text(SettingsMessage.SETTINGS_OFF_LABEL), true),
                )
            for (tab in
                SettingsMenu.Tab.entries.filter { it != SettingsMenu.Tab.REGION }) for (on in
                listOf(false, true)) {
                val state =
                    SettingsMenu.State(
                        2,
                        null,
                        on,
                        on,
                        tab = tab,
                        globalChat = on,
                        voice = VoicePreferences(on, on),
                        mentionSounds = on,
                        sidebar = on,
                        alerts = SettingsMenu.Alert.entries.associateWith { on },
                    )
                val canvas = SettingsRenderer.render(state, SettingsUiState(tab), metrics, text)
                for (switch in
                    canvas.elements.filterIsInstance<Element.Art>().filter {
                        it.sprite == MenuArt.toggleOn || it.sprite == MenuArt.toggleOff
                    }) {
                    val label =
                        canvas.elements.filterIsInstance<Element.Label>().single {
                            it.x > switch.x + 28 && it.y in switch.y - 3..switch.y + 14 && it.bold
                        }
                    val ink = MenuFonts.inkBounds(label.text, true)
                    positions += switch.x to (label.x + ink.x + ink.width)
                    assertEquals(369, label.x + ink.x + ink.width)
                    assertEquals(369 - reserved - 6 - 28, switch.x)
                }
            }
            assertEquals(1, positions.size)
        }
    }

    @Test
    fun `preview values align with the common right inset`() {
        for (text in texts.values) {
            val canvas =
                SettingsRenderer.render(
                    SettingsMenu.State(2, "eu", true, false),
                    SettingsUiState(SettingsMenu.Tab.GAMEPLAY),
                    metrics,
                    text,
                )
            val previews =
                canvas.elements.filterIsInstance<Element.Label>().filter {
                    it.text == text(SettingsMessage.SETTINGS_PREVIEW_LABEL)
                }
            assertEquals(2, previews.size)
            for (label in previews) assertEquals(
                369,
                label.x + MenuFonts.inkBounds(label.text).let { it.x + it.width },
            )
        }
    }
}

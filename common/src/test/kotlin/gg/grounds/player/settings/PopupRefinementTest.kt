package gg.grounds.player.settings

import com.google.gson.JsonParser
import gg.grounds.i18n.Translations
import java.util.Locale
import kotlin.math.abs
import kotlin.test.*

class PopupRefinementTest {
    private val text =
        SettingsMenu.textFor(
            Translations.forBundle(
                "gg.grounds.player.settings.messages",
                SettingsMenu::class.java.classLoader,
            ),
            Locale.GERMAN,
        )

    private fun popup() =
        SettingsRenderer.render(
            SettingsMenu.State(2, "eu", true, false),
            SettingsUiState(SettingsMenu.Tab.GENERAL, SettingsModal.Language),
            SettingsRenderer.metrics,
            text,
        )

    @Test
    fun `opening language from the hub keeps the same backdrop as direct settings`() {
        val direct = SettingsMenu.dialog(popup(), { it }, text)
        val hub = SettingsMenu.dialog(popup(), { it }, text, fromHub = true)
        assertEquals(direct.body, hub.body)
    }

    @Test
    fun `every modal backdrop artwork has a real emitted glyph provider`() {
        val files = MenuPack.files()
        for (art in popup().elements.filterIsInstance<Element.Art>()) {
            val path =
                "assets/grounds/font/${ModalBackdropFonts.art(art.y, art.sprite.font).value()}.json"
            val providers =
                JsonParser.parseString(files.getValue(path).toString(Charsets.UTF_8))
                    .asJsonObject
                    .getAsJsonArray("providers")
            assertTrue(
                providers.any { p ->
                    p.asJsonObject.getAsJsonArray("chars").any {
                        art.sprite.glyph(0) in it.asString
                    }
                },
                "${art.sprite.name}@${art.y}",
            )
        }
    }

    @Test
    fun `popup cutout corners reveal backdrop rather than opaque popup fills`() {
        val canvas = popup()
        val base =
            ConceptCompositionPreviewTest()
                .nativePreview(
                    BodyCanvas(canvas.width, canvas.lineCount * 9).apply {
                        elements.addAll(canvas.elements)
                    }
                )
        val result = ConceptCompositionPreviewTest().nativePreview(canvas)
        val p = SettingsRenderer.LANGUAGE_POPUP
        for ((x, y) in
            listOf(
                p.x to p.y,
                p.x + p.width - 1 to p.y,
                p.x to p.y + p.height - 1,
                p.x + p.width - 1 to p.y + p.height - 1,
            )) assertEquals(base.getRGB(x, y), result.getRGB(x, y), "$x,$y")
    }

    @Test
    fun `popup header ink shares close center and description shares option inset`() {
        val labels = popup().drawingLayers()[1].filterIsInstance<Element.Label>()
        val p = SettingsRenderer.LANGUAGE_POPUP
        val title = labels.single { it.role == MenuFonts.Role.HEADER }
        val ink = MenuFonts.roleInk(title.text, MenuFonts.Role.HEADER)
        assertTrue(abs(title.y + ink.y + ink.height / 2.0 - (p.y + 15.0)) <= .5)
        val hint = labels.first { it.role == MenuFonts.Role.HINT }
        assertEquals(p.x + 22, hint.x)
        assertTrue(hint.y + MenuFonts.roleInk(hint.text, MenuFonts.Role.HINT).y >= p.y + 36)
    }

    @Test
    fun `popup description clears header and every option in all locales`() {
        val translations =
            Translations.forBundle(
                "gg.grounds.player.settings.messages",
                SettingsMenu::class.java.classLoader,
            )
        for (locale in listOf("en", "de", "fr", "es")) {
            val localized = SettingsMenu.textFor(translations, Locale.forLanguageTag(locale))
            val canvas =
                SettingsRenderer.render(
                    SettingsMenu.State(2, "eu", true, false),
                    SettingsUiState(SettingsMenu.Tab.GENERAL, SettingsModal.Language),
                    SettingsRenderer.metrics,
                    localized,
                )
            val elements = canvas.drawingLayers()[1]
            val hint =
                elements.filterIsInstance<Element.Label>().filter { it.role == MenuFonts.Role.HINT }
            val options =
                elements.filterIsInstance<Element.Art>().filter {
                    it.sprite in
                        listOf(MenuArt.materialPopupOption, MenuArt.materialPopupSelectedGold)
                }
            assertEquals(SettingsMenu.LANGUAGES.size, options.size)
            assertTrue(hint.all { it.x == options.first().x })
            assertTrue(
                hint.maxOf {
                    it.y +
                        MenuFonts.roleInk(it.text, MenuFonts.Role.HINT).let { ink ->
                            ink.y + ink.height
                        }
                } + 4 <= options.minOf { it.y },
                locale,
            )
            val p = SettingsRenderer.LANGUAGE_POPUP
            assertEquals(
                SettingsRenderer.CLOSE_MODAL,
                ClientSim.clickAt(canvas, p.x + p.width - 18, p.y + 15),
            )
            options.forEachIndexed { index, option ->
                assertEquals(
                    SettingsRenderer.languageChoice(index),
                    ClientSim.clickAt(canvas, option.x + 95, option.y + 9),
                )
            }
            ClientSim.assertNoCoveredText(canvas)
        }
    }

    @Test
    fun `all section headings share the same font origin across locales and tabs`() {
        val translations =
            Translations.forBundle(
                "gg.grounds.player.settings.messages",
                SettingsMenu::class.java.classLoader,
            )
        for (locale in listOf("en", "de", "fr", "es")) {
            val localized = SettingsMenu.textFor(translations, Locale.forLanguageTag(locale))
            for (tab in SettingsMenu.Tab.entries) {
                val canvas =
                    SettingsRenderer.render(
                        SettingsMenu.State(2, "eu", true, false),
                        SettingsUiState(tab),
                        SettingsRenderer.metrics,
                        localized,
                    )
                val heading =
                    canvas.elements.filterIsInstance<Element.Label>().single {
                        it.role == MenuFonts.Role.SECTION
                    }
                assertEquals(90, heading.y, "$locale/$tab cap baseline")
            }
        }
    }

    @Test
    fun `popup title raster centers match the close cross in every locale`() {
        val translations =
            Translations.forBundle(
                "gg.grounds.player.settings.messages",
                SettingsMenu::class.java.classLoader,
            )
        for (locale in listOf("en", "de", "fr", "es")) {
            val localized = SettingsMenu.textFor(translations, Locale.forLanguageTag(locale))
            val canvas =
                SettingsRenderer.render(
                    SettingsMenu.State(2, "eu", true, false),
                    SettingsUiState(SettingsMenu.Tab.GENERAL, SettingsModal.Language),
                    SettingsRenderer.metrics,
                    localized,
                )
            val elements = canvas.drawingLayers()[1]
            val title =
                elements.filterIsInstance<Element.Label>().single {
                    it.role == MenuFonts.Role.HEADER
                }
            val close =
                elements.filterIsInstance<Element.Art>().single {
                    it.sprite == MenuArt.materialClose
                }
            val icon =
                elements.filterIsInstance<Element.Art>().single {
                    it.sprite == MenuArt.currentPopupLanguage
                }
            val raster = ConceptCompositionPreviewTest().nativePreview(canvas)
            fun whiteCenter(x: Int, y: Int, width: Int, height: Int): Double {
                val rows =
                    (y until y + height).filter { py ->
                        (x until x + width).any { px ->
                            val pixel = raster.getRGB(px, py)
                            (pixel shr 16 and 255) >= 220 &&
                                (pixel shr 8 and 255) >= 220 &&
                                (pixel and 255) >= 220
                        }
                    }
                assertTrue(rows.isNotEmpty(), locale)
                return (rows.first() + rows.last() + 1) / 2.0
            }
            val center = whiteCenter(close.x, close.y, 18, 18)
            val titleCenter = whiteCenter(title.x, title.y, title.width, 16)
            // Odd raster heights cannot share an integer center with the even cross.
            if (titleCenter % 1.0 == 0.0)
                assertEquals(center, titleCenter, "$locale title white raster")
            else assertTrue(abs(titleCenter - center) == .5, "$locale odd-height title raster")
            val pixels = MenuPack.image(icon.sprite)
            val rows =
                (0 until pixels.height).filter { py ->
                    (0 until pixels.width).any { px -> pixels.getRGB(px, py) ushr 24 >= 26 }
                }
            val coloredCenter = icon.y + (rows.first() + rows.last() + 1) / 2.0
            assertTrue(abs(coloredCenter - center) <= .5, "$locale full colored icon raster")
        }
    }

    @Test
    fun `pack retains the previous section font placement for running clients`() {
        assertEquals(
            MenuPack.roleFontJson(MenuFonts.Role.SECTION, 89),
            MenuPack.files()
                .getValue("assets/grounds/font/menu/modal_base_section_89.json")
                .toString(Charsets.UTF_8),
        )
    }

    @Test
    fun `region map uses common content top and German region title stays on one line`() {
        assertEquals(SettingsRenderer.metrics.contentTop, SettingsRenderer.MAP_TOP)
        val canvas =
            SettingsRenderer.render(
                SettingsMenu.State(2, "eu", true, false),
                SettingsUiState(SettingsMenu.Tab.REGION),
                SettingsRenderer.metrics,
                text,
            )
        assertTrue(
            canvas.elements.filterIsInstance<Element.Label>().any {
                it.text == "Standardregion: Europa"
            }
        )
    }
}

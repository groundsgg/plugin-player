package gg.grounds.player.settings

import gg.grounds.i18n.Translations
import java.awt.Color
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.*
import org.junit.jupiter.api.Test

/**
 * Native bitmap previews and regressions; only a fresh client screenshot establishes style
 * acceptance.
 */
class CompactNativeGeometryTest {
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
    fun `bold includes empty glyph advances and preserves line centering`() {
        val canvas = BodyCanvas(200, 36).label("A é", 20, 9, shadow = false, bold = true)
        assertEquals(
            MenuFonts.textWidth("A é") + 3,
            canvas.elements.filterIsInstance<Element.Label>().single().width,
        )
        val glyphs =
            ClientSim.lines(canvas.render()).flatten().filter { it.font == MenuFonts.text(0) }
        assertEquals(listOf(7, 5, MenuFonts.textWidth("é") + 1), glyphs.map { it.advance })
        ClientSim.assertWellFormed(canvas)
    }

    @Test
    fun `real UTF8 locales share compact cards separated controls and measured native type`() {
        val metrics = SettingsLayout.measure(texts)
        assertEquals(
            27,
            SettingsLayout.measure(mapOf("short" to { _: SettingsMessage -> "A" })).cardHeight,
        )
        assertEquals(0 to 8, ClientSim.textBounds('A'))
        assertEquals(-3 to 9, ClientSim.textBounds('é'))
        assertEquals(36, metrics.cardHeight)
        assertEquals(330, metrics.cardWidth)
        assertEquals(99, metrics.contentTop)
        val out = Path.of("build/compact-native")
        Files.createDirectories(out)
        val layoutReport =
            mutableListOf(
                "locale,headerWidth,railWidth,regionTitleWidth,mapHintWidth,manualHintWidth"
            )
        for ((locale, text) in texts) layoutReport +=
            "$locale,${MenuFonts.textWidth(text(SettingsMessage.SETTINGS_TITLE), true)},${SettingsMenu.Tab.entries.sumOf { maxOf(36, MenuFonts.textWidth(text(it.label), true)) } + 30},${MenuFonts.textWidth(text(SettingsMessage.REGION_MENU_TITLE), true)},${MenuFonts.textWidth(text(SettingsMessage.REGION_MENU_HINT))},${MenuFonts.textWidth(text(SettingsMessage.REGION_CHOOSE_CONTINENT))}"
        Files.writeString(out.resolve("layout.csv"), layoutReport.joinToString("\n"))
        Files.writeString(
            out.resolve("sprites.csv"),
            MenuArt.sprites
                .filter { it.name.startsWith("v4_compact_") }
                .joinToString("\n") {
                    "${it.name},${it.index},${it.glyph(0).code.toString(16)},${it.width},${it.height}"
                },
        )
        val report = mutableListOf("locale,tab,card,titleLines,hintLines,textWidth,cardHeight")
        for ((locale, text) in texts) for (tab in SettingsMenu.Tab.entries) {
            val state = SettingsMenu.State(2, "eu", true, false, tab = tab)
            val canvas = SettingsRenderer.render(state, SettingsUiState(tab), metrics, text)
            val labels = canvas.elements.filterIsInstance<Element.Label>()
            val captions = labels.filter { it.y + MenuFonts.inkBounds(it.text, it.bold).y == 66 }
            assertEquals(SettingsMenu.Tab.entries.map { text(it.label) }, captions.map { it.text })
            assertTrue(
                captions.zipWithNext().all { (left, right) ->
                    left.x +
                        MenuFonts.inkBounds(left.text, left.bold).x +
                        MenuFonts.inkBounds(left.text, left.bold).width +
                        6 <= right.x + MenuFonts.inkBounds(right.text, right.bold).x
                }
            )
            assertTrue(
                captions.first().x >= 0 && captions.last().x + captions.last().width <= canvas.width
            )
            if (tab == SettingsMenu.Tab.REGION) {
                for (hint in
                    listOf(
                        SettingsMessage.REGION_MENU_HINT,
                        SettingsMessage.REGION_CHOOSE_CONTINENT,
                    )) assertTrue(
                    MenuFonts.textWidth(text(SettingsMessage.REGION_MENU_TITLE), true) +
                        9 +
                        MenuFonts.textWidth(text(hint)) <= 330,
                    "$locale region instruction must share the heading row",
                )
            }
            val heading = labels.single { it.text == text(SettingsMessage.SETTINGS_TITLE) }
            assertTrue(heading.bold && !heading.title)
            assertTrue(heading.width.toDouble() / canvas.width in 0.20..0.42)
            val headingInk = MenuFonts.inkBounds(heading.text, heading.bold)
            assertTrue(
                kotlin.math.abs(
                    heading.x + headingInk.x + headingInk.width / 2.0 -
                        (3 + (canvas.width - 7) / 2.0)
                ) <= .5
            )
            val page =
                if (tab == SettingsMenu.Tab.REGION)
                    metrics.copy(contentTop = SettingsRenderer.REGION_CARD_TOP)
                else metrics
            SettingsPresentation.cards(tab).forEachIndexed { index, card ->
                val bounds = SettingsLayout.cardBounds(index, page)
                val rowLabels =
                    labels.filter {
                        it.x == bounds.x + 36 && it.y in bounds.y until bounds.y + bounds.height
                    }
                assertTrue(rowLabels.any { it.bold && !it.title })
                assertTrue(rowLabels.size <= 3, "$locale/$tab: $rowLabels")
                assertTrue(
                    rowLabels.all {
                        it.y - MenuFonts.TEXT_TOP_OVERHANG >= bounds.y &&
                            it.y + 9 <= bounds.y + bounds.height
                    }
                )
                val switch =
                    canvas.elements.filterIsInstance<Element.Art>().singleOrNull {
                        it.sprite in listOf(MenuArt.toggleOn, MenuArt.toggleOff) &&
                            it.y in bounds.y until bounds.y + bounds.height
                    }
                switch?.let {
                    val value =
                        labels.single { label ->
                            label.x == it.x + 34 &&
                                label.y in bounds.y until bounds.y + bounds.height
                        }
                    assertEquals(bounds.x + bounds.width - 9, value.x + value.width)
                    assertTrue(rowLabels.all { label -> label.x + label.width <= it.x - 6 })
                }
                report +=
                    "$locale,$tab,$index,${rowLabels.count { it.bold }},${rowLabels.count { !it.bold }},${SettingsLayout.textWidth(card)},${bounds.height}"
            }
            ClientSim.assertWellFormed(canvas)
            ClientSim.assertNoCoveredText(canvas)
            ClientSim.assertHitsExact(canvas)
            ImageIO.write(
                nativePreview(canvas),
                "png",
                out.resolve("$locale-${tab.name.lowercase()}.png").toFile(),
            )
        }
        Files.writeString(out.resolve("geometry.csv"), report.joinToString("\n"))
        val icons = BufferedImage(MenuArt.v4Icons.size * 22, 22, BufferedImage.TYPE_INT_ARGB)
        val g = icons.createGraphics()
        g.color = Color(0xc6c6c6)
        g.fillRect(0, 0, icons.width, icons.height)
        MenuArt.v4Icons.values.forEachIndexed { index, sprite ->
            g.drawImage(MenuPack.image(sprite), index * 22 + 2, 2, 18, 18, null)
        }
        g.dispose()
        ImageIO.write(icons, "png", out.resolve("icons-actual18.png").toFile())
    }

    @Test
    fun `both switch states leave translated text clear of the right aligned group`() {
        val metrics = SettingsLayout.measure(texts)
        for ((locale, text) in texts) for (tab in
            SettingsMenu.Tab.entries.filter { it != SettingsMenu.Tab.REGION }) for (on in
            listOf(false, true)) {
            val state =
                SettingsMenu.State(
                    0,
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
            val labels = canvas.elements.filterIsInstance<Element.Label>()
            for (switch in
                canvas.elements.filterIsInstance<Element.Art>().filter {
                    it.sprite in listOf(MenuArt.toggleOn, MenuArt.toggleOff)
                }) {
                val card = (switch.y - metrics.contentTop) / (metrics.cardHeight + metrics.cardGap)
                val bounds = SettingsLayout.cardBounds(card, metrics)
                assertTrue(
                    labels
                        .filter {
                            it.x == bounds.x + 36 && it.y in bounds.y until bounds.y + bounds.height
                        }
                        .all { it.x + it.width + 6 <= switch.x },
                    "$locale/$tab/$on text overlaps its switch",
                )
            }
        }
    }

    @Test
    fun `synthetic long copy paints native text and tall foreground without later background erasure`() {
        val base = texts.getValue("de")
        val text: (SettingsMessage) -> String = { key ->
            if (
                key == SettingsMessage.SETTINGS_FRIEND_REQUESTS ||
                    key == SettingsMessage.SETTINGS_FRIEND_REQUESTS_HINT
            )
                "Éléphant über groß français español language detail repeated repeated repeated repeated repeated repeated"
            else base(key)
        }
        val metrics = SettingsLayout.measure(mapOf("long" to text))
        assertTrue(metrics.cardHeight > 45)
        for (tab in SettingsMenu.Tab.entries) {
            val canvas =
                SettingsRenderer.render(
                    SettingsMenu.State(
                        2,
                        "eu",
                        true,
                        true,
                        voiceStatus = VoiceStatus(true, "Équipe"),
                    ),
                    SettingsUiState(tab),
                    metrics,
                    text,
                )
            ClientSim.assertWellFormed(canvas)
            ClientSim.assertNoCoveredText(canvas)
            ClientSim.assertHitsExact(canvas)
            for (switch in
                canvas.elements.filterIsInstance<Element.Art>().filter {
                    it.sprite in listOf(MenuArt.toggleOn, MenuArt.toggleOff)
                }) {
                assertTrue(
                    canvas.elements.filterIsInstance<Element.Hit>().any { hit ->
                        hit.action != null &&
                            switch.x >= hit.x &&
                            switch.x + switch.sprite.width <= hit.x + hit.w &&
                            switch.y >= hit.y &&
                            switch.y + switch.sprite.height <= hit.y + hit.h
                    },
                    "Long-copy switch must remain inside its emitted hit area",
                )
            }
            val rendered = nativePreview(canvas)
            val foreground = BodyCanvas(canvas.width, canvas.lineCount * 9)
            foreground.elements +=
                canvas.elements.filter {
                    it is Element.Label ||
                        it is Element.Art &&
                            (it.sprite in MenuArt.v4Icons.values ||
                                it.sprite in listOf(MenuArt.toggleOn, MenuArt.toggleOff))
                }
            val expected = nativePreview(foreground)
            var pixels = 0
            for (y in SettingsRenderer.metrics.contentTop until rendered.height) for (x in
                0 until rendered.width) {
                val pixel = expected.getRGB(x, y)
                if (pixel ushr 24 == 255) {
                    assertEquals(pixel, rendered.getRGB(x, y), "Foreground erased at $x,$y")
                    pixels++
                }
            }
            assertTrue(pixels > 100, "Must compare real glyph and art pixels on $tab")
            val out = Path.of("build/task6-long-copy-${tab.name.lowercase()}.png")
            ImageIO.write(rendered, "png", out.toFile())
        }
    }

    /** Pinned Minecraft bitmap textures and provider ascent, with client-style bold overprint. */
    private fun nativePreview(canvas: BodyCanvas): BufferedImage {
        val result = BufferedImage(canvas.width, canvas.lineCount * 9, BufferedImage.TYPE_INT_ARGB)
        val g = result.createGraphics()
        val textures = VanillaFonts.providers.associate { it.file to VanillaFonts.texture(it) }
        for (line in 0 until canvas.lineCount) {
            for (element in
                canvas.elements
                    .filter { it.y / 9 == line }
                    .sortedBy { if (it is Element.Art) 0 else 1 }) when (element) {
                is Element.Art ->
                    g.drawImage(
                        MenuPack.image(element.sprite),
                        element.x,
                        element.y,
                        element.sprite.width,
                        element.sprite.height,
                        null,
                    )
                is Element.Label -> {
                    var x = element.x
                    for (ch in element.text) {
                        if (ch != ' ') {
                            val provider =
                                VanillaFonts.providers.first { p -> p.chars.any { ch in it } }
                            val row = provider.chars.indexOfFirst { ch in it }
                            val column = provider.chars[row].indexOf(ch)
                            val texture = textures.getValue(provider.file)
                            val cellWidth = texture.width / provider.chars[0].length
                            val cellHeight = texture.height / provider.chars.size
                            val scale = if (element.title) 2 else 1
                            val glyphWidth = cellWidth * provider.height / cellHeight * scale
                            val glyphHeight = provider.height * scale
                            val tinted =
                                BufferedImage(cellWidth, cellHeight, BufferedImage.TYPE_INT_ARGB)
                            for (gy in 0 until cellHeight) for (gx in 0 until cellWidth) {
                                val alpha =
                                    texture.getRGB(
                                        column * cellWidth + gx,
                                        row * cellHeight + gy,
                                    ) ushr 24
                                tinted.setRGB(gx, gy, (alpha shl 24) or element.color.value())
                            }
                            val y = element.y + (7 - provider.ascent) * scale
                            g.drawImage(tinted, x, y, glyphWidth, glyphHeight, null)
                            if (element.bold)
                                g.drawImage(tinted, x + 1, y, glyphWidth, glyphHeight, null)
                        }
                        x +=
                            if (element.title) MenuFonts.titleWidth(ch.toString(), element.bold)
                            else MenuFonts.textWidth(ch.toString(), element.bold)
                    }
                }
                is Element.Hit -> Unit
            }
        }
        g.dispose()
        return result
    }
}

package gg.grounds.player.settings

import gg.grounds.i18n.Translations
import gg.grounds.player.settings.SettingsMenu.Tab
import gg.grounds.player.settings.WorldMap.Continent
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.junit.jupiter.api.Test

class RegionTabTest {

    private val messages =
        Translations.forBundle(
            "gg.grounds.player.settings.messages",
            RegionTab::class.java.classLoader,
        )

    private val texts =
        listOf("en", "de", "fr", "es").associateWith {
            SettingsMenu.textFor(messages, Locale.forLanguageTag(it))
        }
    private val english = texts.getValue("en")

    private fun layout(
        region: String?,
        live: Set<String> = setOf("eu"),
        text: (SettingsMessage) -> String = english,
    ) = SettingsMenu.layout(SettingsMenu.State(0, region, true, true, Tab.REGION, live), text)

    private val stored = listOf(null, "xx") + Continent.entries.map { it.code }

    private val variants = texts.values.flatMap { text -> stored.map { layout(it, text = text) } }

    private val canvas = layout(null)

    /** The canvas pixel of a place on the map. */
    private fun at(lat: Double, lon: Double): Pair<Int, Int> =
        WorldMap.project(lat, lon).let { (x, y) ->
            9 + (x + 1) * 366 / 332 to SettingsRenderer.MAP_TOP + (y + 1) * 146 / 132
        }

    @Test
    fun `manual selection prompt keeps automatic checked and all six picks available in every locale`() {
        for (text in texts.values) {
            val state = SettingsMenu.State(0, null, true, true, Tab.REGION, emptySet())
            val choosing =
                SettingsRenderer.render(
                    state,
                    SettingsUiState(Tab.REGION, choosingManualRegion = true),
                    SettingsRenderer.metrics,
                    text,
                )
            val labels = choosing.elements.filterIsInstance<Element.Label>()
            assertEquals(
                text(SettingsMessage.REGION_CHOOSE_CONTINENT),
                labels.single { it.text == text(SettingsMessage.REGION_CHOOSE_CONTINENT) }.text,
                "Manual selection must replace the map instruction in the same row",
            )
            assertTrue(labels.filter { it.y in 81..107 }.all { it.x + it.width <= 375 })
            val hits = choosing.elements.filterIsInstance<Element.Hit>()
            assertTrue(hits.any { it.action == RegionTab.AUTOMATIC })
            assertEquals(
                RegionTab.PICKS.keys,
                hits.mapNotNull { it.action }.filter { it in RegionTab.PICKS }.toSet(),
            )
            assertTrue(
                choosing.elements.filterIsInstance<Element.Art>().any {
                    it.sprite == MenuArt.materialModeWideAutomatic
                }
            )
            ClientSim.assertWellFormed(choosing)
            ClientSim.assertNoCoveredText(choosing)
        }
    }

    @Test
    fun `language selection cue fits alongside every complete selected name`() {
        for (text in texts.values) for (language in SettingsMenu.LANGUAGES.indices) {
            val canvas = SettingsMenu.layout(SettingsMenu.State(language, null, true, true), text)
            val cue =
                canvas.elements.filterIsInstance<Element.Art>().firstOrNull {
                    it.sprite.name == "v4_language_chevron"
                }
            assertNotNull(cue, "Missing language selection chevron")
            val name =
                SettingsMenu.LANGUAGES[language].let {
                    if (it.code == null) text(SettingsMessage.SETTINGS_CLIENT_DEFAULT) else it.name
                }
            val label = canvas.elements.filterIsInstance<Element.Label>().first { it.text == name }
            assertTrue(label.x + label.width <= cue.x - 1, name)
            assertTrue(cue.x + cue.sprite.width <= 375)
        }
    }

    @Test
    fun `the map is the rasterised world, continents where they belong`() {
        assertEquals(WorldMap.WIDTH, WorldMap.rows.first().length)
        val continentAt = { lat: Double, lon: Double ->
            WorldMap.project(lat, lon).let { (x, y) -> WorldMap.at(x, y) }
        }
        assertEquals(Continent.EUROPE, continentAt(48.0, 10.0)) // southern Germany
        assertEquals(Continent.NORTH_AMERICA, continentAt(40.0, -100.0))
        assertEquals(Continent.SOUTH_AMERICA, continentAt(-10.0, -55.0))
        assertEquals(Continent.AFRICA, continentAt(5.0, 20.0))
        assertEquals(Continent.ASIA, continentAt(60.0, 100.0)) // Siberia, not Europe
        assertEquals(Continent.OCEANIA, continentAt(-25.0, 135.0))
        assertNull(continentAt(30.0, -40.0)) // mid-Atlantic
    }

    @Test
    fun `every continent with a datacentre can be picked`() {
        assertEquals(
            Continent.entries.filter { it.zones.isNotEmpty() }.toSet(),
            Continent.entries.filter { it.pickable }.toSet(),
        )
        assertEquals(
            setOf("na", "sa", "eu", "af", "as", "oc"),
            RegionTab.PICKS.values.map { it.code }.toSet(),
        )
        assertEquals(33, WorldMap.ZONES.size)
        assertEquals(WorldMap.ZONES.size, WorldMap.ZONES.map { it.code }.distinct().size)
    }

    @Test
    fun `clicking a continent picks it, South America and Africa too`() {
        val clickAt = { lat: Double, lon: Double ->
            at(lat, lon).let { (x, y) -> ClientSim.clickAt(canvas, x, y) }
        }
        assertEquals(RegionTab.pick(Continent.EUROPE), clickAt(48.0, 10.0))
        assertEquals(RegionTab.pick(Continent.NORTH_AMERICA), clickAt(40.0, -100.0))
        assertEquals(RegionTab.pick(Continent.OCEANIA), clickAt(-25.0, 135.0))
        assertEquals(RegionTab.pick(Continent.SOUTH_AMERICA), clickAt(-10.0, -55.0))
        assertEquals(RegionTab.pick(Continent.AFRICA), clickAt(5.0, 20.0))
    }

    /**
     * The shipped pack numbers its glyphs in declaration order. Every sprite it already has keeps
     * its index; the picked South America and Africa come after all of them.
     */
    @Test
    fun `newly pickable continents append glyphs instead of moving the shipped ones`() {
        val picked = MenuArt.landsPicked
        val first = WorldMap.Continent.FIRST_PICKS.map { picked.getValue(it).index }
        val later =
            listOf(Continent.SOUTH_AMERICA, Continent.AFRICA).map { picked.getValue(it).index }
        val cards = MenuArt.cards.values.maxOf { it.index }
        assertTrue(first.all { it < cards }, "first picks moved: $first")
        assertEquals(listOf(cards + 1, cards + 2), later.sorted())
        assertEquals(cards + 3, MenuArt.sprites.indexOfFirst { it.name.startsWith("v4_") })
    }

    @Test
    fun `the tooltip names the datacentres and says which region is live`() {
        val (x, y) = at(48.0, 10.0)
        val tip =
            PlainTextComponentSerializer.plainText().serialize(ClientSim.hoverAt(canvas, x, y)!!)
        assertTrue(tip.filterNot { it in '\uE000'..'\uF8FF' }.startsWith("Europe"), tip)
        assertTrue("Frankfurt" in tip && "Warsaw" in tip, tip)
        assertTrue("Servers online now" in tip, tip)
    }

    @Test
    fun `the picked continent no longer clicks, and automatic offers itself back`() {
        val picked = layout("eu", emptySet())
        val (x, y) = at(48.0, 10.0)
        assertNull(ClientSim.clickAt(picked, x, y))
        val rowX = SettingsMenu.X + 220
        assertEquals(
            RegionTab.AUTOMATIC,
            ClientSim.clickAt(picked, rowX, SettingsRenderer.REGION_CARD_TOP + 17),
            "automatic row clicks while a region is set",
        )
        assertNull(
            ClientSim.clickAt(canvas, rowX, SettingsRenderer.REGION_CARD_TOP + 17),
            "and not while it is already automatic",
        )
    }

    @Test
    fun `the region tab is on the rail, whichever tab is open`() {
        for (tab in Tab.entries) {
            val state = SettingsMenu.State(0, null, true, true, tab)
            val hits = SettingsMenu.layout(state, english).elements.filterIsInstance<Element.Hit>()
            assertNotNull(hits.firstOrNull { it.action == Tab.REGION.key }, "$tab")
            assertEquals(
                tab == Tab.REGION,
                hits.any { it.action == RegionTab.pick(Continent.EUROPE) },
                "$tab: the map belongs to the region tab only",
            )
        }
    }

    @Test
    fun `lines are well formed for every state`() = variants.forEach(ClientSim::assertWellFormed)

    @Test fun `every hit is exact`() = variants.forEach(ClientSim::assertHitsExact)

    @Test fun `no label is painted over`() = variants.forEach(ClientSim::assertNoCoveredText)

    @Test
    fun `region value and permanent mode names remain separate in all languages`() {
        for (c in variants) {
            val labels = c.elements.filterIsInstance<Element.Label>()
            val modes =
                labels
                    .filter {
                        it.y in
                            SettingsRenderer.REGION_CARD_TOP + 24 until
                                SettingsRenderer.REGION_CARD_TOP +
                                    SettingsRenderer.metrics.cardHeight - 5 && it.x >= 171
                    }
                    .sortedBy { it.x }
            assertEquals(2, modes.size)
            modes.forEachIndexed { index, label ->
                assertTrue(label.x >= 171 + index * 99)
                assertTrue(label.x + label.width <= 171 + (index + 1) * 99)
                assertTrue(
                    label.y + 8 <=
                        SettingsRenderer.REGION_CARD_TOP + SettingsRenderer.metrics.cardHeight - 5
                )
            }
            assertTrue(modes[0].x + modes[0].width <= modes[1].x)
            assertTrue(modes[1].x + modes[1].width <= 375)
            assertEquals(
                1,
                c.elements.filterIsInstance<Element.Art>().count {
                    it.sprite == MenuArt.materialModeCheckDark
                },
            )
        }
    }

    @Test
    fun `the region hint shares the compact heading row without overlap`() {
        for ((language, text) in texts) {
            val c = layout(null, text = text)
            val hint =
                c.elements.filterIsInstance<Element.Label>().single {
                    it.text == text(SettingsMessage.REGION_MENU_HINT)
                }
            assertTrue(
                kotlin.math.abs(
                    hint.y + MenuFonts.inkBounds(hint.text).let { it.y + it.height / 2.0 } - 94.5
                ) <= .5,
                language,
            )
            val heading =
                c.elements.filterIsInstance<Element.Label>().single {
                    it.text == text(SettingsMessage.REGION_MENU_TITLE)
                }
            assertTrue(
                kotlin.math.abs(
                    heading.y +
                        MenuFonts.roleInk(heading.text, MenuFonts.Role.SECTION, true).let {
                            it.y + it.height / 2.0
                        } - 94.5
                ) <= .5
            )
            assertTrue(heading.x + heading.width + 9 <= hint.x)
            assertTrue(hint.x >= SettingsMenu.X + 12)
            assertTrue(hint.x + hint.width <= 375)
        }
    }

    @Test
    fun `name tags stay on the map, clear of each other and of the datacentre dots`() {
        val dots =
            WorldMap.ZONES.map { WorldMap.project(it.lat, it.lon) }
                .distinct()
                .map { (zx, zy) ->
                    listOf(SettingsMenu.X + zx - 1, SettingsRenderer.MAP_TOP + zy - 1, 3, 3)
                }
        for ((language, text) in texts) {
            val tags =
                Continent.entries.map { continent ->
                    RegionTab.tagBox(
                            SettingsMenu.X,
                            continent,
                            text(continent.title),
                            SettingsRenderer.MAP_TOP,
                        )
                        .let { (left, top, width) -> listOf(left, top, width, MenuArt.PILL_H) }
                }
            val overlaps = { a: List<Int>, b: List<Int> ->
                a[0] < b[0] + b[2] && b[0] < a[0] + a[2] && a[1] < b[1] + b[3] && b[1] < a[1] + a[3]
            }
            tags.forEachIndexed { i, tag ->
                assertTrue(
                    tag[0] >= SettingsMenu.X && tag[0] + tag[2] <= 375,
                    "$language: tag $i leaves the map",
                )
                assertTrue(dots.none { overlaps(tag, it) }, "$language: tag $i covers a datacentre")
                tags.drop(i + 1).forEach {
                    assertFalse(overlaps(tag, it), "$language: tags overlap")
                }
            }
        }
    }

    @Test
    fun `the hover card shows the silhouette and gives it room`() {
        for (continent in Continent.entries) {
            val card = RegionTab.card(continent, null, emptySet(), english)
            val glyph = MenuArt.cards.getValue(continent).glyph(0).toString()
            val plain = PlainTextComponentSerializer.plainText().serialize(card)
            assertTrue(plain.startsWith(glyph), "${continent.name}: no silhouette")
            val lines = plain.count { it == '\n' } + 1
            assertTrue(
                lines * 10 >= MenuArt.cards.getValue(continent).height,
                "${continent.name}: $lines lines cannot hold the silhouette",
            )
        }
    }

    @Test
    fun `the settings width fits and full height scrolls rather than shrinking cards`() {
        // 480 x 270 GUI px, minus the dialog's margins, title bar and button row
        assertTrue(canvas.width <= 480 - 2 * 16, "${canvas.width} px wide")
        assertTrue(canvas.lineCount * 9 > 270 - 75)
    }

    @Test
    fun `every region text exists in every language`() {
        for ((language, text) in texts) {
            for (key in SettingsMessage.entries.filter { it.id.startsWith("region.menu.") }) {
                assertFalse(text(key).isBlank(), "$language: ${key.id} is empty")
            }
        }
    }

    /** `build/region-preview.png`: the art as placed (no text), for eyeballing the tab. */
    @Test
    fun `writes a preview`() {
        // 3x, with labels in an approximate font: enough to judge the layout, not the glyphs
        val s = 3
        val c = layout("eu", emptySet(), texts.getValue("de"))
        val image = BufferedImage(c.width * s, MenuArt.TAB_H * s, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        // Labels need a system font, which a CI runner may not have ("Fontconfig head is null");
        // without one the preview shows the art alone.
        val withLabels =
            runCatching {
                    g.font = java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.BOLD, 8 * s)
                    g.fontMetrics
                }
                .isSuccess
        for (e in c.elements.sortedBy { if (it is Element.Label) 1 else 0 }) {
            when (e) {
                is Element.Art -> {
                    val sprite = MenuPack.image(e.sprite)
                    g.drawImage(sprite, e.x * s, e.y * s, sprite.width * s, sprite.height * s, null)
                }
                is Element.Label ->
                    if (withLabels) {
                        g.color = java.awt.Color(e.color.value())
                        g.drawString(e.text, e.x * s, (e.y + 7) * s)
                    }
                is Element.Hit -> Unit
            }
        }
        g.dispose()
        val out = Path.of("build/region-preview.png")
        Files.createDirectories(out.parent)
        ImageIO.write(image, "png", out.toFile())
    }
}

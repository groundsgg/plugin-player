package gg.grounds.player.settings

import gg.grounds.i18n.Translations
import java.util.Locale
import kotlin.math.abs
import kotlin.test.*
import org.junit.jupiter.api.Test

class SquareSectionHierarchyTest {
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
    fun `visible buttons are squares with matching hit cells with four pixel icon padding`() {
        val canvas =
            SettingsRenderer.render(
                SettingsMenu.State(2, "eu", true, false),
                SettingsUiState(SettingsMenu.Tab.GENERAL),
                SettingsRenderer.metrics,
                texts.getValue("de"),
            )
        val hits =
            canvas.elements.filterIsInstance<Element.Hit>().filter { hit ->
                hit.outlined && SettingsMenu.Tab.entries.any { it.key == hit.action }
            }
        for (hit in hits) {
            val art =
                canvas.elements.filterIsInstance<Element.Art>().single {
                    it.x in hit.x..hit.x + 4 &&
                        it.y in hit.y..hit.y + 4 &&
                        it.sprite.width in 27..36
                }
            assertEquals(28, art.sprite.width)
            assertEquals(28, art.sprite.height)
            if (hit.action == SettingsMenu.Tab.GENERAL.key) {
                val pixel = MenuPack.image(art.sprite).getRGB(14, 14)
                assertTrue(
                    (pixel shr 16 and 255) > 190 && (pixel and 255) < 100,
                    "Selected material stays gold",
                )
            }
            assertEquals(28, hit.w)
            assertEquals(28, hit.h)
            assertEquals(hit.x + 14.0, art.x + 14.0)
            assertEquals(hit.y + 14.0, art.y + 14.0)
            val icon =
                canvas.elements.filterIsInstance<Element.Art>().single {
                    it.x == hit.x + 4 && it.y == hit.y + 4
                }
            assertEquals(4, icon.x - art.x)
            assertEquals(4, icon.y - art.y)
        }
        ClientSim.assertWellFormed(canvas)
        ClientSim.assertHitsExact(canvas)
    }

    @Test
    fun `left aligned section uses a larger appended native role and shares the heading row midpoint`() {
        assertEquals(
            listOf("HEADER", "LABEL", "HINT"),
            MenuFonts.Role.entries.take(3).map { it.name },
        )
        for (text in texts.values) for (tab in SettingsMenu.Tab.entries) {
            val canvas =
                SettingsRenderer.render(
                    SettingsMenu.State(2, "eu", true, false),
                    SettingsUiState(tab),
                    SettingsRenderer.metrics,
                    text,
                )
            val title =
                text(
                    if (tab == SettingsMenu.Tab.REGION) SettingsMessage.REGION_MENU_TITLE
                    else tab.label
                )
            val heading =
                canvas.elements.filterIsInstance<Element.Label>().single {
                    it.text == title && it.x == 13
                }
            assertEquals("SECTION", heading.role?.name)
            val role = assertNotNull(heading.role)
            assertEquals(10, role.size)
            assertTrue(heading.bold)
            val ink = MenuFonts.roleInk(heading.text, role, true)
            assertTrue(abs(heading.y + ink.y + ink.height / 2.0 - 94.5) <= .5)
            val source = "Sprache Éléphant"
            assertTrue(
                MenuFonts.roleInk(source, role, true).height >
                    MenuFonts.roleInk(source, MenuFonts.Role.LABEL, true).height
            )
            if (tab == SettingsMenu.Tab.REGION) {
                val hint =
                    canvas.elements.filterIsInstance<Element.Label>().single {
                        it.text == text(SettingsMessage.REGION_MENU_HINT)
                    }
                val hi = MenuFonts.inkBounds(hint.text)
                assertTrue(abs(hint.y + hi.y + hi.height / 2.0 - 94.5) <= .5)
                assertTrue(heading.x + ink.x + ink.width + 9 <= hint.x - 12)
            }
        }
    }

    @Test
    fun `native role sheet measures source ink and checks hierarchy without CSS assumptions`() {
        val sample = "Allgemein Sprache Éléphant"
        val rows =
            listOf(
                Triple(MenuFonts.Role.HEADER, false, "Dialog12 regular"),
                Triple(MenuFonts.Role.SECTION, true, "Section10 bold"),
                Triple(MenuFonts.Role.LABEL, true, "Card9 bold"),
                Triple(MenuFonts.Role.HINT, false, "Hint8 regular"),
            )
        val canvas = BodyCanvas(560, 180)
        val report = mutableListOf("role,size,bold,inkX,inkY,inkWidth,inkHeight,advance")
        for ((index, row) in rows.withIndex()) {
            val ink = MenuFonts.roleInk(sample, row.first, row.second)
            canvas.label(row.third, 12, index * 36 + 14, shadow = false)
            canvas.label(
                sample,
                180,
                index * 36 + (36 - ink.height) / 2 - ink.y,
                shadow = false,
                bold = row.second,
                role = row.first,
            )
            report +=
                "${row.first},${row.first.size},${row.second},${ink.x},${ink.y},${ink.width},${ink.height},${MenuFonts.roleWidth(sample,row.first,row.second)}"
        }
        canvas.label("Status Control8 native", 12, 158, shadow = false)
        canvas.centeredLabel(sample, UiRect(180, 144, 370, 36))
        val image = ConceptCompositionPreviewTest().nativePreview(canvas)
        for ((index, row) in rows.withIndex()) {
            val ys =
                (index * 36 until (index + 1) * 36).filter { y ->
                    (180 until 560).any { x -> image.getRGB(x, y) ushr 24 > 0 }
                }
            assertEquals(
                MenuFonts.roleInk(sample, row.first, row.second).height,
                ys.last() - ys.first() + 1,
            )
        }
        val heights = rows.map { MenuFonts.roleInk(sample, it.first, it.second).height }
        assertTrue(heights[0] > heights[1] && heights[1] > heights[2] && heights[2] >= heights[3])
        val out = java.nio.file.Path.of("build/typography-square06")
        java.nio.file.Files.createDirectories(out)
        val sheet =
            java.awt.image.BufferedImage(560, 180, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        sheet.createGraphics().apply {
            color = java.awt.Color(0x606060)
            fillRect(0, 0, 560, 180)
            drawImage(image, 0, 0, null)
            dispose()
        }
        javax.imageio.ImageIO.write(sheet, "png", out.resolve("native-role-sheet.png").toFile())
        java.nio.file.Files.writeString(
            out.resolve("source-ink-roles.csv"),
            report.joinToString("\n"),
        )
        assertEquals(54, SettingsRenderer.metrics.cardHeight)
        assertEquals(96, SettingsLayout.READ_ONLY_WIDTH)
    }

    @Test
    fun `every section glyph advance and ink box matches pinned native rasterization`() {
        val role = MenuFonts.Role.entries.single { it.name == "SECTION" }
        for (cp in MenuFonts.LABEL_RANGE.filter(MenuFonts::hasGlyph)) {
            val value = cp.toChar().toString()
            assertEquals(
                ClientSim.roleAdvance(cp.toChar(), role),
                MenuFonts.roleWidth(value, role),
                "advance U+${cp.toString(16)}",
            )
            val canvas = BodyCanvas(80, 54).label(value, 16, 16, shadow = false, role = role)
            val image = ConceptCompositionPreviewTest().nativePreview(canvas)
            val points =
                (0 until image.height).flatMap { y ->
                    (0 until image.width)
                        .filter { x -> image.getRGB(x, y) ushr 24 > 0 }
                        .map { x -> x to y }
                }
            val ink = MenuFonts.roleInk(value, role)
            if (points.isEmpty()) assertEquals(0, ink.height)
            else {
                assertEquals(16 + ink.x, points.minOf { it.first }, "left U+${cp.toString(16)}")
                assertEquals(16 + ink.y, points.minOf { it.second }, "top U+${cp.toString(16)}")
                assertEquals(
                    ink.width,
                    points.maxOf { it.first } - points.minOf { it.first } + 1,
                    "width U+${cp.toString(16)}",
                )
                assertEquals(
                    ink.height,
                    points.maxOf { it.second } - points.minOf { it.second } + 1,
                    "height U+${cp.toString(16)}",
                )
            }
        }
    }
}

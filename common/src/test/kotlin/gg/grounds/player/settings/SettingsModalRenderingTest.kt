package gg.grounds.player.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import net.kyori.adventure.key.Key

class SettingsModalRenderingTest {
    @Test
    fun `modal retains complete accented backdrop ink before foreground painting`() {
        val canvas = BodyCanvas(240, 72)
        canvas.label("Région", 60, 27, title = true)
        canvas.modal(50, 18, 140, 9) { label("Popup", 55, 18) }
        val text = ClientSim.lines(canvas.render()).flatten().joinToString("") { it.ch.toString() }
        assertTrue("Région" in text)
    }

    @Test
    fun `modal paints complete backdrop first and emits only popup hits within its bounds`() {
        val backgroundAction = Key.key("grounds", "settings/background")
        val leftAction = Key.key("grounds", "settings/popup/left")
        val rightAction = Key.key("grounds", "settings/popup/right")
        val canvas = BodyCanvas(300, 72)
        canvas.label("BACKGROUND_TEXT", 82, 27)
        canvas.label("CROSS_LINE_TEXT", 82, 11)
        canvas.art(MenuArt.row, 80, 9)
        canvas.hit(0, 27, 300, 9, backgroundAction)
        canvas.modal(80, 18, 140, 36) {
            label("Popup", 92, 18)
            hit(88, 36, 44, 9, leftAction)
            hit(168, 36, 44, 9, rightAction)
        }

        val renderedText =
            ClientSim.lines(canvas.render()).flatten().joinToString("") { it.ch.toString() }
        assertTrue(
            "BACKGROUND_TEXT" in renderedText,
            "Complete backdrop must survive partial overlaps",
        )
        assertTrue(
            "CROSS_LINE_TEXT" in renderedText,
            "Cross-line glyphs belong to the first painter pass",
        )
        assertTrue(
            MenuArt.row.glyph(0).toString() in renderedText,
            "Source artwork remains complete behind foreground pixels",
        )
        assertTrue("Popup" in renderedText)
        assertEquals(leftAction, ClientSim.clickAt(canvas, 88, 36), "popup left edge")
        assertEquals(leftAction, ClientSim.clickAt(canvas, 131, 40), "popup left hit")
        assertEquals(null, ClientSim.clickAt(canvas, 150, 40), "popup gap")
        assertEquals(rightAction, ClientSim.clickAt(canvas, 211, 40), "popup right edge")
        assertEquals(null, ClientSim.clickAt(canvas, 220, 40), "outside popup edge")
        assertEquals(null, ClientSim.clickAt(canvas, 100, 54), "background below popup")
        assertEquals(null, ClientSim.clickAt(canvas, 40, 22), "background outside popup")
        assertFalse(
            ClientSim.lines(canvas.render()).flatten().any { it.click == backgroundAction },
            "Background hit events must never be emitted while a modal is active",
        )
    }

    @Test
    fun `mask metrics cover every supported 26 point 3 vanilla bitmap provider`() {
        val providers =
            VanillaFonts.providers.filter { provider ->
                provider.chars.any { row ->
                    row.codePoints().anyMatch { it in MenuFonts.LABEL_RANGE }
                }
            }
        val topOverhang = providers.maxOf { maxOf(0, it.ascent - 7) }
        val bottomOverhang = providers.maxOf { maxOf(0, 7 - it.ascent + it.height - 8) }

        assertTrue(MenuFonts.TEXT_TOP_OVERHANG >= topOverhang)
        assertTrue(MenuFonts.TEXT_BOTTOM_OVERHANG >= bottomOverhang)
        assertTrue(MenuFonts.TITLE_GLYPH_HEIGHT >= 16)
    }

    @Test
    fun `modal retains complete backdrop text and shadow geometry at its right edge`() {
        val canvas = BodyCanvas(240, 54)
        val normal = "normal"
        val title = "TITLE"
        val normalX = 100 - MenuFonts.textWidth(normal)
        val titleX = 100 - MenuFonts.titleWidth(title)
        canvas.label(normal, normalX, 9)
        canvas.label(title, titleX, 18, title = true)
        canvas.modal(100, 18, 100, 18) { label("Popup", 110, 18) }

        val emitted =
            ClientSim.lines(canvas.render()).flatten().joinToString("") { it.ch.toString() }
        assertTrue(normal in emitted, "Backdrop text is retained for pixel-level occlusion")
        assertTrue(title in emitted, "Backdrop title is retained for pixel-level occlusion")
        assertTrue("Popup" in emitted)
    }

    @Test
    fun `modal rejects vertical bounds that cannot represent exact client hit rows`() {
        val canvas = BodyCanvas(200, 36)

        assertFailsWith<IllegalArgumentException> {
            canvas.modal(20, 10, 100, 18) { hit(20, 9, 20, 9, Key.key("grounds", "popup")) }
        }
        assertFailsWith<IllegalArgumentException> {
            canvas.modal(20, 9, 100, 10) { hit(20, 9, 20, 9, Key.key("grounds", "popup")) }
        }
    }

    @Test
    fun `popup art and title draw after complete backdrop visuals`() {
        val canvas = BodyCanvas(240, 54)
        canvas.label("background title", 100, 0, title = true)
        canvas.modal(90, 9, 120, 27) {
            label("Popup title", 100, 9, title = true)
            art(MenuArt.row, 90, 27)
        }

        val rendered = canvas.render()
        val glyphs = ClientSim.lines(rendered).flatten().map { it.ch }.toSet()
        assertTrue('b' in glyphs && 'a' in glyphs && 'c' in glyphs && 'k' in glyphs)
        assertTrue('P' in glyphs)
        assertTrue(MenuArt.row.glyph(0) in glyphs)
    }

    @Test
    fun `modal suppresses background hover while preserving popup hover`() {
        val backgroundHover = net.kyori.adventure.text.Component.text("background")
        val popupHover = net.kyori.adventure.text.Component.text("popup")
        val canvas = BodyCanvas(240, 54)
        canvas.hit(0, 18, 240, 9, null, backgroundHover)
        canvas.modal(60, 9, 120, 36) { hit(80, 18, 40, 9, null, popupHover) }

        assertEquals(popupHover, ClientSim.hoverAt(canvas, 100, 22))
        assertEquals(null, ClientSim.hoverAt(canvas, 150, 22), "popup gap has no tooltip")
        assertEquals(null, ClientSim.hoverAt(canvas, 40, 22), "background tooltip is masked")
    }
}

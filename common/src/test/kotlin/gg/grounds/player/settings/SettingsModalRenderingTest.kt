package gg.grounds.player.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import net.kyori.adventure.key.Key

class SettingsModalRenderingTest {
    @Test
    fun `modal masks background text and emits only popup hits within its bounds`() {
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
        assertFalse(
            "BACKGROUND_TEXT" in renderedText,
            "Occluded background text must not be emitted",
        )
        assertFalse(
            "CROSS_LINE_TEXT" in renderedText,
            "A label starting above the popup must be omitted too",
        )
        assertFalse(
            MenuArt.row.glyph(0).toString() in renderedText,
            "Occluded art must not be emitted",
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

package gg.grounds.player.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SettingsLayoutTest {
    @Test
    fun `height follows card count and every hit starts on the nine pixel grid`() {
        val metrics = SettingsLayout.measure(emptyMap())
        for (count in listOf(1, 2, 3, 6)) {
            assertEquals(
                117 + count * metrics.cardHeight + (count - 1) * metrics.cardGap + 9,
                SettingsLayout.height(count, metrics),
            )
            val bounds = (0 until count).map { SettingsLayout.cardBounds(it, metrics) }
            assertTrue(bounds.all { it.y % 9 == 0 && it.height % 9 == 0 })
            val columns = SettingsLayout.columns(0, metrics)
            assertTrue(columns.icon.x + columns.icon.width < columns.text.x)
            assertTrue(columns.text.x + columns.text.width < columns.value.x)
            assertTrue(columns.value.x + columns.value.width < columns.control.x)
            assertEquals(
                bounds.first().height + (count - 1) * (metrics.cardHeight + metrics.cardGap),
                bounds.last().y - bounds.first().y + bounds.last().height,
            )
        }
        assertEquals(45, metrics.cardHeight)
    }
}

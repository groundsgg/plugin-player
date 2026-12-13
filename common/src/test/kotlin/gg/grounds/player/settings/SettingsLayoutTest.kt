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
                108 + count * metrics.cardHeight + (count - 1) * metrics.cardGap + 9,
                SettingsLayout.height(count, metrics),
            )
            val bounds = (0 until count).map { SettingsLayout.cardBounds(it, metrics) }
            assertTrue(bounds.all { it.y % 9 == 0 && it.height % 9 == 0 })
            val columns = (0 until count).map { SettingsLayout.columns(it, metrics) }
            assertTrue(columns.all { it.control.y % 9 == 0 && it.control.height % 9 == 0 })
            assertTrue(columns.all { it.control.height == metrics.cardHeight })
            val firstColumns = columns.first()
            assertTrue(firstColumns.icon.x + firstColumns.icon.width < firstColumns.text.x)
            assertTrue(firstColumns.text.x + firstColumns.text.width <= firstColumns.control.x)
            // Read-only value and writable control occupy alternative right-hand surfaces.
            assertTrue(firstColumns.value.x >= firstColumns.text.x)
            assertTrue(
                firstColumns.value.x + firstColumns.value.width <=
                    bounds.first().x + bounds.first().width
            )
            assertEquals(
                bounds.first().height + (count - 1) * (metrics.cardHeight + metrics.cardGap),
                bounds.last().y - bounds.first().y + bounds.last().height,
            )
        }
        assertEquals(36, metrics.cardHeight)
    }

    @Test
    fun `height includes all wrapped title and hint lines including region`() {
        val manyLines = List(20) { "xxxxxxxxxxxx" }.joinToString(" ")
        val metrics =
            SettingsLayout.measure(
                mapOf(
                    "long-card" to
                        { message ->
                            when (message) {
                                SettingsMessage.SETTINGS_REGION -> manyLines
                                SettingsMessage.SETTINGS_REGION_HINT -> manyLines
                                else -> ""
                            }
                        }
                )
            )

        assertTrue(metrics.cardHeight >= 180)
    }
}

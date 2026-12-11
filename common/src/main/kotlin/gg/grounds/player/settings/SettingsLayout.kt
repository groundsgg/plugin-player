package gg.grounds.player.settings

internal data class UiRect(val x: Int, val y: Int, val width: Int, val height: Int)

internal data class SettingsCardColumns(
    val icon: UiRect,
    val text: UiRect,
    val value: UiRect,
    val control: UiRect,
)

internal data class MenuMetrics(
    val cardWidth: Int,
    val cardHeight: Int,
    val cardGap: Int,
    val contentTop: Int,
    val canvasWidth: Int,
)

/** Shared logical dimensions for every Settings page. */
internal object SettingsLayout {
    private const val CARD_X = 13
    private const val BASE_CARD_HEIGHT = 45
    private const val CARD_GAP = 9
    private const val CONTENT_TOP = 117
    private const val CANVAS_WIDTH = 356
    private const val TEXT_COLUMN_WIDTH = 160

    /**
     * Computes text wrapping locally from the shipped menu font metrics; the result can be cached.
     */
    fun measure(texts: Map<String, (SettingsMessage) -> String>): MenuMetrics {
        val keys =
            listOf(
                SettingsMessage.SETTINGS_LANGUAGE,
                SettingsMessage.SETTINGS_LANGUAGE_HINT,
                SettingsMessage.SETTINGS_FRIEND_REQUESTS,
                SettingsMessage.SETTINGS_FRIEND_REQUESTS_HINT,
                SettingsMessage.SETTINGS_PRIVATE_MESSAGES,
                SettingsMessage.SETTINGS_PRIVATE_MESSAGES_HINT,
                SettingsMessage.SETTINGS_PARTY_INVITES,
                SettingsMessage.SETTINGS_PARTY_INVITES_HINT,
                SettingsMessage.SETTINGS_GLOBAL_CHAT,
                SettingsMessage.SETTINGS_GLOBAL_CHAT_HINT,
                SettingsMessage.SETTINGS_PARTY_VOICE,
                SettingsMessage.SETTINGS_PARTY_VOICE_HINT,
                SettingsMessage.SETTINGS_VOICE_HINTS,
                SettingsMessage.SETTINGS_VOICE_HINTS_HINT,
                SettingsMessage.SETTINGS_VOICE,
                SettingsMessage.SETTINGS_VOICE_HINT,
                SettingsMessage.SETTINGS_MENTION_SOUND,
                SettingsMessage.SETTINGS_MENTION_SOUND_HINT,
                SettingsMessage.SETTINGS_CHAT_FILTER,
                SettingsMessage.SETTINGS_CHAT_FILTER_HINT,
                SettingsMessage.SETTINGS_FRIEND_ALERTS,
                SettingsMessage.SETTINGS_FRIEND_ALERTS_HINT,
                SettingsMessage.SETTINGS_MATCH_SOUND,
                SettingsMessage.SETTINGS_MATCH_SOUND_HINT,
                SettingsMessage.SETTINGS_SIDEBAR,
                SettingsMessage.SETTINGS_SIDEBAR_HINT,
                SettingsMessage.SETTINGS_PARTICLES,
                SettingsMessage.SETTINGS_PARTICLES_HINT,
                SettingsMessage.SETTINGS_AUTO_REQUEUE,
                SettingsMessage.SETTINGS_AUTO_REQUEUE_HINT,
            )
        val lines =
            texts.values.maxOfOrNull { text ->
                keys.maxOf { message -> wrappedLines(text(message)) }
            } ?: 1
        val height =
            maxOf(BASE_CARD_HEIGHT, 27 + (lines - 2).coerceAtLeast(0) * MenuFonts.LINE_HEIGHT)
        return MenuMetrics(WorldMap.WIDTH, roundToGrid(height), CARD_GAP, CONTENT_TOP, CANVAS_WIDTH)
    }

    fun cardBounds(index: Int, metrics: MenuMetrics): UiRect {
        require(index >= 0) { "card index must be non-negative" }
        return UiRect(
            CARD_X,
            metrics.contentTop + index * (metrics.cardHeight + metrics.cardGap),
            metrics.cardWidth,
            metrics.cardHeight,
        )
    }

    fun columns(index: Int, metrics: MenuMetrics): SettingsCardColumns {
        val card = cardBounds(index, metrics)
        return SettingsCardColumns(
            icon = UiRect(card.x + 9, card.y + (card.height - 18) / 2, 18, 18),
            text = UiRect(card.x + 36, card.y, 160, card.height),
            value = UiRect(card.x + 205, card.y, 79, card.height),
            control =
                UiRect(card.x + metrics.cardWidth - 37, card.y + (card.height - 18) / 2, 28, 18),
        )
    }

    fun height(cardCount: Int, metrics: MenuMetrics): Int {
        require(cardCount >= 0) { "card count must be non-negative" }
        return metrics.contentTop +
            cardCount * metrics.cardHeight +
            maxOf(0, cardCount - 1) * metrics.cardGap +
            9
    }

    private fun wrappedLines(value: String): Int {
        if (value.isBlank()) return 1
        var lineWidth = 0
        var lines = 1
        for (word in value.split(Regex("\\s+"))) {
            val width = safeTextWidth(word)
            if (lineWidth > 0 && lineWidth + 4 + width > TEXT_COLUMN_WIDTH) {
                lines++
                lineWidth = width
            } else {
                lineWidth += (if (lineWidth == 0) 0 else 4) + width
            }
        }
        return lines
    }

    private fun safeTextWidth(value: String): Int =
        runCatching { MenuFonts.textWidth(value) }
            .getOrElse { value.codePointCount(0, value.length) * 8 }

    private fun roundToGrid(value: Int): Int = ((value + 8) / 9) * 9
}

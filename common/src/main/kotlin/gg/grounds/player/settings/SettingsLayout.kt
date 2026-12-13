package gg.grounds.player.settings

internal data class UiRect(val x: Int, val y: Int, val width: Int, val height: Int)

internal data class SettingsCardColumns(
    val icon: UiRect,
    val text: UiRect,
    val value: UiRect,
    /** Grid-aligned 28×27 hitbox; center the visible 28×14 switch inside it. */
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
    private const val CARD_X = 6
    private const val BASE_CARD_HEIGHT = 36
    private const val CARD_GAP = 0
    private const val CONTENT_TOP = 108
    private const val CANVAS_WIDTH = 384
    private const val TEXT_COLUMN_WIDTH = 238

    /**
     * Computes text wrapping locally from the shipped menu font metrics; the result can be cached.
     */
    fun measure(texts: Map<String, (SettingsMessage) -> String>): MenuMetrics {
        val cards = SettingsMenu.Tab.entries.flatMap(SettingsPresentation::cards)
        val lines =
            texts.values.maxOfOrNull { text ->
                cards.maxOf { card ->
                    wrappedLines(text(card.title), textWidth(card), true) +
                        wrappedLines(
                            text(SettingsPresentation.compactHint(card)),
                            textWidth(card),
                            role = MenuFonts.Role.HINT,
                        )
                }
            } ?: 2
        val height = maxOf(BASE_CARD_HEIGHT, 9 + lines * MenuFonts.LINE_HEIGHT)
        // Long-copy cards use two safe text rows per opaque 27px background band.
        val sharedHeight = if (height > 45) ((lines + 1) / 2) * 27 else roundToGrid(height)
        return MenuMetrics(372, sharedHeight, CARD_GAP, CONTENT_TOP, CANVAS_WIDTH)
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
            icon = UiRect(card.x + 8, card.y + (card.height - 5 - 24) / 2, 24, 24),
            text = UiRect(card.x + 37, card.y, TEXT_COLUMN_WIDTH, card.height),
            value = UiRect(card.x + 271, card.y, 50, card.height),
            control =
                UiRect(
                    card.x + metrics.cardWidth - 93,
                    snapToGrid(card.y + (card.height - 27) / 2),
                    28,
                    27,
                ),
        )
    }

    fun height(cardCount: Int, metrics: MenuMetrics): Int {
        require(cardCount >= 0) { "card count must be non-negative" }
        return metrics.contentTop +
            cardCount * metrics.cardHeight +
            maxOf(0, cardCount - 1) * metrics.cardGap +
            9
    }

    internal fun textWidth(card: SettingsCard): Int =
        when {
            card is SettingsCard.LanguageChoice -> 224
            card.title == SettingsMessage.SETTINGS_REGION -> 155
            else -> TEXT_COLUMN_WIDTH
        }

    private fun wrappedLines(
        value: String,
        widthLimit: Int,
        bold: Boolean = false,
        role: MenuFonts.Role = MenuFonts.Role.LABEL,
    ): Int {
        if (value.isBlank()) return 1
        var lineWidth = 0
        var lines = 1
        for (word in value.split(Regex("\\s+"))) {
            val width = MenuFonts.roleWidth(word, role, bold)
            if (lineWidth > 0 && lineWidth + (if (bold) 5 else 4) + width > widthLimit) {
                lines++
                lineWidth = width
            } else {
                lineWidth += (if (lineWidth == 0) 0 else if (bold) 5 else 4) + width
            }
        }
        return lines
    }

    private fun safeTextWidth(value: String, bold: Boolean): Int =
        runCatching { MenuFonts.textWidth(value, bold) }
            .getOrElse { value.codePointCount(0, value.length) * 8 }

    private fun snapToGrid(value: Int): Int = ((value + 4) / 9) * 9

    private fun roundToGrid(value: Int): Int = ((value + 8) / 9) * 9
}

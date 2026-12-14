package gg.grounds.player.settings

internal data class UiRect(val x: Int, val y: Int, val width: Int, val height: Int)

internal data class SettingsCardColumns(
    val icon: UiRect,
    val text: UiRect,
    val value: UiRect,
    /** Grid-aligned hitbox spanning the card pitch; visible controls center on its face. */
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
    const val FACE_GAP = 5
    const val TEXT_PADDING = 5
    const val TEXT_LINE_GAP = 2
    const val RIGHT_INSET = 9
    const val READ_ONLY_WIDTH = 96
    private const val CARD_GAP = 0
    private const val CONTENT_TOP = 108
    private const val CANVAS_WIDTH = 384
    private const val TEXT_COLUMN_WIDTH = 238

    /**
     * Computes text wrapping locally from the shipped menu font metrics; the result can be cached.
     */
    fun measure(texts: Map<String, (SettingsMessage) -> String>): MenuMetrics {
        val cards = SettingsMenu.Tab.entries.flatMap(SettingsPresentation::cards)
        val inkHeight =
            texts.values.maxOfOrNull { text ->
                cards.maxOf { card ->
                    val widths =
                        if (card is SettingsCard.LanguageChoice)
                            SettingsMenu.LANGUAGES.indices.map { index ->
                                372 - 37 - SettingsRenderer.languageField(index, text).width - 18
                            }
                        else listOf(textWidth(card))
                    val titles =
                        if (card.title == SettingsMessage.SETTINGS_REGION) {
                            (listOf<String?>(null) + WorldMap.Continent.entries.map { it.code })
                                .map { code ->
                                    text(card.title) + ": " + SettingsMenu.regionName(code, text)
                                }
                        } else listOf(text(card.title))
                    val hints =
                        listOf(
                            SettingsPresentation.compactHint(card),
                            SettingsMessage.SETTINGS_SAVING,
                            SettingsMessage.SETTINGS_SAVED,
                            SettingsMessage.SETTINGS_CHECK_VALUE,
                            SettingsMessage.SETTINGS_CHECKING,
                        )
                    widths.maxOf { width ->
                        titles.maxOf { title ->
                            hints.maxOf { hint ->
                                textBlock(
                                        SettingsRenderer.wrap(
                                            title,
                                            if (card.title == SettingsMessage.SETTINGS_REGION) 317
                                            else width,
                                            true,
                                            MenuFonts.Role.LABEL,
                                        ),
                                        SettingsRenderer.wrap(
                                            text(hint).replace("…", "..."),
                                            width,
                                            role = MenuFonts.Role.HINT,
                                        ),
                                    )
                                    .height
                            }
                        }
                    }
                }
            } ?: 0
        val valueHeight =
            texts.values.maxOfOrNull { text ->
                listOf(
                        SettingsMessage.SETTINGS_VOICE_COMPACT_UNAVAILABLE,
                        SettingsMessage.SETTINGS_VOICE_COMPACT_DISCONNECTED,
                        SettingsMessage.SETTINGS_VOICE_NEARBY,
                        SettingsMessage.SETTINGS_PREVIEW_LABEL,
                    )
                    .maxOf { key ->
                        textBlock(
                                SettingsRenderer.wrap(
                                        text(key),
                                        READ_ONLY_WIDTH,
                                        role = MenuFonts.Role.HINT,
                                    )
                                    .map { TextLine(it) }
                            )
                            .height
                    }
            } ?: 0
        val sharedHeight =
            roundToGrid(
                maxOf(BASE_CARD_HEIGHT, maxOf(inkHeight, valueHeight) + TEXT_PADDING * 2 + FACE_GAP)
            )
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
            icon = UiRect(card.x + 8, card.y + (card.height - FACE_GAP - 24) / 2, 24, 24),
            text = UiRect(card.x + 37, card.y, TEXT_COLUMN_WIDTH, card.height),
            value =
                UiRect(
                    card.x + card.width - RIGHT_INSET - READ_ONLY_WIDTH,
                    card.y,
                    READ_ONLY_WIDTH,
                    card.height,
                ),
            control = UiRect(card.x + metrics.cardWidth - 93, card.y, 28, card.height),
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
            card.title == SettingsMessage.SETTINGS_REGION -> 119
            card is SettingsCard.Preview || card is SettingsCard.VoiceStatus -> 224
            else -> TEXT_COLUMN_WIDTH
        }

    internal data class TextLine(
        val text: String,
        val role: MenuFonts.Role? = null,
        val bold: Boolean = false,
    ) {
        val ink: UiRect
            get() =
                role?.let { MenuFonts.roleInk(text, it, bold) } ?: MenuFonts.inkBounds(text, bold)
    }

    internal data class TextBlock(
        val lines: List<TextLine>,
        val offsets: List<Int>,
        val height: Int,
    )

    internal fun textBlock(titles: List<String>, hints: List<String>): TextBlock =
        textBlock(
            titles.map { TextLine(it, MenuFonts.Role.LABEL, true) } +
                hints.map { TextLine(it, MenuFonts.Role.HINT) }
        )

    internal fun textBlock(lines: List<TextLine>): TextBlock {
        var bottom = 0
        val offsets =
            lines.mapIndexed { index, line ->
                if (index > 0) bottom += TEXT_LINE_GAP
                val y = bottom - line.ink.y
                bottom += line.ink.height
                y
            }
        return TextBlock(lines, offsets, bottom)
    }

    internal fun face(bounds: UiRect): UiRect = bounds.copy(height = bounds.height - FACE_GAP)

    private fun roundToGrid(value: Int): Int = ((value + 8) / 9) * 9
}

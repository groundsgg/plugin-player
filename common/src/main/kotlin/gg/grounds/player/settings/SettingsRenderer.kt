package gg.grounds.player.settings

import gg.grounds.i18n.Translations
import java.util.Locale
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor

/** Pure local rendering of the six settings pages. Persistence remains in SettingsMenu. */
internal object SettingsRenderer {
    val CLOSE_MENU: Key = Key.key(ClickTokens.NAMESPACE, "menu/settings/close")
    val OPEN_LANGUAGE: Key = Key.key(ClickTokens.NAMESPACE, "menu/settings/language/open")
    val CLOSE_MODAL: Key = Key.key(ClickTokens.NAMESPACE, "menu/settings/modal/close")

    fun languageChoice(index: Int): Key =
        Key.key(
            ClickTokens.NAMESPACE,
            "menu/settings/language/${SettingsMenu.LANGUAGES[index].code ?: "client"}",
        )

    fun checkAction(action: Key): Key =
        Key.key(
            ClickTokens.NAMESPACE,
            "menu/settings/check/" + action.value().substringAfter("menu/"),
        )

    val LANGUAGE_POPUP = UiRect(88, 108, 180, 153)
    val MANUAL_REGION: Key = Key.key(ClickTokens.NAMESPACE, "menu/region/manual")
    const val MAP_TOP = 108
    const val REGION_CARD_TOP = 243
    private val ink = TextColor.color(0x282828)
    private val muted = TextColor.color(0x505050)
    val metrics: MenuMetrics by lazy {
        val translations =
            Translations.forBundle(
                "gg.grounds.player.settings.messages",
                SettingsMenu::class.java.classLoader,
            )
        SettingsLayout.measure(
            listOf("en", "de", "fr", "es").associateWith {
                SettingsMenu.textFor(translations, Locale.forLanguageTag(it))
            }
        )
    }

    /**
     * Popup bounds partition opaque backgrounds; modal() later masks art and disables base hits.
     */
    fun render(
        state: SettingsMenu.State,
        ui: SettingsUiState,
        metrics: MenuMetrics,
        text: (SettingsMessage) -> String,
        opaquePopup: UiRect? = null,
    ): BodyCanvas {
        require(opaquePopup == null || (opaquePopup.y % 9 == 0 && opaquePopup.height % 9 == 0)) {
            "popup bounds must align to hit rows"
        }
        val pageMetrics =
            if (ui.tab == SettingsMenu.Tab.REGION) metrics.copy(contentTop = REGION_CARD_TOP)
            else metrics
        val cards = SettingsPresentation.cards(ui.tab)
        val popup = if (ui.modal == SettingsModal.Language) LANGUAGE_POPUP else opaquePopup
        val height =
            maxOf(
                SettingsLayout.height(cards.size, pageMetrics),
                if (ui.modal == SettingsModal.Language) LANGUAGE_POPUP.y + LANGUAGE_POPUP.height + 9
                else 0,
            )
        val c = BodyCanvas(metrics.canvasWidth, height)
        val frameWidth = c.width - 1
        surface(
            c,
            UiRect(3, 9, frameWidth - 6, 27),
            MenuArt.v4HeaderTall,
            MenuArt.v4HeaderTallEdge,
            MenuArt.v4Header,
            MenuArt.v4HeaderEdge,
            popup,
        )
        surface(
            c,
            UiRect(0, 36, frameWidth, 27),
            MenuArt.v4FrameFillTall,
            MenuArt.v4FrameFillTallEdge,
            MenuArt.v4FrameFill,
            MenuArt.v4FrameFillEdge,
            popup,
        )
        surface(
            c,
            UiRect(0, 63, frameWidth, 36),
            MenuArt.v4CompactFrameFill,
            MenuArt.v4CompactFrameFillEdge,
            MenuArt.v4FrameFill,
            MenuArt.v4FrameFillEdge,
            popup,
        )
        c.fill(UiRect(0, 99, frameWidth, 9), MenuArt.v4FrameFill, MenuArt.v4FrameFillEdge, popup)
        val occupied =
            cards.indices.map { SettingsLayout.cardBounds(it, pageMetrics) }.toMutableList()
        if (ui.tab == SettingsMenu.Tab.REGION) occupied += UiRect(12, 99, 332, 144)
        popup?.let { occupied += it }
        fillOutside(c, UiRect(0, 99, frameWidth, height - 108), occupied)
        c.fill(
            UiRect(9, 0, frameWidth - 18, 9),
            MenuArt.v4CompactFrameTop,
            MenuArt.v4InventoryTopEdge,
            popup,
        )
        c.fill(
            UiRect(9, height - 9, frameWidth - 18, 9),
            MenuArt.v4CompactFrameBottom,
            MenuArt.v4InventoryBottomEdge,
            popup,
        )
        for (y in 9 until height - 9 step 9) {
            c.art(MenuArt.v4CompactFrameLeft, 0, y)
            c.art(MenuArt.v4CompactFrameRight, c.width - 4, y)
        }
        c.art(MenuArt.v4InventoryTopLeft, 0, 0)
        c.art(MenuArt.v4InventoryTopRight, frameWidth - 9, 0)
        c.art(MenuArt.v4InventoryBottomLeft, 0, height - 9)
        c.art(MenuArt.v4InventoryBottomRight, frameWidth - 9, height - 9)
        val title = text(SettingsMessage.SETTINGS_TITLE)
        c.centeredLabel(title, UiRect(3, 9, c.width - 7, 27), NamedTextColor.WHITE, bold = true)
        c.art(MenuArt.v4Close, c.width - 31, 9)
        c.hit(
            c.width - 31,
            9,
            18,
            18,
            CLOSE_MENU,
            Component.text(text(SettingsMessage.SETTINGS_CLOSE)),
        )
        tabs(c, ui.tab, text)
        c.label(
            text(
                if (ui.tab == SettingsMenu.Tab.REGION) SettingsMessage.REGION_MENU_TITLE
                else ui.tab.label
            ),
            13,
            81,
            ink,
            shadow = false,
            bold = true,
        )
        if (ui.tab == SettingsMenu.Tab.REGION) {
            surface(
                c,
                UiRect(12, 99, 332, 144),
                MenuArt.v4MapBackdrop,
                MenuArt.v4MapBackdropEdge,
                MenuArt.v4FrameFill,
                MenuArt.v4FrameFillEdge,
                popup,
            )
            RegionTab.draw(
                c,
                13,
                state.region.value,
                state.live,
                text,
                mapY = MAP_TOP,
                showStatus = false,
                mapHint =
                    text(
                        if (ui.choosingManualRegion) SettingsMessage.REGION_CHOOSE_CONTINENT
                        else SettingsMessage.REGION_MENU_HINT
                    ),
                showPointer = false,
                hintY = 81,
            )
        }
        cards.forEachIndexed { index, card ->
            val bounds = SettingsLayout.cardBounds(index, pageMetrics)
            val columns = SettingsLayout.columns(index, pageMetrics)
            cardBackground(c, bounds, popup)
            val safeBand = bounds.y + ((bounds.height / 27 - 1) / 2).coerceAtLeast(0) * 27
            c.art(
                MenuArt.v4Icons.getValue(icon(card.title)),
                columns.icon.x,
                if (bounds.height > 45) safeBand + 3 else columns.icon.y,
            )
            val regionValue =
                if (ui.tab == SettingsMenu.Tab.REGION)
                    SettingsPresentation.displayValue(
                            SettingsMenu.regionName(state.region.value, text)
                        )
                        .value
                else null
            val title = text(card.title) + (regionValue?.let { ": $it" } ?: "")
            val textWidth = SettingsLayout.textWidth(card)
            val titleLines = wrap(title, textWidth, bold = true)
            val setting =
                when {
                    card is SettingsCard.LanguageChoice -> state.language
                    card.title == SettingsMessage.SETTINGS_REGION -> state.region
                    card.title == SettingsMessage.SETTINGS_PARTY_VOICE -> state.partyVoice
                    card.title == SettingsMessage.SETTINGS_VOICE_HINTS -> state.voiceHints
                    card is SettingsCard.Toggle -> state.flags.getValue(requireNotNull(card.flag))
                    else -> null
                }
            val status =
                setting?.let {
                    if (it.pending.isNotEmpty()) SettingsMenu.SaveStatus.SAVING else it.status
                }
            val statusKey =
                when (status) {
                    SettingsMenu.SaveStatus.SAVING -> SettingsMessage.SETTINGS_SAVING
                    SettingsMenu.SaveStatus.SAVED -> SettingsMessage.SETTINGS_SAVED
                    SettingsMenu.SaveStatus.UNCONFIRMED -> SettingsMessage.SETTINGS_CHECK_VALUE
                    SettingsMenu.SaveStatus.CHECKING -> SettingsMessage.SETTINGS_CHECKING
                    else -> null
                }
            // The pinned Latin bitmap font has periods but no U+2026; plain hovers keep it.
            val hintLines =
                wrap(
                    text(statusKey ?: SettingsPresentation.compactHint(card)).replace("…", "..."),
                    textWidth,
                )
            if (statusKey != null) {
                val action =
                    when {
                        card is SettingsCard.LanguageChoice -> OPEN_LANGUAGE
                        card.title == SettingsMessage.SETTINGS_REGION -> RegionTab.AUTOMATIC
                        card is SettingsCard.Toggle ->
                            card.action
                                ?: Key.key(
                                    ClickTokens.NAMESPACE,
                                    "menu/settings/${requireNotNull(card.flag).path}",
                                )
                        else -> error("Read-only cards have no save state")
                    }
                val hint = buildString {
                    append(text(card.hint))
                    if (card.title == SettingsMessage.SETTINGS_REGION)
                        append("\n")
                            .append(state.region.value ?: text(SettingsMessage.SETTINGS_NEAREST))
                    if (status == SettingsMenu.SaveStatus.UNCONFIRMED)
                        append("\n").append(text(SettingsMessage.SETTINGS_UNCONFIRMED))
                    append("\n").append(text(statusKey))
                }
                c.hit(
                    columns.text.x,
                    bounds.y,
                    textWidth,
                    bounds.height,
                    if (status == SettingsMenu.SaveStatus.UNCONFIRMED) checkAction(action)
                    else null,
                    Component.text(hint),
                )
            }
            if (card is SettingsCard.VoiceStatus || card is SettingsCard.Preview)
                c.hit(
                    columns.text.x,
                    bounds.y,
                    textWidth,
                    bounds.height,
                    null,
                    Component.text(text(card.hint)),
                )
            val first = bounds.y + (bounds.height - (titleLines.size + hintLines.size) * 9) / 2 + 1
            (titleLines + hintLines).forEachIndexed { line, value ->
                c.label(
                    value,
                    columns.text.x,
                    if (bounds.height > 45) bounds.y + 3 + (line / 2) * 27 + (line % 2) * 9
                    else first + line * 9,
                    if (line < titleLines.size) ink else muted,
                    shadow = false,
                    bold = line < titleLines.size,
                )
            }
            if (ui.tab == SettingsMenu.Tab.REGION) region(c, state, ui, bounds, text)
            else
                when (card) {
                    is SettingsCard.LanguageChoice -> {
                        val name =
                            SettingsMenu.LANGUAGES[state.language.value].let {
                                if (it.code == null) text(SettingsMessage.SETTINGS_CLIENT_DEFAULT)
                                else it.name
                            }
                        val choiceY = bounds.y + 9
                        c.art(MenuArt.v4CompactLanguage, bounds.x + 204, choiceY)
                        c.centeredLabel(name, UiRect(bounds.x + 204, choiceY, 113, 18))
                        c.art(MenuArt.v4LanguageChevron, bounds.x + 320, choiceY + 5)
                        c.hit(
                            bounds.x + 204,
                            choiceY,
                            126,
                            18,
                            OPEN_LANGUAGE,
                            Component.text(text(SettingsMessage.SETTINGS_LANGUAGE)),
                        )
                    }
                    is SettingsCard.Toggle -> {
                        val on =
                            when (card.title) {
                                SettingsMessage.SETTINGS_PARTY_VOICE -> state.partyVoice.value
                                SettingsMessage.SETTINGS_VOICE_HINTS -> state.voiceHints.value
                                else -> state.flags.getValue(requireNotNull(card.flag)).value
                            }
                        val labelWidth =
                            MenuFonts.textWidth(
                                text(
                                    if (on) SettingsMessage.SETTINGS_ON_LABEL
                                    else SettingsMessage.SETTINGS_OFF_LABEL
                                ),
                                true,
                            )
                        val control =
                            columns.control.copy(
                                x = bounds.x + bounds.width - 9 - labelWidth - 6 - 28,
                                y = if (bounds.height > 45) safeBand else columns.control.y,
                            )
                        c.art(
                            if (on) MenuArt.toggleOn else MenuArt.toggleOff,
                            control.x,
                            if (bounds.height > 45) safeBand + 6
                            else bounds.y + (bounds.height - 14) / 2,
                        )
                        val value =
                            text(
                                if (on) SettingsMessage.SETTINGS_ON_LABEL
                                else SettingsMessage.SETTINGS_OFF_LABEL
                            )
                        c.label(
                            value,
                            control.x + 34,
                            if (bounds.height > 45) safeBand + 9
                            else bounds.y + (bounds.height - 8) / 2,
                            ink,
                            shadow = false,
                            bold = true,
                        )
                        c.hit(
                            control.x,
                            control.y,
                            control.width,
                            control.height,
                            card.action
                                ?: Key.key(
                                    ClickTokens.NAMESPACE,
                                    "menu/settings/${requireNotNull(card.flag).path}",
                                ),
                            Component.text(
                                text(card.hint) +
                                    "\n" +
                                    text(
                                        if (on) SettingsMessage.SETTINGS_ON
                                        else SettingsMessage.SETTINGS_OFF
                                    )
                            ),
                        )
                    }
                    is SettingsCard.Preview ->
                        value(
                            c,
                            SettingsPresentation.DisplayValue(
                                text(SettingsMessage.SETTINGS_PREVIEW_LABEL),
                                text(SettingsMessage.SETTINGS_PREVIEW_ONLY),
                            ),
                            UiRect(bounds.x + 253, bounds.y, 68, bounds.height),
                            muted,
                        )
                    is SettingsCard.VoiceStatus -> {
                        val status = state.voiceStatus
                        val display =
                            if (status?.connected == true && status.group != null)
                                SettingsPresentation.displayValue(status.group, 68)
                            else
                                SettingsPresentation.DisplayValue(
                                    text(
                                        when {
                                            status == null ->
                                                SettingsMessage.SETTINGS_VOICE_COMPACT_UNAVAILABLE
                                            !status.connected ->
                                                SettingsMessage.SETTINGS_VOICE_COMPACT_DISCONNECTED
                                            else -> SettingsMessage.SETTINGS_VOICE_NEARBY
                                        }
                                    ),
                                    SettingsMenu.voiceName(status, text),
                                )
                        value(c, display, UiRect(bounds.x + 253, bounds.y, 68, bounds.height), ink)
                    }
                }
        }
        if (ui.modal == SettingsModal.Language) {
            c.tintBase(TextColor.color(0x888888), TextColor.color(0x666666))
            c.modal(
                LANGUAGE_POPUP.x,
                LANGUAGE_POPUP.y,
                LANGUAGE_POPUP.width,
                LANGUAGE_POPUP.height,
            ) {
                languagePopup(this, state.language.value, text)
            }
        }
        return c
    }

    private fun languagePopup(c: BodyCanvas, selected: Int, text: (SettingsMessage) -> String) {
        val p = LANGUAGE_POPUP
        c.fill(p.copy(height = 27), MenuArt.v4HeaderTall, MenuArt.v4HeaderTallEdge)
        c.fill(p.copy(y = p.y + 27, height = 9), MenuArt.v4FrameFill, MenuArt.v4FrameFillEdge)
        c.fill(UiRect(p.x, p.y + 36, 18, 90), MenuArt.v4FrameFill, MenuArt.v4FrameFillEdge)
        c.fill(UiRect(p.x + 162, p.y + 36, 18, 90), MenuArt.v4FrameFill, MenuArt.v4FrameFillEdge)
        c.fill(
            p.copy(y = p.y + 126, height = p.height - 126),
            MenuArt.v4FrameFill,
            MenuArt.v4FrameFillEdge,
        )
        c.label(
            text(SettingsMessage.SETTINGS_LANGUAGE),
            p.x + 9,
            p.y + 9,
            NamedTextColor.WHITE,
            shadow = false,
            title = true,
        )
        c.art(MenuArt.v4Close, p.x + p.width - 27, p.y + 9)
        c.hit(
            p.x + p.width - 27,
            p.y + 9,
            18,
            18,
            CLOSE_MODAL,
            Component.text(text(SettingsMessage.SETTINGS_CLOSE)),
        )
        SettingsMenu.LANGUAGES.forEachIndexed { index, language ->
            val x = p.x + 18
            val y = p.y + 36 + index * 18
            c.art(
                if (index == selected) MenuArt.v4LanguageWideSelected else MenuArt.v4LanguageWide,
                x,
                y,
            )
            val label =
                if (language.code == null) text(SettingsMessage.SETTINGS_CLIENT_DEFAULT)
                else language.name
            c.centeredLabel(label, UiRect(x, y, 144, 18))
            val hint =
                if (language.code == null)
                    label + "\n" + text(SettingsMessage.SETTINGS_CLIENT_DEFAULT_HINT)
                else label + "\n/lang " + language.code
            c.hit(x, y, 144, 18, languageChoice(index), Component.text(hint))
        }
    }

    /** Compact surfaces and safe long-copy bands leave later text and tall artwork unobscured. */
    private fun cardBackground(c: BodyCanvas, bounds: UiRect, cutout: UiRect?) {
        if (bounds.height in listOf(27, 36, 45)) {
            val (tile, edge) =
                when (bounds.height) {
                    27 -> MenuArt.v4CardTall to MenuArt.v4CardTallEdge
                    36 -> MenuArt.v4CompactCard to MenuArt.v4CompactCardEdge
                    else -> MenuArt.v4CompactCardLong to MenuArt.v4CompactCardLongEdge
                }
            surface(c, bounds, tile, edge, MenuArt.v4Card, MenuArt.v4CardEdge, cutout)
        } else {
            // Each 27px band holds two text lines and one complete foreground icon/switch.
            // No later opaque band can paint over the preceding band's glyph overhang.
            require(bounds.height % 27 == 0)
            surface(
                c,
                bounds,
                MenuArt.v4CardTall,
                MenuArt.v4CardTallEdge,
                MenuArt.v4Card,
                MenuArt.v4CardEdge,
                cutout,
            )
        }
    }

    private fun tabs(c: BodyCanvas, selected: SettingsMenu.Tab, text: (SettingsMessage) -> String) {
        val names = SettingsMenu.Tab.entries.map { text(it.label) }
        val widths = names.map { maxOf(36, MenuFonts.textWidth(it, true)) }
        val gap = 6
        var left = (c.width - widths.sum() - gap * (widths.size - 1)) / 2
        SettingsMenu.Tab.entries.forEachIndexed { index, tab ->
            val center = left + widths[index] / 2
            c.art(
                if (tab == selected) MenuArt.v4CompactTabSelected else MenuArt.v4CompactTab,
                center - 18,
                36,
            )
            c.art(MenuArt.v4Icons.getValue(tab.name.lowercase()), center - 9, 40)
            c.label(
                names[index],
                center -
                    MenuFonts.inkBounds(names[index], true).width / 2 -
                    MenuFonts.inkBounds(names[index], true).x,
                66 - MenuFonts.inkBounds(names[index], true).y,
                ink,
                shadow = false,
                bold = true,
            )
            c.hit(left, 36, widths[index], 45, tab.key, Component.text(names[index]))
            left += widths[index] + gap
        }
    }

    private fun region(
        c: BodyCanvas,
        state: SettingsMenu.State,
        ui: SettingsUiState,
        bounds: UiRect,
        text: (SettingsMessage) -> String,
    ) {
        val display =
            SettingsPresentation.displayValue(
                SettingsMenu.regionName(state.region.value, text),
                tooltipValue = state.region.value ?: text(SettingsMessage.SETTINGS_NEAREST),
            )
        val x = bounds.x + 204
        display.tooltip
            ?.takeIf { state.region.status == SettingsMenu.SaveStatus.IDLE }
            ?.let { c.hit(bounds.x + 36, bounds.y, 159, bounds.height, null, Component.text(it)) }
        val y = bounds.y + 9
        c.art(
            if (state.region.value == null) MenuArt.v4ModeAutomatic else MenuArt.v4ModeManual,
            x,
            y,
        )
        val auto = text(SettingsMessage.REGION_MODE_AUTOMATIC)
        val manual = text(SettingsMessage.REGION_MODE_MANUAL)
        c.label(auto, x + (63 - MenuFonts.textWidth(auto)) / 2, y + 2, ink, shadow = false)
        c.label(manual, x + 63 + (63 - MenuFonts.textWidth(manual)) / 2, y + 2, ink, shadow = false)
        c.art(MenuArt.v4ModeCheck, x + (if (state.region.value == null) 54 else 117), y + 11)
        c.hit(
            x,
            y,
            63,
            18,
            if (state.region.value == null && !ui.choosingManualRegion) null
            else RegionTab.AUTOMATIC,
        )
        c.hit(x + 63, y, 63, 18, MANUAL_REGION)
    }

    private fun value(
        c: BodyCanvas,
        display: SettingsPresentation.DisplayValue,
        bounds: UiRect,
        color: TextColor,
    ) {
        val lines = wrap(display.value, bounds.width)
        val top = bounds.y + ((bounds.height - lines.size * 9) / 18).coerceAtLeast(0) * 9
        lines.forEachIndexed { index, line ->
            c.label(line, bounds.x, top + index * 9, color, shadow = false)
        }
        display.tooltip?.let {
            c.hit(bounds.x, bounds.y, bounds.width, bounds.height, null, Component.text(it))
        }
    }

    internal fun wrap(text: String, width: Int, bold: Boolean = false): List<String> {
        val lines = mutableListOf<String>()
        var line = ""
        for (word in text.split(Regex("\\s+"))) {
            val candidate = if (line.isEmpty()) word else "$line $word"
            if (line.isNotEmpty() && MenuFonts.textWidth(candidate, bold) > width) {
                lines += line
                line = word
            } else line = candidate
        }
        lines += line
        return lines
    }

    private fun icon(title: SettingsMessage) =
        when (title) {
            SettingsMessage.SETTINGS_REGION -> "region_preference"
            else -> title.name.removePrefix("SETTINGS_").lowercase()
        }

    private fun fillOutside(c: BodyCanvas, rect: UiRect, occupied: List<UiRect>) {
        for (y in rect.y until rect.y + rect.height step 9) {
            var spans = listOf(rect.x to rect.x + rect.width)
            for (box in occupied.filter { it.y < y + 9 && y < it.y + it.height }) {
                spans =
                    spans.flatMap { (left, right) ->
                        if (box.x >= right || box.x + box.width <= left) listOf(left to right)
                        else
                            listOf(
                                    left to maxOf(left, box.x),
                                    minOf(right, box.x + box.width) to right,
                                )
                                .filter { it.first < it.second }
                    }
            }
            for ((left, right) in spans) c.fill(
                UiRect(left, y, right - left, 9),
                MenuArt.v4FrameFill,
                MenuArt.v4FrameFillEdge,
            )
        }
    }

    private fun surface(
        c: BodyCanvas,
        rect: UiRect,
        tile: MenuSprite,
        edge: MenuSprite,
        short: MenuSprite,
        shortEdge: MenuSprite,
        cutout: UiRect?,
    ) {
        val intersects =
            cutout != null &&
                cutout.x < rect.x + rect.width &&
                rect.x < cutout.x + cutout.width &&
                cutout.y < rect.y + rect.height &&
                rect.y < cutout.y + cutout.height
        if (!intersects) {
            c.fill(rect, tile, edge)
            return
        }
        requireNotNull(cutout)
        val left = maxOf(rect.x, cutout.x)
        val right = minOf(rect.x + rect.width, cutout.x + cutout.width)
        if (left > rect.x) c.fill(rect.copy(width = left - rect.x), tile, edge)
        if (right < rect.x + rect.width)
            c.fill(rect.copy(x = right, width = rect.x + rect.width - right), tile, edge)
        val top = minOf(rect.y + rect.height, maxOf(rect.y, cutout.y))
        val bottom = maxOf(rect.y, minOf(rect.y + rect.height, cutout.y + cutout.height))
        if (top > rect.y) c.fill(UiRect(left, rect.y, right - left, top - rect.y), short, shortEdge)
        if (bottom < rect.y + rect.height)
            c.fill(
                UiRect(left, bottom, right - left, rect.y + rect.height - bottom),
                short,
                shortEdge,
            )
    }
}

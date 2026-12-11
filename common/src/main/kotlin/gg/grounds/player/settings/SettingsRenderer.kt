package gg.grounds.player.settings

import gg.grounds.i18n.Translations
import java.util.Locale
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor

/** Pure local rendering of the six settings pages. Persistence remains in SettingsMenu. */
internal object SettingsRenderer {
    val OPEN_LANGUAGE: Key = Key.key(ClickTokens.NAMESPACE, "menu/settings/language/open")
    val CLOSE_MODAL: Key = Key.key(ClickTokens.NAMESPACE, "menu/settings/modal/close")

    fun languageChoice(index: Int): Key =
        Key.key(
            ClickTokens.NAMESPACE,
            "menu/settings/language/${SettingsMenu.LANGUAGES[index].code ?: "client"}",
        )

    val LANGUAGE_POPUP = UiRect(88, 108, 180, 153)
    val MANUAL_REGION: Key = Key.key(ClickTokens.NAMESPACE, "menu/region/manual")
    const val MAP_TOP = 135
    const val REGION_CARD_TOP = 270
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
        // Double-height titles need uninterrupted opaque strips on their anchor line.
        surface(
            c,
            UiRect(0, 0, frameWidth, 27),
            MenuArt.v4HeaderTall,
            MenuArt.v4HeaderTallEdge,
            MenuArt.v4Header,
            MenuArt.v4HeaderEdge,
            popup,
        )
        c.fill(UiRect(0, 27, frameWidth, 9), MenuArt.v4Header, MenuArt.v4HeaderEdge, popup)
        c.fill(UiRect(0, 36, frameWidth, 9), MenuArt.v4FrameFill, MenuArt.v4FrameFillEdge, popup)
        surface(
            c,
            UiRect(0, 45, frameWidth, 27),
            MenuArt.v4FrameFillTall,
            MenuArt.v4FrameFillTallEdge,
            MenuArt.v4FrameFill,
            MenuArt.v4FrameFillEdge,
            popup,
        )
        c.fill(UiRect(0, 72, frameWidth, 9), MenuArt.v4FrameFill, MenuArt.v4FrameFillEdge, popup)
        surface(
            c,
            UiRect(0, 81, frameWidth, 27),
            MenuArt.v4FrameFillTall,
            MenuArt.v4FrameFillTallEdge,
            MenuArt.v4FrameFill,
            MenuArt.v4FrameFillEdge,
            popup,
        )
        val occupied =
            cards.indices.map { SettingsLayout.cardBounds(it, pageMetrics) }.toMutableList()
        if (ui.tab == SettingsMenu.Tab.REGION) occupied += UiRect(12, 126, 332, 144)
        popup?.let { occupied += it }
        fillOutside(c, UiRect(0, 108, frameWidth, height - 108), occupied)
        c.fill(UiRect(0, 0, frameWidth, 9), MenuArt.v4FrameTop, MenuArt.v4FrameFillEdge, popup)
        c.fill(
            UiRect(0, height - 9, frameWidth, 9),
            MenuArt.v4FrameBottom,
            MenuArt.v4FrameFillEdge,
            popup,
        )
        for (y in 0 until height step 9) {
            c.art(MenuArt.v4FrameLeft, 0, y)
            c.art(MenuArt.v4FrameRight, c.width - 4, y)
        }
        val title = text(SettingsMessage.SETTINGS_TITLE)
        c.label(
            title,
            (c.width - MenuFonts.titleWidth(title)) / 2,
            9,
            NamedTextColor.WHITE,
            shadow = false,
            title = true,
        )
        c.art(MenuArt.v4Close, c.width - 31, 9)
        c.hit(c.width - 31, 9, 18, 18, Key.key(ClickTokens.NAMESPACE, "menu/close"))
        tabs(c, ui.tab, text)
        c.label(
            text(
                if (ui.tab == SettingsMenu.Tab.REGION) SettingsMessage.REGION_MENU_TITLE
                else ui.tab.label
            ),
            13,
            90,
            ink,
            shadow = false,
            title = true,
        )
        if (ui.tab == SettingsMenu.Tab.REGION) {
            surface(
                c,
                UiRect(12, 126, 332, 144),
                MenuArt.v4MapBackdrop,
                MenuArt.v4MapBackdropEdge,
                MenuArt.v4FrameFill,
                MenuArt.v4FrameFillEdge,
                popup,
            )
            if (ui.choosingManualRegion) {
                c.label(text(SettingsMessage.REGION_CHOOSE_CONTINENT), 13, 117, ink, shadow = false)
            }
            RegionTab.draw(
                c,
                13,
                state.region.value,
                state.live,
                text,
                mapY = MAP_TOP,
                showStatus = false,
            )
        }
        cards.forEachIndexed { index, card ->
            val bounds = SettingsLayout.cardBounds(index, pageMetrics)
            val columns = SettingsLayout.columns(index, pageMetrics)
            cardBackground(c, bounds, card, ui.tab == SettingsMenu.Tab.REGION, popup)
            c.art(MenuArt.v4Icons.getValue(icon(card.title)), columns.icon.x, columns.icon.y)
            val titleLines = wrap(text(card.title), columns.text.width)
            val hintLines = wrap(text(card.hint), columns.text.width)
            val first =
                bounds.y +
                    ((bounds.height - (titleLines.size + hintLines.size) * 9) / 18).coerceAtLeast(
                        0
                    ) * 9
            (titleLines + hintLines).forEachIndexed { line, value ->
                c.label(
                    value,
                    columns.text.x,
                    first + line * 9,
                    if (line < titleLines.size) ink else muted,
                    shadow = false,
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
                        val choiceY = bounds.y + controlBand(bounds.height) + 9
                        c.art(MenuArt.v4LanguageOption, bounds.x + 204, choiceY)
                        val lines = wrap(name, 109)
                        lines.forEachIndexed { line, value ->
                            c.label(
                                value,
                                bounds.x + 209,
                                choiceY + line * 9,
                                NamedTextColor.WHITE,
                                shadow = false,
                            )
                        }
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
                        val control = columns.control
                        c.art(
                            if (on) MenuArt.toggleOn else MenuArt.toggleOff,
                            control.x,
                            bounds.y + (bounds.height - 14) / 2,
                        )
                        val value =
                            text(
                                if (on) SettingsMessage.SETTINGS_ON_LABEL
                                else SettingsMessage.SETTINGS_OFF_LABEL
                            )
                        c.label(value, columns.value.x, bounds.y + 18, ink, shadow = false)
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
                            columns.value,
                            muted,
                        )
                    is SettingsCard.VoiceStatus -> {
                        val status = state.voiceStatus
                        val display =
                            if (status?.connected == true && status.group != null)
                                SettingsPresentation.voiceStatus(status.group)
                            else
                                SettingsPresentation.DisplayValue(
                                    SettingsMenu.voiceName(status, text),
                                    null,
                                )
                        value(c, display, columns.value, ink)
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
        c.hit(p.x + p.width - 27, p.y + 9, 18, 18, CLOSE_MODAL)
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
            c.label(label, x + 5, y + 4, NamedTextColor.WHITE, shadow = false)
            val hint =
                if (language.code == null)
                    label + "\n" + text(SettingsMessage.SETTINGS_CLIENT_DEFAULT_HINT)
                else label
            c.hit(x, y, 144, 18, languageChoice(index), Component.text(hint))
        }
    }

    private fun controlBand(height: Int): Int = ((height - 27) / 18) * 9

    /** Keep each tall control's entire ink above the next opaque background anchor. */
    private fun cardBackground(
        c: BodyCanvas,
        bounds: UiRect,
        card: SettingsCard,
        region: Boolean,
        cutout: UiRect?,
    ) {
        fun plain(rect: UiRect) {
            c.fill(rect, MenuArt.v4Card, MenuArt.v4CardEdge, cutout)
        }
        fun band(rect: UiRect) {
            val top = controlBand(rect.height)
            plain(rect.copy(height = top))
            surface(
                c,
                rect.copy(y = rect.y + top, height = 27),
                MenuArt.v4CardTall,
                MenuArt.v4CardTallEdge,
                MenuArt.v4Card,
                MenuArt.v4CardEdge,
                cutout,
            )
            plain(rect.copy(y = rect.y + top + 27, height = rect.height - top - 27))
        }
        band(bounds.copy(width = 36))
        plain(bounds.copy(x = bounds.x + 36, width = 168))
        val right = bounds.copy(x = bounds.x + 204, width = 126)
        when {
            region -> {
                plain(right.copy(height = 27))
                plain(right.copy(y = bounds.y + 45, height = bounds.height - 45))
            }
            card is SettingsCard.LanguageChoice -> band(right)
            card is SettingsCard.Toggle -> {
                plain(right.copy(width = 89))
                band(right.copy(x = right.x + 89, width = 37))
            }
            else -> plain(right)
        }
    }

    private fun tabs(c: BodyCanvas, selected: SettingsMenu.Tab, text: (SettingsMessage) -> String) {
        val widths =
            SettingsMenu.Tab.entries.map { maxOf(44, MenuFonts.textWidth(text(it.label)) + 6) }
        var left = (c.width - widths.sum()) / 2
        SettingsMenu.Tab.entries.forEachIndexed { index, tab ->
            val center = left + widths[index] / 2
            c.art(if (tab == selected) MenuArt.v4TabSelected else MenuArt.v4Tab, center - 18, 45)
            c.art(MenuArt.v4Icons.getValue(tab.name.lowercase()), center - 9, 49)
            val label = text(tab.label)
            c.label(label, center - MenuFonts.textWidth(label) / 2, 72, ink, shadow = false)
            c.hit(left, 45, widths[index], 36, tab.key, Component.text(label))
            left += widths[index]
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
        c.label(display.value, x, bounds.y + 9, ink, shadow = false)
        display.tooltip?.let { c.hit(x, bounds.y, 126, 18, null, Component.text(it)) }
        c.art(
            if (state.region.value == null) MenuArt.v4ModeAutomatic else MenuArt.v4ModeManual,
            x,
            bounds.y + 27,
        )
        val auto = text(SettingsMessage.REGION_MODE_AUTOMATIC)
        val manual = text(SettingsMessage.REGION_MODE_MANUAL)
        c.label(auto, x + (63 - MenuFonts.textWidth(auto)) / 2, bounds.y + 28, ink, shadow = false)
        c.label(
            manual,
            x + 63 + (63 - MenuFonts.textWidth(manual)) / 2,
            bounds.y + 28,
            ink,
            shadow = false,
        )
        c.art(MenuArt.v4ModeCheck, x + (if (state.region.value == null) 54 else 117), bounds.y + 37)
        c.hit(
            x,
            bounds.y + 27,
            63,
            18,
            if (state.region.value == null && !ui.choosingManualRegion) null
            else RegionTab.AUTOMATIC,
        )
        c.hit(x + 63, bounds.y + 27, 63, 18, MANUAL_REGION)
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

    internal fun wrap(text: String, width: Int): List<String> {
        val lines = mutableListOf<String>()
        var line = ""
        for (word in text.split(Regex("\\s+"))) {
            val candidate = if (line.isEmpty()) word else "$line $word"
            if (line.isNotEmpty() && MenuFonts.textWidth(candidate) > width) {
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

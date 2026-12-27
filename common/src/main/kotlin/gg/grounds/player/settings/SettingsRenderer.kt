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

    val LANGUAGE_POPUP = UiRect(75, 36, 234, 207)
    val MANUAL_REGION: Key = Key.key(ClickTokens.NAMESPACE, "menu/region/manual")
    const val MAP_TOP = 108
    const val REGION_CARD_TOP = 261
    private val ink = TextColor.color(0x101010)
    private val muted = TextColor.color(0x404040)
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
        val popup = opaquePopup
        val baseHeight = SettingsLayout.height(cards.size, pageMetrics)
        val height =
            maxOf(
                SettingsLayout.height(cards.size, pageMetrics),
                if (ui.modal == SettingsModal.Language) LANGUAGE_POPUP.y + LANGUAGE_POPUP.height + 9
                else 0,
            )
        val c = BodyCanvas(metrics.canvasWidth, height)
        val frameWidth = c.width - 1
        val frameHeight = baseHeight
        surface(
            c,
            UiRect(3, 9, frameWidth - 6, 27),
            MenuArt.materialHeader,
            MenuArt.materialHeaderEdge,
            MenuArt.v4Header,
            MenuArt.v4HeaderEdge,
            popup,
        )
        surface(
            c,
            UiRect(0, 36, frameWidth, 72),
            MenuArt.alignedNavigation,
            MenuArt.alignedNavigationEdge,
            MenuArt.v4FrameFill,
            MenuArt.v4FrameFillEdge,
            popup,
        )
        val occupied =
            cards.indices.map { SettingsLayout.cardBounds(it, pageMetrics) }.toMutableList()
        if (ui.tab == SettingsMenu.Tab.REGION) occupied += UiRect(7, 108, 370, 153)
        popup?.let { occupied += it }
        fillOutside(c, UiRect(0, 108, frameWidth, frameHeight - 117), occupied)
        c.fill(
            UiRect(9, 0, frameWidth - 18, 9),
            MenuArt.materialTop,
            MenuArt.materialTopEdge,
            popup,
        )
        c.fill(
            UiRect(9, frameHeight - 9, frameWidth - 18, 9),
            MenuArt.v4CompactFrameBottom,
            MenuArt.v4InventoryBottomEdge,
            popup,
        )
        for (y in 9 until frameHeight - 9 step 9) {
            c.art(MenuArt.v4CompactFrameLeft, 0, y)
            c.art(MenuArt.v4CompactFrameRight, c.width - 4, y)
        }
        c.art(MenuArt.materialTopLeft, 0, 0)
        c.art(MenuArt.materialTopRight, frameWidth - 9, 0)
        c.art(MenuArt.v4InventoryBottomLeft, 0, frameHeight - 9)
        c.art(MenuArt.v4InventoryBottomRight, frameWidth - 9, frameHeight - 9)
        val title = text(SettingsMessage.SETTINGS_TITLE)
        c.centeredLabel(
            title,
            UiRect(3, 3, c.width - 7, 32),
            NamedTextColor.WHITE,
            role = MenuFonts.Role.HEADER,
        )
        c.closeButton(c.width - 31, 10, CLOSE_MENU, text(SettingsMessage.SETTINGS_CLOSE))
        tabs(c, ui.tab, text)
        val sectionTitle =
            text(
                if (ui.tab == SettingsMenu.Tab.REGION) SettingsMessage.REGION_MENU_TITLE
                else ui.tab.label
            )
        // Anchor every heading to the same cap height; accents and descenders may overhang.
        val sectionInk = MenuFonts.roleInk("H", MenuFonts.Role.SECTION, true)
        c.label(
            sectionTitle,
            13,
            81 + (27 - sectionInk.height) / 2 - sectionInk.y,
            ink,
            shadow = false,
            bold = true,
            role = MenuFonts.Role.SECTION,
        )
        if (ui.tab == SettingsMenu.Tab.REGION) {
            surface(
                c,
                UiRect(7, 108, 370, 153),
                MenuArt.regionMapBackdrop,
                MenuArt.regionMapBackdropEdge,
                MenuArt.v4FrameFill,
                MenuArt.v4FrameFillEdge,
                popup,
            )
            RegionTab.drawConcept(
                c,
                9,
                MAP_TOP,
                state.region.value,
                state.live,
                text,
                text(
                    if (ui.choosingManualRegion) SettingsMessage.REGION_CHOOSE_CONTINENT
                    else SettingsMessage.REGION_MENU_HINT
                ),
                90,
            )
        }
        cards.forEachIndexed { index, card ->
            val bounds = SettingsLayout.cardBounds(index, pageMetrics)
            val columns = SettingsLayout.columns(index, pageMetrics)
            cardBackground(c, bounds, popup)
            c.art(MenuArt.currentIcons.getValue(icon(card.title)), columns.icon.x, columns.icon.y)
            val regionValue =
                if (ui.tab == SettingsMenu.Tab.REGION)
                    SettingsPresentation.displayValue(
                            SettingsMenu.regionName(state.region.value, text)
                        )
                        .value
                else null
            val title = text(card.title) + (regionValue?.let { ": $it" } ?: "")
            val textWidth =
                if (card is SettingsCard.LanguageChoice)
                    bounds.width - 37 - languageField(state.language.value, text).width - 18
                else SettingsLayout.textWidth(card)
            val titleLines =
                wrap(
                    title,
                    if (regionValue != null) bounds.width - 55 else textWidth,
                    bold = true,
                    role = MenuFonts.Role.LABEL,
                )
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
                    role = MenuFonts.Role.HINT,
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
            val block = SettingsLayout.textBlock(titleLines, hintLines)
            val first = bounds.y + (SettingsLayout.face(bounds).height - block.height) / 2
            block.lines.forEachIndexed { index, line ->
                c.label(
                    line.text,
                    columns.text.x,
                    first + block.offsets[index],
                    if (line.bold) ink else muted,
                    shadow = false,
                    bold = line.bold,
                    role = line.role,
                )
            }
            if (ui.tab == SettingsMenu.Tab.REGION) region(c, state, ui, bounds, text)
            else
                when (card) {
                    is SettingsCard.LanguageChoice -> {
                        val field = languageField(state.language.value, text)
                        val choiceY = bounds.y + (SettingsLayout.face(bounds).height - 18) / 2
                        val choiceX = bounds.x + bounds.width - 9 - field.width
                        c.art(field.sprite, choiceX, choiceY)
                        c.centeredLabel(
                            field.name,
                            UiRect(choiceX + 4, choiceY, field.width - 21, 18),
                        )
                        c.art(MenuArt.v4LanguageChevron, bounds.x + bounds.width - 20, choiceY + 5)
                        c.button(
                            choiceX,
                            choiceY,
                            field.width,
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
                            maxOf(
                                MenuFonts.textWidth(text(SettingsMessage.SETTINGS_ON_LABEL), true),
                                MenuFonts.textWidth(text(SettingsMessage.SETTINGS_OFF_LABEL), true),
                            )
                        val control =
                            columns.control.copy(
                                x = bounds.x + bounds.width - 9 - labelWidth - 6 - 28,
                                y = columns.control.y,
                            )
                        c.art(
                            if (on) MenuArt.toggleOn else MenuArt.toggleOff,
                            control.x,
                            bounds.y + (SettingsLayout.face(bounds).height - 14) / 2,
                        )
                        val value =
                            text(
                                if (on) SettingsMessage.SETTINGS_ON_LABEL
                                else SettingsMessage.SETTINGS_OFF_LABEL
                            )
                        c.label(
                            value,
                            bounds.x + bounds.width -
                                SettingsLayout.RIGHT_INSET -
                                MenuFonts.inkBounds(value, true).let { it.x + it.width },
                            bounds.y +
                                (SettingsLayout.face(bounds).height -
                                    MenuFonts.inkBounds(value, true).height) / 2 -
                                MenuFonts.inkBounds(value, true).y,
                            ink,
                            shadow = false,
                            bold = true,
                        )
                        c.button(
                            control.x,
                            bounds.y + (SettingsLayout.face(bounds).height - 14) / 2,
                            control.width,
                            14,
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
                                SettingsPresentation.displayValue(
                                    status.group,
                                    SettingsLayout.READ_ONLY_WIDTH,
                                )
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
                        value(c, display, columns.value, ink)
                    }
                }
        }
        if (ui.modal == SettingsModal.Language) {
            c.tintBase(TextColor.color(0x888888), TextColor.color(0x888888))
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
        c.art(MenuArt.popupSurface, p.x, p.y)
        val popupTitle = text(SettingsMessage.SETTINGS_LANGUAGE)
        val popupTitleInk = MenuFonts.roleInk(popupTitle, MenuFonts.Role.HEADER)
        c.label(
            popupTitle,
            p.x + 33,
            p.y + 15 - popupTitleInk.height / 2 - popupTitleInk.y,
            NamedTextColor.WHITE,
            shadow = false,
            role = MenuFonts.Role.HEADER,
        )
        wrap(
                text(SettingsMessage.SETTINGS_LANGUAGE_CHOOSE),
                p.width - 44,
                role = MenuFonts.Role.HINT,
            )
            .forEachIndexed { index, line ->
                c.label(
                    line,
                    p.x + 22,
                    p.y + 38 + index * 9,
                    ink,
                    shadow = false,
                    role = MenuFonts.Role.HINT,
                )
            }
        c.art(MenuArt.currentPopupLanguage, p.x + 9, p.y + 6)
        c.closeButton(
            p.x + p.width - 27,
            p.y + 6,
            CLOSE_MODAL,
            text(SettingsMessage.SETTINGS_CLOSE),
        )
        SettingsMenu.LANGUAGES.forEachIndexed { index, language ->
            val x = p.x + 22
            val y = p.y + 63 + index * 27
            c.art(
                if (index == selected) MenuArt.materialPopupSelectedGold
                else MenuArt.materialPopupOption,
                x,
                y,
            )
            val label =
                if (language.code == null) text(SettingsMessage.SETTINGS_CLIENT_DEFAULT)
                else language.name
            // Equal gutters keep every name centered and clear of the selection marker.
            c.centeredLabel(
                label,
                UiRect(x + 24, y, 142, 18),
                if (index == selected) ink else NamedTextColor.WHITE,
            )
            c.button(x, y, 190, 18, languageChoice(index))
        }
    }

    /** Compact surfaces and safe long-copy bands leave later text and tall artwork unobscured. */
    private fun cardBackground(c: BodyCanvas, bounds: UiRect, cutout: UiRect?) {
        val (tile, edge) = MenuArt.paddedCards.getValue(bounds.height)
        surface(c, bounds, tile, edge, MenuArt.paddedCardBand, MenuArt.paddedCardBandEdge, cutout)
    }

    internal data class LanguageField(val name: String, val sprite: MenuSprite) {
        val width: Int
            get() = sprite.width
    }

    internal fun languageField(selected: Int, text: (SettingsMessage) -> String): LanguageField {
        val language = SettingsMenu.LANGUAGES[selected]
        val name =
            if (language.code == null) text(SettingsMessage.SETTINGS_CLIENT_DEFAULT)
            else language.name
        val needed = MenuFonts.textWidth(name) + 21
        val sprite =
            listOf(
                    MenuArt.materialLanguage,
                    MenuArt.materialLanguageMedium,
                    MenuArt.materialLanguageWide,
                )
                .first { it.width >= needed }
        return LanguageField(name, sprite)
    }

    private fun tabs(c: BodyCanvas, selected: SettingsMenu.Tab, text: (SettingsMessage) -> String) {
        val width = 62
        val start = (c.width - SettingsMenu.Tab.entries.size * width) / 2
        SettingsMenu.Tab.entries.forEachIndexed { index, tab ->
            val x = start + index * width
            val center = x + width / 2
            val name = text(tab.label)
            val caption =
                if (tab == SettingsMenu.Tab.CHAT) text(SettingsMessage.SETTINGS_TAB_CHAT_SHORT)
                else name
            c.art(
                if (tab == selected) MenuArt.materialTabSquare28Selected
                else MenuArt.materialTabSquare28,
                center - 14,
                42,
            )
            c.art(MenuArt.currentNavigationIcons.getValue(tab.name.lowercase()), center - 10, 46)
            c.button(center - 14, 42, 28, 28, tab.key, Component.text(name))
            c.centeredLabel(caption, UiRect(x, 71, width, 14), ink, role = MenuFonts.Role.HINT)
            val labelWidth = MenuFonts.roleInk(caption, MenuFonts.Role.HINT, false).width
            c.hit(center - labelWidth / 2, 72, labelWidth, 9, tab.key, Component.text(name))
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
        val modeWidth = 99
        val x = bounds.x + bounds.width - modeWidth * 2 - SettingsLayout.RIGHT_INSET
        display.tooltip
            ?.takeIf { state.region.status == SettingsMenu.SaveStatus.IDLE }
            ?.let {
                c.hit(
                    bounds.x + 36,
                    bounds.y,
                    x - bounds.x - 45,
                    bounds.height,
                    null,
                    Component.text(it),
                )
            }
        val y = bounds.y + SettingsLayout.face(bounds).height - 23
        c.art(
            if (state.region.value == null) MenuArt.materialModeWideAutomatic
            else MenuArt.materialModeWideManual,
            x,
            y,
        )
        val auto = text(SettingsMessage.REGION_MODE_AUTOMATIC)
        val manual = text(SettingsMessage.REGION_MODE_MANUAL)
        val automatic = state.region.value == null
        c.centeredLabel(
            auto,
            UiRect(x, y + 1, modeWidth, 18),
            if (automatic) ink else NamedTextColor.WHITE,
            shadow = !automatic,
        )
        c.centeredLabel(
            manual,
            UiRect(x + modeWidth, y + 1, modeWidth, 18),
            if (automatic) NamedTextColor.WHITE else ink,
            shadow = automatic,
        )
        c.art(
            MenuArt.materialModeCheckDark,
            x + (if (automatic) 0 else modeWidth) + modeWidth - 15,
            y + 6,
        )
        c.button(
            x,
            y,
            modeWidth,
            18,
            if (state.region.value == null && !ui.choosingManualRegion) null
            else RegionTab.AUTOMATIC,
        )
        c.button(x + modeWidth, y, modeWidth, 18, MANUAL_REGION)
    }

    private fun value(
        c: BodyCanvas,
        display: SettingsPresentation.DisplayValue,
        bounds: UiRect,
        color: TextColor,
    ) {
        val lines = wrap(display.value, bounds.width, role = MenuFonts.Role.HINT)
        val block = SettingsLayout.textBlock(lines.map { SettingsLayout.TextLine(it) })
        val top = bounds.y + (SettingsLayout.face(bounds).height - block.height) / 2
        block.lines.forEachIndexed { index, line ->
            c.label(
                line.text,
                bounds.x + bounds.width - line.ink.x - line.ink.width,
                top + block.offsets[index],
                color,
                shadow = false,
            )
        }
        display.tooltip?.let {
            c.hit(bounds.x, bounds.y, bounds.width, bounds.height, null, Component.text(it))
        }
    }

    internal fun wrap(
        text: String,
        width: Int,
        bold: Boolean = false,
        role: MenuFonts.Role = MenuFonts.Role.LABEL,
    ): List<String> {
        val lines = mutableListOf<String>()
        var line = ""
        for (word in text.split(Regex("\\s+"))) {
            val candidate = if (line.isEmpty()) word else "$line $word"
            if (line.isNotEmpty() && MenuFonts.roleWidth(candidate, role, bold) > width) {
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

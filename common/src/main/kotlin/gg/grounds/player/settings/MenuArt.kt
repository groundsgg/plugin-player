package gg.grounds.player.settings

/**
 * A bitmap in its [font]. Each sprite is registered nine times, one glyph per 0..8 px drop inside
 * its line, so it can be placed at any pixel height.
 *
 * Only the shape lives here. The pixels are drawn by the test-side `MenuPack` and shipped in the
 * grounds-global PackSet, so [index] and the size must match the pack; `MenuPackTest` pins both.
 */
internal class MenuSprite(
    val name: String,
    val index: Int,
    val width: Int,
    val height: Int,
    val sourceSize: Int? = null,
    val inkWidth: Int = width,
    val font: net.kyori.adventure.key.Key = MenuFonts.ART,
    private val glyphIndex: Int = index,
) {
    /**
     * How far the client moves the cursor after this glyph: rightmost opaque column + 1, plus 1 px
     * spacing. Legacy sprites reach their right edge. V4 icons have transparent source margins;
     * their rounded logical ink width is registered independently from the bitmap quad width.
     */
    val advance: Int
        get() = inkWidth + 1

    fun glyph(dy: Int): Char {
        require(dy in 0 until MenuFonts.LINE_HEIGHT)
        return (0xE000 + glyphIndex * 16 + dy).toChar()
    }
}

/** Every sprite the settings menu draws. Appending is safe; reordering changes every glyph. */
internal object MenuArt {
    private val all = mutableListOf<MenuSprite>()
    val sprites: List<MenuSprite>
        get() = all

    const val PANEL_W = 238
    const val SETTINGS_H = 153

    /**
     * The two-row panel of lobby 2.0.2. No longer drawn, but kept in the pack and in place: a lobby
     * still running that version shares the PackSet with this one, and the pack must serve both.
     */
    @Suppress("unused") val panel = sprite("panel", PANEL_W, 99)
    val row = sprite("row", 220, 18)
    val legacyToggleOn = sprite("toggle_on", 28, 14)
    val legacyToggleOff = sprite("toggle_off", 28, 14)
    val arrowLeft = sprite("arrow_left", 14, 14)
    val arrowRight = sprite("arrow_right", 14, 14)
    /** The four-row panel of lobby 2.0.3; kept for the same reason as [panel]. */
    @Suppress("unused") val settingsPanel = sprite("settings_panel", PANEL_W, SETTINGS_H)

    /**
     * Invisible click areas, one per power of two (1 … 256 px wide, a line tall). The 26.3 client
     * only answers a click inside the bounds of a line's *visible* glyphs and never counts space
     * glyphs, so a hit drawn in the space font was dead wherever no art of its own line happened to
     * reach. These are bitmap glyphs, so they count; their pixels are white at alpha 1/255, which
     * the eye cannot see but the client's "is anything there" test does.
     */
    val hits =
        MenuFonts.powers.map { bit -> sprite("hit_${1 shl bit}", 1 shl bit, MenuFonts.LINE_HEIGHT) }

    /** A rule under a section heading; the line is its top pixel row, the rest is empty. */
    val divider = sprite("divider", 220, 7)

    const val PANEL_H = 180

    /** The single-page panel of lobby 2.2–2.4; kept for the same reason as [panel]. */
    @Suppress("unused") val settingsPanel2 = sprite("settings_panel_2", PANEL_W, PANEL_H)

    // ---- /region ----

    /**
     * The first /region of lobby 2.2.6: a 220 px map in a [PANEL_W] panel. No longer drawn, but
     * kept in the pack in place with their sizes frozen, for a lobby still running that version.
     * The test-side `MenuPack` draws the continents from the old 220 px mask.
     */
    @Suppress("unused")
    val legacyRegion =
        listOf(
            sprite("region_panel", PANEL_W, 162),
            sprite("map_sea", 222, 88),
            sprite("map_na", 97, 47),
            sprite("map_sa", 29, 41),
            sprite("map_eu", 51, 27),
            sprite("map_af", 42, 43),
            sprite("map_as", 220, 56),
            sprite("map_oc", 41, 27),
            sprite("map_na_picked", 97, 47),
            sprite("map_eu_picked", 51, 27),
            sprite("map_as_picked", 220, 56),
            sprite("map_oc_picked", 41, 27),
        )

    /** A datacentre: a 3 px dot on the glyph's top rows (a glyph is at least 7 px tall). */
    val zone = sprite("map_zone", 3, 7)

    /** The /region panel: wider than a glyph can be, so drawn as a left and a right half. */
    const val REGION_W = 352
    const val REGION_H = 189

    val regionPanelLeft = sprite("region_panel_l", REGION_W / 2, REGION_H)
    val regionPanelRight = sprite("region_panel_r", REGION_W / 2, REGION_H)

    /** The sea behind [WorldMap] with a 1 px slot border, in two halves like the panel. */
    const val SEA_W = WorldMap.WIDTH + 2

    val mapSeaLeft = sprite("map_sea_l", SEA_W / 2, WorldMap.height + 2)
    val mapSeaRight = sprite("map_sea_r", SEA_W / 2, WorldMap.height + 2)

    /** Each continent's land at its [WorldMap.bounds]. */
    val continents =
        WorldMap.Continent.entries.associateWith { continent ->
            WorldMap.bounds(continent).let { sprite("map2_${continent.code}", it.w, it.h) }
        }

    /** The same land, highlighted, for a picked continent; for lobbies of that time only. */
    val continentsPicked =
        WorldMap.Continent.FIRST_PICKS.associateWith { continent ->
            WorldMap.bounds(continent).let { sprite("map2_${continent.code}_picked", it.w, it.h) }
        }

    // ---- tabbed settings, after the /region map so its glyphs keep their indices: a tab rail on
    // the left, the open tab's panel right of it ----

    const val NAV_W = 80
    const val NAV_BUTTON_W = 68
    const val TABS_H = 153

    val navPanel = sprite("nav_panel", NAV_W, TABS_H)
    val tabsContentPanel = sprite("tabs_content_panel", PANEL_W, TABS_H)
    val navButton = sprite("nav_button", NAV_BUTTON_W, 18)
    val navSelected = sprite("nav_selected", NAV_BUTTON_W, 18)

    /**
     * /settings with the world map as a tab: every tab is the map's size, so the dialog does not
     * jump when switching. The content panel is [regionPanelLeft] + [regionPanelRight]; the rail
     * grows to match.
     */
    val navPanelTall = sprite("nav_panel_2", NAV_W, REGION_H)

    /** A row across the whole content panel: wider than a glyph can be, so two halves. */
    const val ROW_W = WorldMap.WIDTH

    val rowWideLeft = sprite("row_wide_l", ROW_W / 2, 18)
    val rowWideRight = sprite("row_wide_r", ROW_W / 2, 18)

    // ---- the region tab with depth: shaded land, name tags, a status row and hover cards ----

    /**
     * Every tab's height once the region tab has its two-line status row. A footer line would not
     * fit: 1080p at GUI scale 4 leaves about 195 px for a dialog body before it scrolls.
     */
    const val TAB_H = 195

    val navPanel3 = sprite("nav_panel_3", NAV_W, TAB_H)
    val contentLeft = sprite("tabs_content_3_l", REGION_W / 2, TAB_H)
    val contentRight = sprite("tabs_content_3_r", REGION_W / 2, TAB_H)

    /** The sea with a gradient, shallows along the coasts and the land's drop shadow baked in. */
    val seaLeft = sprite("map_sea3_l", SEA_W / 2, WorldMap.height + 2)
    val seaRight = sprite("map_sea3_r", SEA_W / 2, WorldMap.height + 2)

    /** Each continent in its own colour, lit from the top left. */
    val lands =
        WorldMap.Continent.entries.associateWith { continent ->
            WorldMap.bounds(continent).let { sprite("map3_${continent.code}", it.w, it.h) }
        }

    /**
     * The picked continent in gold with a 1 px white outline, so one px larger on every side: the
     * first pickable ones here, the rest in [landsPickedLater] at the end, so no glyph moves.
     */
    private val landsPickedFirst = WorldMap.Continent.FIRST_PICKS.associateWith(::pickedLand)

    /** The status row under the map: two lines of text beside an icon. */
    const val STATUS_H = 27

    val statusRowLeft = sprite("row_tall_l", ROW_W / 2, STATUS_H)
    val statusRowRight = sprite("row_tall_r", ROW_W / 2, STATUS_H)

    /** Icons in a slot frame, for the status row: a globe (picked) or signal bars (automatic). */
    const val ICON_W = 20

    val iconGlobe = sprite("icon_globe", ICON_W, ICON_W)
    val iconSignal = sprite("icon_signal", ICON_W, ICON_W)

    /** The pointing hand beside the hint. */
    val iconHand = sprite("icon_hand", 9, 9)

    /**
     * Name tags on the map: a dark pill of any width, from two caps and middle strips of 1 … 128 px
     * (like [hits]).
     */
    const val PILL_H = 11

    val pillLeft = sprite("pill_l", 2, PILL_H)
    val pillRight = sprite("pill_r", 2, PILL_H)
    val pillStrips = (0 until 8).map { bit -> sprite("pill_${1 shl bit}", 1 shl bit, PILL_H) }

    /** Each continent's silhouette for its hover card ([WorldMap.cardSize]). */
    val cards =
        WorldMap.Continent.entries.associateWith { continent ->
            WorldMap.cardSize(continent).let { (w, h) -> sprite("card_${continent.code}", w, h) }
        }

    // ---- appended after the region tab shipped: new glyphs go here, never above ----

    /** South America and Africa, pickable since Vultr has datacentres there. */
    private val landsPickedLater =
        WorldMap.Continent.entries
            .filter { it.pickable && it !in WorldMap.Continent.FIRST_PICKS }
            .associateWith(::pickedLand)

    /** Every pickable continent's highlighted land, for [RegionTab]. */
    val landsPicked = landsPickedFirst + landsPickedLater

    /** V4 pieces are small tiles: repeat/crop these to any measured window or popup bounds. */
    val v4FrameFill = sprite("v4_frame_fill", 9, 9)
    val v4FrameTop = sprite("v4_frame_top", 9, 9)
    val v4FrameBottom = sprite("v4_frame_bottom", 9, 9)
    val v4FrameLeft = sprite("v4_frame_left", 3, 9)
    val v4FrameRight = sprite("v4_frame_right", 3, 9)
    val v4Header = sprite("v4_header", 9, 9)
    val v4Card = sprite("v4_card", 9, 9)
    val v4Dim = sprite("v4_dim", 9, 9)
    val v4Close = sprite("v4_close", 18, 18)
    val v4Tab = sprite("v4_tab", 36, 27)
    val v4TabSelected = sprite("v4_tab_selected", 36, 27)
    val v4LanguageOption = sprite("v4_language_option", 126, 18)
    val v4LanguageSelected = sprite("v4_language_selected", 126, 18)
    val v4ModeAutomatic = sprite("v4_mode_automatic", 126, 18)
    val v4ModeManual = sprite("v4_mode_manual", 126, 18)

    /**
     * Native Vanilla pixels in18px sources and logical slots; transparent exterior is intentional.
     */
    val v4Icons =
        listOf(
                "general",
                "region",
                "social",
                "chat",
                "alerts",
                "gameplay",
                "language",
                "friend_requests",
                "private_messages",
                "party_invites",
                "global_chat",
                "party_voice",
                "voice_hints",
                "voice",
                "mention_sound",
                "chat_filter",
                "friend_alerts",
                "match_sound",
                "sidebar",
                "particles",
                "auto_requeue",
                "region_preference",
            )
            .associateWith { name ->
                MenuSprite(
                        "v4_icon_$name",
                        all.size,
                        18,
                        18,
                        sourceSize = 18,
                        inkWidth =
                            when (name) {
                                "general",
                                "chat",
                                "alerts",
                                "language",
                                "private_messages",
                                "global_chat",
                                "friend_alerts",
                                "particles",
                                "auto_requeue" -> 15
                                "gameplay" -> 17
                                else -> 16
                            },
                    )
                    .also { all += it }
            }

    /** One-pixel residual strips let the renderer end a tiled fill at an exact popup x edge. */
    val v4FrameFillEdge = sprite("v4_frame_fill_edge", 1, 9)
    val v4CardEdge = sprite("v4_card_edge", 1, 9)
    val v4HeaderEdge = sprite("v4_header_edge", 1, 9)
    val v4DimEdge = sprite("v4_dim_edge", 1, 9)
    val v4HeaderTall = sprite("v4_header_tall", 9, 27)
    val v4HeaderTallEdge = sprite("v4_header_tall_edge", 1, 27)
    val v4FrameFillTall = sprite("v4_frame_fill_tall", 9, 27)
    val v4FrameFillTallEdge = sprite("v4_frame_fill_tall_edge", 1, 27)
    val v4CardTall = sprite("v4_card_tall", 9, 27)
    val v4CardTallEdge = sprite("v4_card_tall_edge", 1, 27)
    val v4ModeCheck = sprite("v4_mode_check", 6, 7)
    val v4MapBackdrop = sprite("v4_map_backdrop", 9, 144)
    val v4MapBackdropEdge = sprite("v4_map_backdrop_edge", 1, 144)
    val v4LanguageWide = sprite("v4_language_wide", 144, 18)
    val v4LanguageWideSelected = sprite("v4_language_wide_selected", 144, 18)

    val v4LanguageChevron = sprite("v4_language_chevron", 7, 7)

    // Compact surfaces append glyphs; all pre-V4 registrations and artwork remain frozen.
    val v4CompactFrameFill = sprite("v4_compact_frame_fill", 9, 36)
    val v4CompactFrameFillEdge = sprite("v4_compact_frame_fill_edge", 1, 36)
    val v4CompactCard = sprite("v4_compact_card", 9, 36)
    val v4CompactCardLong = sprite("v4_compact_card_long", 9, 45)
    val v4CompactCardLongEdge = sprite("v4_compact_card_long_edge", 1, 45)
    val v4CompactCardEdge = sprite("v4_compact_card_edge", 1, 36)
    val v4CompactFrameTop = sprite("v4_compact_frame_top", 9, 9)
    val v4CompactFrameBottom = sprite("v4_compact_frame_bottom", 9, 9)
    val v4CompactFrameLeft = sprite("v4_compact_frame_left", 3, 9)
    val v4CompactFrameRight = sprite("v4_compact_frame_right", 3, 9)
    val v4CompactTab = sprite("v4_compact_tab", 36, 27)
    val v4CompactTabSelected = sprite("v4_compact_tab_selected", 36, 27)
    val v4CompactLanguage = sprite("v4_compact_language", 126, 18)

    val toggleOn = sprite("v4_vanilla_toggle_on", 28, 14)
    val toggleOff = sprite("v4_vanilla_toggle_off", 28, 14)

    val v4InventoryTopLeft = sprite("v4_inventory_top_left", 9, 9)
    val v4InventoryTopRight = sprite("v4_inventory_top_right", 9, 9)
    val v4InventoryBottomLeft = sprite("v4_inventory_bottom_left", 9, 9)
    val v4InventoryBottomRight = sprite("v4_inventory_bottom_right", 9, 9)
    val conceptMap =
        listOf("en", "de", "fr", "es")
            .flatMap { locale ->
                (listOf("auto") + WorldMap.Continent.entries.map { it.code }).map { code ->
                    "$locale/$code" to
                        (0..2).map { part ->
                            sprite("v4_concept_map_${locale}_${code}_$part", 122, 146)
                        }
                }
            }
            .toMap()
    val conceptMapBackdrop = sprite("v4_concept_map_backdrop", 9, 162)
    val conceptMapBackdropEdge = sprite("v4_concept_map_backdrop_edge", 1, 162)
    val conceptPopupOption = sprite("v4_concept_language_wide", 190, 18)
    val conceptPopupSelected = sprite("v4_concept_language_wide_selected", 190, 18)
    val conceptPopupBody = sprite("v4_concept_popup_body", 9, 180)
    val conceptPopupBodyEdge = sprite("v4_concept_popup_body_edge", 1, 180)
    val conceptCard = sprite("v4_concept_card", 9, 36)
    val conceptCardEdge = sprite("v4_concept_card_edge", 1, 36)
    val conceptLanguage = sprite("v4_concept_language", 96, 18)
    val conceptIcons =
        v4Icons.keys.associateWith { name -> sprite("v4_concept_icon_$name", 24, 24) }

    val v4InventoryTopEdge = sprite("v4_frame_top_edge", 1, 9)
    val v4InventoryBottomEdge = sprite("v4_frame_bottom_edge", 1, 9)

    val alignedNavigation = sprite("v4_aligned_navigation", 9, 72)
    val alignedNavigationEdge = sprite("v4_aligned_navigation_edge", 1, 72)
    val alignedTab = sprite("v4_aligned_tab", 36, 36)
    val alignedTabSelected = sprite("v4_aligned_tab_selected", 36, 36)
    val alignedClose = sprite("v4_aligned_close", 18, 18)
    val alignedModeAutomatic = sprite("v4_aligned_mode_automatic", 162, 18)
    val alignedModeManual = sprite("v4_aligned_mode_manual", 162, 18)

    val materialHeader = sprite("v4_material_header", 9, 27)
    val materialHeaderEdge = sprite("v4_material_header_edge", 1, 27)
    val materialPopupHeader = sprite("v4_material_popup_header", 9, 27)
    val materialPopupHeaderEdge = sprite("v4_material_popup_header_edge", 1, 27)
    val materialTop = sprite("v4_material_top", 9, 9)
    val materialTopEdge = sprite("v4_material_top_edge", 1, 9)
    val materialTopLeft = sprite("v4_material_top_left", 9, 9)
    val materialTopRight = sprite("v4_material_top_right", 9, 9)
    val materialTab = sprite("v4_material_tab", 36, 36)
    val materialTabSelected = sprite("v4_material_tab_selected", 36, 36)
    val hubBack =
        MenuSprite(
            "hub_back",
            6,
            18,
            18,
            font = net.kyori.adventure.key.Key.key("grounds", "menu/hub"),
        )
    val materialClose = sprite("v4_material_close", 18, 18)
    val materialModeAutomatic = sprite("v4_material_mode_automatic", 162, 18)
    val materialModeManual = sprite("v4_material_mode_manual", 162, 18)
    val materialLanguage = sprite("v4_material_language", 96, 18)
    val materialLanguageMedium = sprite("v4_material_language_medium", 126, 18)
    val materialLanguageWide = sprite("v4_material_language_wide", 144, 18)
    val materialPopupOption = sprite("v4_material_popup_option", 190, 18)
    val materialPopupSelected = sprite("v4_material_popup_selected", 190, 18)

    val paddedCards =
        (36..252 step 9).associateWith { height ->
            sprite("v4_padded_card_$height", 9, height) to
                sprite("v4_padded_card_${height}_edge", 1, height)
        }
    val paddedCardBand = sprite("v4_padded_card_band", 9, 9)
    val paddedCardBandEdge = sprite("v4_padded_card_band_edge", 1, 9)

    val materialTabShort = sprite("v4_material_tab_short", 36, 27)
    val materialTabShortSelected = sprite("v4_material_tab_short_selected", 36, 27)

    val materialTabSquare32 = sprite("v4_material_tab_square32", 32, 32)
    val materialTabSquare32Selected = sprite("v4_material_tab_square32_selected", 32, 32)

    val materialTabSquare28 = sprite("v4_material_tab_square28", 28, 28)
    val materialTabSquare28Selected = sprite("v4_material_tab_square28_selected", 28, 28)
    val navigation28Icons =
        listOf("general", "region", "social", "chat", "alerts", "gameplay").associateWith { name ->
            sprite("v4_navigation28_icon_$name", 20, 20)
        }

    val regionMapBackdrop = sprite("v4_region_map_backdrop", 9, 153)
    val regionMapBackdropEdge = sprite("v4_region_map_backdrop_edge", 1, 153)

    val popupSurface = sprite("v4_popup_surface", 234, 207)

    // A separate font keeps the complete published ART namespace and its reserved range intact.
    val currentIcons =
        v4Icons.keys.associateWith { name -> currentSprite("v4_current_icon_$name", 24, 24) }
    val currentNavigationIcons =
        navigation28Icons.keys.associateWith { name ->
            currentSprite("v4_current_nav_$name", 20, 20)
        }
    val currentPopupLanguage = currentSprite("v4_current_popup_language", 18, 18)

    // Append to the current font so published legacy artwork and glyphs remain unchanged.
    val materialPopupSelectedGold = currentSprite("v4_material_popup_selected_gold", 190, 18)
    val materialModeWideAutomatic = currentSprite("v4_material_mode_wide_automatic", 198, 18)
    val materialModeWideManual = currentSprite("v4_material_mode_wide_manual", 198, 18)
    val materialModeCheckDark = currentSprite("v4_material_mode_check_dark", 6, 7)

    private fun currentSprite(name: String, width: Int, height: Int): MenuSprite =
        MenuSprite(
                name,
                all.size,
                width,
                height,
                font = MenuFonts.CURRENT_ART,
                glyphIndex = all.count { it.font == MenuFonts.CURRENT_ART },
            )
            .also { all += it }

    private fun pickedLand(continent: WorldMap.Continent) =
        WorldMap.bounds(continent).let {
            sprite("map3_${continent.code}_picked", it.w + 2, it.h + 2)
        }

    private fun sprite(name: String, width: Int, height: Int): MenuSprite {
        // ascent is 7 - dy and must not exceed the height, so a glyph needs to be ≥ 7 px tall
        require(height in 7..256 && width <= 256) { "sprite $name cannot be a font glyph" }
        return MenuSprite(name, all.size, width, height).also { all += it }
    }
}

package gg.grounds.player.settings

import java.awt.image.BufferedImage

/** Actual Vanilla inventory, background and widget pixels, at native pixel scale. */
internal object SettingsArtwork {
    fun image(sprite: MenuSprite): BufferedImage {
        if (sprite.font == MenuFonts.CURRENT_ART)
            return if (sprite.name.startsWith("v4_material_")) material(sprite)
            else CurrentIconSource.image(sprite)
        if (sprite == MenuArt.popupSurface) {
            return BufferedImage(sprite.width, sprite.height, BufferedImage.TYPE_INT_ARGB).apply {
                val g = createGraphics()
                fun tile(source: MenuSprite, x: Int, y: Int, width: Int, height: Int) {
                    val original = image(source)
                    for (dy in 0 until height step original.height) for (dx in
                        0 until width step original.width) g.drawImage(
                        original,
                        x + dx,
                        y + dy,
                        null,
                    )
                }
                tile(MenuArt.materialPopupHeader, 0, 0, width, 27)
                tile(MenuArt.conceptPopupBody, 0, 27, width, height - 27)
                tile(MenuArt.materialTop, 9, 0, width - 18, 9)
                tile(MenuArt.v4CompactFrameBottom, 9, height - 9, width - 18, 9)
                tile(MenuArt.v4CompactFrameLeft, 0, 9, 3, height - 18)
                tile(MenuArt.v4CompactFrameRight, width - 3, 9, 3, height - 18)
                g.dispose()
                // Replace the alpha cutouts as well as native corner ink. SrcOver would
                // leave rectangular filler visible behind the transparent outer pixels.
                for ((corner, x, y) in
                    listOf(
                        Triple(MenuArt.materialTopLeft, 0, 0),
                        Triple(MenuArt.materialTopRight, width - 9, 0),
                        Triple(MenuArt.v4InventoryBottomLeft, 0, height - 9),
                        Triple(MenuArt.v4InventoryBottomRight, width - 9, height - 9),
                    )) {
                    val pixels = image(corner)
                    for (cy in 0 until 9) for (cx in 0 until 9) setRGB(
                        x + cx,
                        y + cy,
                        pixels.getRGB(cx, cy),
                    )
                }
            }
        }
        if (sprite.name.startsWith("v4_padded_card_")) {
            val body =
                VanillaMaterials.tile(
                    "gui/container/inventory.png",
                    80,
                    40,
                    9,
                    9,
                    sprite.width,
                    sprite.height,
                )
            val face = VanillaMaterials.tint(body, 175, 175, 175, 198)
            for (y in
                0 until
                    sprite.height -
                        (if ("band" in sprite.name) 0 else SettingsLayout.FACE_GAP)) for (x in
                0 until sprite.width) body.setRGB(x, y, face.getRGB(x, y))
            return body
        }
        if (sprite.name.startsWith("v4_material_")) return material(sprite)
        if (sprite.name.startsWith("v4_concept_map_") && !sprite.name.contains("backdrop")) {
            val parts = sprite.name.removePrefix("v4_concept_map_").split('_')
            val translations =
                gg.grounds.i18n.Translations.forBundle(
                    "gg.grounds.player.settings.messages",
                    SettingsMenu::class.java.classLoader,
                )
            val text = SettingsMenu.textFor(translations, java.util.Locale.forLanguageTag(parts[0]))
            val source = BodyCanvas(332, 132)
            RegionTab.draw(
                source,
                1,
                parts[1].takeUnless { it == "auto" },
                emptySet(),
                text,
                mapY = 1,
                showStatus = false,
                mapHint = "",
                showPointer = false,
                hintY = -18,
            )
            val native = ConceptCompositionPreviewTest().nativePreview(source)
            return BufferedImage(366, 146, BufferedImage.TYPE_INT_ARGB)
                .apply {
                    val g = createGraphics()
                    g.setRenderingHint(
                        java.awt.RenderingHints.KEY_INTERPOLATION,
                        java.awt.RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR,
                    )
                    g.drawImage(native, 0, 0, 366, 146, 0, 0, 332, 132, null)
                    g.dispose()
                }
                .getSubimage(parts[2].toInt() * 122, 0, 122, 146)
        }
        if (sprite.sourceSize != null)
            return VanillaMaterials.icon(sprite.name.removePrefix("v4_icon_"))
        if (
            sprite.name.startsWith("v4_concept_icon_") ||
                sprite.name.startsWith("v4_navigation28_icon_")
        ) {
            val compact = sprite.name.startsWith("v4_navigation28_icon_")
            val name =
                sprite.name.removePrefix("v4_concept_icon_").removePrefix("v4_navigation28_icon_")
            val source =
                VanillaMaterials.icon(
                    if (name == "voice_hints") "concept_voice_hints" else name,
                    32,
                )
            var left = source.width
            var top = source.height
            var right = 0
            var bottom = 0
            for (y in 0 until source.height) for (x in 0 until source.width) if (
                source.getRGB(x, y) ushr 24 != 0
            ) {
                left = minOf(left, x)
                top = minOf(top, y)
                right = maxOf(right, x + 1)
                bottom = maxOf(bottom, y + 1)
            }
            val factor = (if (compact) 18.0 else 20.0) / maxOf(right - left, bottom - top)
            val width = kotlin.math.round((right - left) * factor).toInt()
            val height = kotlin.math.round((bottom - top) * factor).toInt()
            return BufferedImage(sprite.width, sprite.height, BufferedImage.TYPE_INT_ARGB).apply {
                val g = createGraphics()
                g.setRenderingHint(
                    java.awt.RenderingHints.KEY_INTERPOLATION,
                    java.awt.RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR,
                )
                g.drawImage(
                    source.getSubimage(left, top, right - left, bottom - top),
                    (sprite.width - width) / 2,
                    (sprite.height - height) / 2,
                    width,
                    height,
                    null,
                )
                g.dispose()
                // Bitmap-font advances scan nonzero alpha; preserve the declared padded width.
                setRGB(sprite.width - 1, sprite.height - 1, 0x01ffffff)
            }
        }
        val w = sprite.width
        val h = sprite.height
        val name =
            sprite.name
                .removeSuffix("_edge")
                .removePrefix("v4_compact_")
                .removePrefix("v4_aligned_")
                .removePrefix("v4_")
        fun body() = VanillaMaterials.tile("gui/container/inventory.png", 80, 40, 9, 9, w, h)
        fun button(selected: Boolean = false) =
            VanillaMaterials.classicButton(w, h, if (selected) 0xe6bb36 else 0x949494)
        fun inventoryCorner(sx: Int, sy: Int) =
            VanillaMaterials.tile("gui/container/inventory.png", sx, sy, 9, 9, w, h).apply {
                // The first inventory slot starts at7,7: retain the complete five-pixel
                // outer transition, not unrelated slot content inside the corner crop.
                val cleanBody = body().getRGB(0, 0)
                for (y in 0 until h) for (x in 0 until w) {
                    val innerX = if (sx == 0) x >= 5 else x < 4
                    val innerY = if (sy == 0) y >= 5 else y < 4
                    if (innerX && innerY) setRGB(x, y, cleanBody)
                }
            }
        fun selectedButton() = button(true)
        return when (name) {
            "navigation",
            "concept_map_backdrop",
            "region_map_backdrop",
            "concept_popup_body",
            "frame_fill",
            "frame_fill_tall",
            "map_backdrop" -> body()
            "concept_card" ->
                body().apply {
                    val band = VanillaMaterials.tint(body(), 175, 175, 175, 198)
                    for (y in 0 until 31) for (x in 0 until w) setRGB(x, y, band.getRGB(x, y))
                }
            "concept_language" -> button()
            "card",
            "card_tall",
            "card_long" -> body()
            "header",
            "header_tall" -> VanillaMaterials.tint(body(), 78, 78, 78, 198)
            "inventory_top_left" -> inventoryCorner(0, 0)
            "inventory_top_right" -> inventoryCorner(167, 0)
            "inventory_bottom_left" -> inventoryCorner(0, 157)
            "inventory_bottom_right" -> inventoryCorner(167, 157)
            "frame_top" -> VanillaMaterials.tile("gui/container/inventory.png", 80, 0, 9, 9, w, h)
            "frame_bottom" ->
                body().apply {
                    val source = VanillaMaterials.texture("gui/container/inventory.png")
                    for (y in h - 3 until h) for (x in 0 until w) setRGB(
                        x,
                        y,
                        source.getRGB(80 + x % 9, 163 + y - (h - 3)),
                    )
                }
            "frame_left" -> VanillaMaterials.tile("gui/container/inventory.png", 0, 30, 3, 9, w, h)
            "frame_right" ->
                VanillaMaterials.tile("gui/container/inventory.png", 173, 30, 3, 9, w, h)
            "dim" ->
                VanillaMaterials.tint(body(), 0, 0, 0).apply {
                    for (y in 0 until h) for (x in 0 until w) setRGB(x, y, 0x80000000.toInt())
                }
            "tab",
            "language",
            "language_option",
            "language_wide",
            "concept_language_wide" -> button()
            "tab_selected" -> selectedButton()
            "language_selected",
            "language_wide_selected",
            "concept_language_wide_selected" ->
                button().apply {
                    VanillaMaterials.paste(this, VanillaMaterials.marker(9, 8), w - 12, 5)
                }
            "mode_automatic",
            "mode_manual" ->
                button().apply {
                    val selected = selectedButton()
                    for (y in 0 until h) for (x in 0 until w) {
                        if ((x < w / 2) == name.endsWith("automatic"))
                            setRGB(x, y, selected.getRGB(x, y))
                        if (x == w / 2)
                            setRGB(
                                x,
                                y,
                                VanillaMaterials.texture("gui/sprites/widget/button.png")
                                    .getRGB(0, y.coerceAtMost(19)),
                            )
                    }
                }
            "mode_check" -> VanillaMaterials.gold(VanillaMaterials.marker(w, h))
            "close" ->
                VanillaMaterials.classicButton(w, h, 0xb94646).apply {
                    val source = VanillaMaterials.texture("gui/sprites/widget/cross_button.png")
                    for (y in 3..10) for (x in 3..10) {
                        val pixel = source.getRGB(x, y)
                        if ((pixel and 0xffffff) >= 0xe0e0e0) setRGB(x + 2, y + 2, pixel)
                    }
                }
            "language_chevron" ->
                BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB).apply {
                    for (y in 1..4) for (x in y - 1..7 - y) setRGB(x, y, -1)
                }
            "vanilla_toggle_on",
            "vanilla_toggle_off" -> {
                val track = VanillaMaterials.nineSlice("gui/sprites/widget/slider.png", w, h)
                val out =
                    if (name.endsWith("on")) VanillaMaterials.tint(track, 56, 130, 40, 46)
                    else track
                VanillaMaterials.paste(
                    out,
                    VanillaMaterials.nineSlice("gui/sprites/widget/slider_handle.png", 10, 12),
                    if (name.endsWith("on")) w - 11 else 1,
                    1,
                )
                out
            }
            else -> error("Missing Vanilla material derivation ${sprite.name}")
        }
    }

    /** New appended materials only; legacy and earlier registered artwork stays byte-stable. */
    private fun material(sprite: MenuSprite): BufferedImage {
        val name = sprite.name.removePrefix("v4_material_").removeSuffix("_edge")
        val w = sprite.width
        val h = sprite.height
        fun widget(color: Int? = null, width: Int = w): BufferedImage {
            val native = VanillaMaterials.nineSlice("gui/sprites/widget/button.png", width, h)
            if (color == null) return native
            val tinted =
                VanillaMaterials.tint(
                    native,
                    color shr 16 and 255,
                    color shr 8 and 255,
                    color and 255,
                    112,
                )
            // Keep the original one-pixel outer outline; retain source grain and bevel within it.
            for (y in 1 until h - 1) for (x in 1 until width - 1) native.setRGB(
                x,
                y,
                tinted.getRGB(x, y),
            )
            return native
        }
        fun grain(x: Int, y: Int): Int {
            val source = VanillaMaterials.texture("gui/sprites/widget/button.png")
            val gray = (source.getRGB(40 + x % 96, 5 + y % 10) and 255) * 62 / 112
            return 0xff000000.toInt() or (gray shl 16) or (gray shl 8) or gray
        }
        fun separator(y: Int): Int {
            if (y == h - 1)
                return VanillaMaterials.texture("gui/sprites/widget/button.png").getRGB(100, 19)
            val gray =
                (VanillaMaterials.texture("gui/sprites/widget/button.png").getRGB(100, 18) and
                    255) * 62 / 112
            return 0xff000000.toInt() or (gray shl 16) or (gray shl 8) or gray
        }
        return when (name) {
            "header",
            "popup_header" ->
                BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB).apply {
                    for (y in 0 until h) for (x in 0 until w) setRGB(
                        x,
                        y,
                        if (y >= h - 2) separator(y)
                        else grain(x, y + if (name == "header") 9 else 0),
                    )
                }
            "top",
            "top_left",
            "top_right" -> {
                val source =
                    when (name) {
                        "top_left" -> image(MenuArt.v4InventoryTopLeft)
                        "top_right" -> image(MenuArt.v4InventoryTopRight)
                        else ->
                            VanillaMaterials.tile("gui/container/inventory.png", 80, 0, 9, 9, w, h)
                    }
                for (y in 3 until h) for (x in 0 until w) {
                    if (
                        name == "top" ||
                            (name == "top_left" && x >= 3) ||
                            (name == "top_right" && x < 6)
                    )
                        source.setRGB(x, y, grain(x, y))
                }
                source
            }
            "tab_selected",
            "tab_short_selected",
            "tab_square32_selected",
            "tab_square28_selected" -> widget(0xe6bb36)
            "close" ->
                widget(0xb94646).apply {
                    val source = VanillaMaterials.texture("gui/sprites/widget/cross_button.png")
                    for (y in 3..10) for (x in 3..10) {
                        val pixel = source.getRGB(x, y)
                        if ((pixel and 0xffffff) >= 0xe0e0e0) setRGB(x + 2, y + 2, pixel)
                    }
                }
            "mode_automatic",
            "mode_manual",
            "mode_wide_automatic",
            "mode_wide_manual" ->
                BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB).apply {
                    val g = createGraphics()
                    g.drawImage(
                        widget(if (name.endsWith("_automatic")) 0xe6bb36 else null, w / 2),
                        0,
                        0,
                        null,
                    )
                    g.drawImage(
                        widget(if (name.endsWith("_manual")) 0xe6bb36 else null, w / 2),
                        w / 2,
                        0,
                        null,
                    )
                    g.dispose()
                }
            "mode_check_dark" ->
                VanillaMaterials.marker(w, h).apply {
                    for (y in 0 until h) for (x in 0 until w) {
                        val alpha = getRGB(x, y) and -0x1000000
                        setRGB(x, y, if (alpha == 0) 0 else alpha or 0x101010)
                    }
                }
            "popup_selected_gold" ->
                widget(0xe6bb36).apply {
                    val marker = VanillaMaterials.marker(9, 8)
                    for (y in 0 until marker.height) for (x in 0 until marker.width) {
                        val alpha = marker.getRGB(x, y) and -0x1000000
                        marker.setRGB(x, y, alpha or 0x101010)
                    }
                    VanillaMaterials.paste(
                        this,
                        marker,
                        w - marker.width - 9,
                        (h - marker.height) / 2,
                    )
                }
            "popup_selected" ->
                widget().apply {
                    VanillaMaterials.paste(this, VanillaMaterials.marker(9, 8), w - 12, 5)
                }
            else -> widget()
        }
    }
}

package gg.grounds.player.settings

import java.awt.image.BufferedImage

/** Actual Vanilla inventory, background and widget pixels, at native pixel scale. */
internal object SettingsArtwork {
    fun image(sprite: MenuSprite): BufferedImage {
        if (sprite.sourceSize != null)
            return VanillaMaterials.icon(sprite.name.removePrefix("v4_icon_"))
        val w = sprite.width
        val h = sprite.height
        val name = sprite.name.removeSuffix("_edge").removePrefix("v4_compact_").removePrefix("v4_")
        fun body() = VanillaMaterials.tile("gui/container/inventory.png", 80, 40, 9, 9, w, h)
        fun button(selected: Boolean = false) = VanillaMaterials.containerButton(w, h, selected)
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
        fun selectedButton() =
            button(true).apply {
                val gold = VanillaMaterials.gold(this)
                for (y in 1 until h - 1) for (x in 1 until w - 1) setRGB(x, y, gold.getRGB(x, y))
            }
        return when (name) {
            "frame_fill",
            "frame_fill_tall",
            "map_backdrop" -> body()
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
            "language_wide" -> button()
            "tab_selected" -> selectedButton()
            "language_selected",
            "language_wide_selected" ->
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
                                VanillaMaterials.texture(
                                        "gui/sprites/container/beacon/button_selected.png"
                                    )
                                    .getRGB(0, y.coerceAtMost(21)),
                            )
                    }
                }
            "mode_check" -> VanillaMaterials.gold(VanillaMaterials.marker(w, h))
            "close" ->
                button().apply {
                    val red = VanillaMaterials.tint(this, 185, 70, 70, 139)
                    for (y in 1 until h - 1) for (x in 1 until w - 1) setRGB(x, y, red.getRGB(x, y))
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
}

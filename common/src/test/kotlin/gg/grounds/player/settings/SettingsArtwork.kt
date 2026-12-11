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
        fun button() = VanillaMaterials.nineSlice("gui/sprites/widget/button.png", w, h)
        return when (name) {
            "frame_fill",
            "frame_fill_tall",
            "map_backdrop" -> body()
            "card",
            "card_tall",
            "card_long" -> VanillaMaterials.tint(body(), 101, 101, 101)
            "header",
            "header_tall" ->
                VanillaMaterials.tile(
                    "gui/sprites/friends/background_dark.png",
                    100,
                    10,
                    9,
                    9,
                    w,
                    h,
                )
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
            "tab_selected" -> VanillaMaterials.gold(button())
            "language_selected",
            "language_wide_selected" ->
                button().apply {
                    VanillaMaterials.paste(this, VanillaMaterials.marker(9, 8), w - 12, 5)
                }
            "mode_automatic",
            "mode_manual" ->
                button().apply {
                    val selected = VanillaMaterials.gold(this)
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
            "mode_check" -> VanillaMaterials.marker(w, h)
            "close" ->
                VanillaMaterials.tint(button(), 185, 70, 70).apply {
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
                    if (name.endsWith("on")) VanillaMaterials.tint(track, 56, 130, 40, 115)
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

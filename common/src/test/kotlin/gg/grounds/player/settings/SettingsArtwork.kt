package gg.grounds.player.settings

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.image.BufferedImage

/**
 * Deterministic pixel/vector source renderer. No system fonts, gradients or platform antialiasing.
 */
internal object SettingsArtwork {
    fun image(sprite: MenuSprite): BufferedImage {
        if (sprite.sourceSize != null)
            return PhosphorIcons.image(sprite.name.removePrefix("v4_icon_"))
        val image = BufferedImage(sprite.width, sprite.height, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        tile(g, sprite)
        g.dispose()
        return image
    }

    private fun tile(g: Graphics2D, s: MenuSprite) {
        val w = s.width
        val h = s.height
        fun fill(color: Int, x: Int = 0, y: Int = 0, width: Int = w, height: Int = h) {
            g.color = Color(color, true)
            g.fillRect(x, y, width, height)
        }
        if (s.name.startsWith("v4_compact_")) {
            when (s.name.removeSuffix("_edge")) {
                "v4_compact_frame_fill" -> fill(0xffc6c6c6.toInt())
                "v4_compact_card",
                "v4_compact_card_long" -> fill(0xffb3b3b3.toInt())
                "v4_compact_frame_top" -> {
                    fill(0xffc6c6c6.toInt())
                    fill(0xff171717.toInt(), 0, 0, w, 1)
                    fill(0xffffffff.toInt(), 0, 1, w, 2)
                }
                "v4_compact_frame_bottom" -> {
                    fill(0xffc6c6c6.toInt())
                    fill(0xff555555.toInt(), 0, h - 3, w, 2)
                    fill(0xff171717.toInt(), 0, h - 1, w, 1)
                }
                "v4_compact_frame_left" -> {
                    fill(0xff171717.toInt(), 0, 0, 1, h)
                    fill(0xffffffff.toInt(), 1, 0, 2, h)
                }
                "v4_compact_frame_right" -> {
                    fill(0xff555555.toInt(), 0, 0, 2, h)
                    fill(0xff171717.toInt(), 2, 0, 1, h)
                }
                else -> {
                    fill(0xff171717.toInt())
                    fill(0xffc8c8c8.toInt(), 1, 1, w - 2, h - 2)
                    fill(0xff414141.toInt(), 3, 3, w - 4, h - 4)
                    val face =
                        if (s.name.endsWith("selected")) 0xffe6b438.toInt() else 0xff707070.toInt()
                    fill(face, 3, 3, w - 6, h - 6)
                }
            }
            return
        }
        when (s.name.removeSuffix("_edge")) {
            "v4_frame_fill",
            "v4_frame_fill_tall",
            "v4_map_backdrop" -> fill(0xffc6c6c6.toInt())
            "v4_card",
            "v4_card_tall" -> fill(0xffb3b3b3.toInt())
            "v4_language_chevron" -> {
                fill(0xffffffff.toInt(), 0, 1, 7, 1)
                fill(0xffffffff.toInt(), 1, 2, 5, 1)
                fill(0xffffffff.toInt(), 2, 3, 3, 1)
                fill(0xffffffff.toInt(), 3, 4, 1, 1)
            }
            "v4_dim" -> fill(0x80000000.toInt())
            "v4_header",
            "v4_header_tall" -> fill(0xff373737.toInt())
            "v4_frame_top" -> {
                fill(0xffc6c6c6.toInt())
                fill(0xff171717.toInt(), 0, 0, w, 1)
                fill(0xffffffff.toInt(), 0, 1, w, 1)
            }
            "v4_frame_bottom" -> {
                fill(0xffc6c6c6.toInt())
                fill(0xff555555.toInt(), 0, h - 2, w, 1)
                fill(0xff171717.toInt(), 0, h - 1, w, 1)
            }
            "v4_frame_left" -> {
                fill(0xffc6c6c6.toInt())
                fill(0xff171717.toInt(), 0, 0, 1, h)
                fill(0xffffffff.toInt(), 1, 0, 1, h)
            }
            "v4_frame_right" -> {
                fill(0xffc6c6c6.toInt())
                fill(0xff555555.toInt(), w - 2, 0, 1, h)
                fill(0xff171717.toInt(), w - 1, 0, 1, h)
            }
            "v4_mode_check" -> {
                g.color = Color(0xff282828.toInt(), true)
                g.drawLine(0, 3, 2, 5)
                g.drawLine(2, 5, 5, 1)
            }
            else -> {
                fill(0xff171717.toInt())
                val face =
                    when (s.name) {
                        "v4_close" -> 0xffb74c4c.toInt()
                        "v4_tab_selected" -> 0xffe6b438.toInt()
                        else -> 0xff707070.toInt()
                    }
                fill(0xffbbbbbb.toInt(), 1, 1, w - 2, h - 2)
                fill(0xff414141.toInt(), 2, 2, w - 3, h - 3)
                fill(face, 2, 2, w - 4, h - 4)
                if (s.name == "v4_close") {
                    g.color = Color.WHITE
                    g.stroke = BasicStroke(2f)
                    g.drawLine(5, 5, 12, 12)
                    g.drawLine(12, 5, 5, 12)
                }
                if (s.name.startsWith("v4_mode_")) {
                    fill(0xff313131.toInt(), w / 2, 1, 1, h - 2)
                    val x = if (s.name.endsWith("automatic")) 2 else w / 2 + 1
                    fill(0xffe6b438.toInt(), x, 2, w / 2 - 3, h - 4)
                }
                if (s.name == "v4_language_selected" || s.name == "v4_language_wide_selected") {
                    g.color = Color(0xffd64b)
                    g.stroke = BasicStroke(2f)
                    g.drawLine(w - 16, 9, w - 12, 13)
                    g.drawLine(w - 12, 13, w - 6, 5)
                }
            }
        }
    }
}

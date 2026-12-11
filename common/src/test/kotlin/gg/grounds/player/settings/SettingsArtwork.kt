package gg.grounds.player.settings

import com.google.gson.JsonParser
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.Polygon
import java.awt.image.BufferedImage

/**
 * Deterministic pixel/vector source renderer. No system fonts, gradients or platform antialiasing.
 */
internal object SettingsArtwork {
    private val icons by lazy {
        val stream =
            checkNotNull(javaClass.getResourceAsStream("/menu-pack-source/settings/icons.json"))
        stream.bufferedReader().use { JsonParser.parseReader(it).asJsonObject }
    }

    fun image(sprite: MenuSprite): BufferedImage {
        val size = sprite.sourceSize
        val image =
            BufferedImage(size ?: sprite.width, size ?: sprite.height, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        if (size != null) icon(g, sprite.name.removePrefix("v4_icon_")) else tile(g, sprite)
        g.dispose()
        return image
    }

    private fun icon(g: Graphics2D, name: String) {
        val source = icons.getAsJsonObject(name)
        g.stroke = BasicStroke(3f, BasicStroke.CAP_SQUARE, BasicStroke.JOIN_MITER)
        source.getAsJsonArray("polygons").forEach { shape ->
            val points = shape.asJsonArray.map { it.asInt }
            val polygon =
                Polygon(
                    points.filterIndexed { i, _ -> i % 2 == 0 }.toIntArray(),
                    points.filterIndexed { i, _ -> i % 2 == 1 }.toIntArray(),
                    points.size / 2,
                )
            g.color = Color(source["color"].asString.toInt(16))
            g.fillPolygon(polygon)
            g.color = Color(0x171b20)
            g.drawPolygon(polygon)
        }
        g.color = Color(0x171b20)
        when (source["detail"].asString) {
            "gear" -> {
                g.fillOval(22, 22, 20, 20)
                g.color = Color(0xe6b84a)
                g.fillOval(27, 27, 10, 10)
            }
            "globe",
            "language" -> {
                g.drawOval(19, 10, 26, 44)
                g.drawLine(8, 32, 55, 32)
                g.drawLine(32, 9, 32, 55)
            }
            "chat" -> {
                g.fillRect(15, 19, 33, 4)
                g.fillRect(15, 29, 23, 4)
            }
            "envelope" -> {
                g.drawLine(6, 14, 32, 34)
                g.drawLine(32, 34, 57, 14)
            }
            "shield" -> {
                g.drawLine(19, 32, 28, 42)
                g.drawLine(28, 42, 45, 21)
            }
            "sidebar" -> {
                g.fillRect(39, 10, 3, 44)
                g.fillRect(12, 18, 19, 3)
                g.fillRect(12, 28, 19, 3)
                g.fillRect(12, 38, 19, 3)
            }
        }
    }

    private fun tile(g: Graphics2D, s: MenuSprite) {
        val w = s.width
        val h = s.height
        fun fill(color: Int, x: Int = 0, y: Int = 0, width: Int = w, height: Int = h) {
            g.color = Color(color, true)
            g.fillRect(x, y, width, height)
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
                    fill(0xffb6a36a.toInt(), x, 2, w / 2 - 3, h - 4)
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

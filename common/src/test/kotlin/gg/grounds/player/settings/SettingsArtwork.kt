package gg.grounds.player.settings

import com.google.gson.JsonParser
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.Polygon
import java.awt.geom.Area
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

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
        g.stroke = BasicStroke(4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        if (refinedIcon(g, source["detail"].asString, Color(source["color"].asString.toInt(16))))
            return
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
        if (source["detail"].asString == "sidebar") {
            g.fillRect(39, 10, 3, 44)
            g.fillRect(12, 18, 19, 3)
            g.fillRect(12, 28, 19, 3)
            g.fillRect(12, 38, 19, 3)
        }
    }

    /** Flat silhouettes authored for the 18px bitmap quad; no font or glossy icon shading. */
    private fun refinedIcon(g: Graphics2D, detail: String, color: Color): Boolean {
        val outline = Color(0x171b20)
        fun shape(path: java.awt.Shape, face: Color = color) {
            g.color = face
            g.fill(path)
            g.color = outline
            g.draw(path)
        }
        fun polygon(vararg points: Int) =
            Polygon(
                points.filterIndexed { i, _ -> i % 2 == 0 }.toIntArray(),
                points.filterIndexed { i, _ -> i % 2 == 1 }.toIntArray(),
                points.size / 2,
            )
        when (detail) {
            "globe" -> {
                val globe = Ellipse2D.Double(5.0, 5.0, 54.0, 54.0)
                shape(globe, Color(0x68b5cf))
                val clip = g.clip
                g.clip(globe)
                g.color = Color(0x68a354)
                g.fill(polygon(8, 17, 18, 9, 29, 11, 30, 18, 22, 24, 21, 32, 13, 31, 7, 25))
                g.fill(polygon(19, 34, 30, 33, 35, 41, 28, 55, 24, 55, 24, 46))
                g.fill(polygon(36, 9, 50, 12, 57, 23, 49, 28, 44, 25, 38, 30, 34, 24, 37, 19))
                g.fill(polygon(36, 31, 47, 32, 48, 41, 41, 49, 35, 43, 32, 36))
                g.fill(polygon(48, 46, 57, 46, 57, 53, 49, 54))
                g.clip = clip
                g.color = outline
                g.draw(globe)
            }
            "people" -> {
                for (x in listOf(5, 33)) {
                    val body = Path2D.Double()
                    body.moveTo(x.toDouble(), 58.0)
                    body.lineTo(x.toDouble(), 43.0)
                    body.curveTo(x.toDouble(), 27.0, x + 25.0, 27.0, x + 25.0, 43.0)
                    body.lineTo(x + 25.0, 58.0)
                    body.closePath()
                    shape(body)
                    shape(Ellipse2D.Double(x + 3.0, 7.0, 19.0, 20.0))
                }
            }
            "gear" -> {
                val gear = Path2D.Double()
                for (i in 0 until 32) {
                    val radius = if (i % 4 in 1..2) 27.0 else 21.0
                    val angle = i * PI / 16 - PI / 32
                    val x = 32 + cos(angle) * radius
                    val y = 32 + sin(angle) * radius
                    if (i == 0) gear.moveTo(x, y) else gear.lineTo(x, y)
                }
                gear.closePath()
                val ring = Area(gear)
                ring.subtract(Area(Ellipse2D.Double(23.0, 23.0, 18.0, 18.0)))
                shape(ring)
            }
            "bell" -> {
                shape(Ellipse2D.Double(26.0, 46.0, 12.0, 13.0))
                val bell = Path2D.Double()
                bell.moveTo(7.0, 50.0)
                bell.curveTo(15.0, 43.0, 14.0, 36.0, 16.0, 24.0)
                bell.curveTo(18.0, 9.0, 46.0, 9.0, 48.0, 24.0)
                bell.curveTo(50.0, 36.0, 49.0, 43.0, 57.0, 50.0)
                bell.closePath()
                shape(bell)
                shape(Ellipse2D.Double(28.0, 5.0, 8.0, 8.0))
            }
            "chat" -> {
                shape(polygon(6, 9, 58, 9, 58, 43, 30, 43, 17, 57, 17, 43, 6, 43))
                g.drawLine(16, 20, 47, 20)
                g.drawLine(16, 30, 37, 30)
            }
            "envelope" -> {
                shape(polygon(6, 13, 58, 13, 58, 52, 6, 52))
                g.drawLine(7, 15, 32, 34)
                g.drawLine(32, 34, 57, 15)
            }
            "language" -> {
                shape(polygon(6, 9, 58, 9, 58, 44, 28, 44, 16, 56, 16, 44, 6, 44))
                g.color = Color.WHITE
                g.drawOval(21, 14, 23, 23)
                g.drawOval(27, 14, 10, 23)
                g.drawLine(21, 25, 44, 25)
            }
            "sword" -> {
                shape(polygon(48, 6, 58, 6, 58, 17, 31, 44, 21, 34), Color(0xbcc7d0))
                shape(polygon(10, 30, 15, 25, 39, 49, 33, 55), Color(0xe8ae43))
                shape(polygon(20, 40, 27, 47, 14, 59, 7, 52), Color(0xb67c54))
            }
            "star" -> {
                shape(polygon(30, 6, 37, 25, 55, 32, 37, 39, 30, 58, 23, 39, 5, 32, 23, 25))
                shape(polygon(50, 5, 53, 12, 59, 15, 53, 18, 50, 25, 47, 18, 41, 15, 47, 12))
            }
            "mic" -> {
                shape(java.awt.geom.RoundRectangle2D.Double(22.0, 6.0, 20.0, 34.0, 18.0, 18.0))
                g.drawArc(14, 17, 36, 34, 180, 180)
                g.drawLine(32, 51, 32, 58)
                g.drawLine(22, 58, 42, 58)
            }
            "headphones" -> {
                g.color = outline
                g.stroke = BasicStroke(8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g.drawArc(10, 7, 44, 44, 0, 180)
                g.color = color
                g.stroke = BasicStroke(3f)
                g.drawArc(10, 7, 44, 44, 0, 180)
                g.stroke = BasicStroke(4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                shape(java.awt.geom.RoundRectangle2D.Double(7.0, 29.0, 14.0, 27.0, 6.0, 6.0))
                shape(java.awt.geom.RoundRectangle2D.Double(43.0, 29.0, 14.0, 27.0, 6.0, 6.0))
            }
            "sound" -> {
                shape(polygon(7, 25, 19, 25, 32, 13, 32, 51, 19, 39, 7, 39))
                g.color = color
                g.stroke = BasicStroke(5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g.drawArc(27, 16, 23, 33, -60, 120)
                g.drawArc(33, 7, 26, 51, -60, 120)
                g.stroke = BasicStroke(4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            }
            "mention" -> {
                shape(Ellipse2D.Double(5.0, 5.0, 54.0, 54.0))
                g.stroke = BasicStroke(5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g.drawOval(19, 19, 23, 26)
                g.drawLine(42, 20, 42, 42)
                g.drawArc(41, 34, 13, 12, 180, 200)
            }
            "filter" -> shape(polygon(6, 9, 58, 9, 58, 19, 39, 37, 39, 56, 25, 56, 25, 37, 6, 19))
            "repeat" -> {
                g.color = color
                g.stroke = BasicStroke(8f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND)
                g.drawArc(11, 10, 42, 43, 35, 155)
                g.drawArc(11, 10, 42, 43, 215, 155)
                g.stroke = BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                shape(polygon(39, 7, 58, 15, 44, 28))
                shape(polygon(25, 57, 6, 49, 20, 36))
            }
            else -> return false
        }
        return true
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

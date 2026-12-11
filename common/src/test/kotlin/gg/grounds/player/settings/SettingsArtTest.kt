package gg.grounds.player.settings

import com.google.gson.JsonParser
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.test.*
import org.junit.jupiter.api.Test

class SettingsArtTest {
    private val baseline = Path.of("src/test/resources/menu-pack-source/settings")

    @Test
    fun `legacy sprite registrations and generated PNG bytes stay frozen`() {
        val pins =
            JsonParser.parseString(Files.readString(baseline.resolve("legacy-sprites.json")))
                .asJsonArray
        val hashes =
            JsonParser.parseString(Files.readString(baseline.resolve("legacy-artwork-hashes.json")))
                .asJsonObject
        val files = MenuPack.files()
        assertEquals(90, pins.size())
        pins.forEach { entry ->
            val p = entry.asJsonObject
            val s = MenuArt.sprites[p["index"].asInt]
            assertEquals(p["name"].asString, s.name)
            assertEquals(p["glyph"].asInt, s.glyph(0).code)
            assertEquals(p["width"].asInt, s.width)
            assertEquals(p["height"].asInt, s.height)
            val bytes = files.getValue(MenuPack.texturePath(s))
            val hash =
                MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
                    "%02x".format(it)
                }
            assertEquals(hashes[s.name + ".png"].asString, hash, s.name)
        }
    }

    @Test
    fun `V4 family is appended and high resolution icons keep logical metrics`() {
        val added = MenuArt.sprites.drop(90)
        assertTrue(added.isNotEmpty(), "missing V4 assets")
        assertTrue(added.all { it.name.startsWith("v4_") && "question" !in it.name })
        assertEquals(added.size, added.map { it.name }.toSet().size)
        added.forEach { s ->
            assertTrue(s.width in 1..256 && s.height in 7..256)
            assertTrue(s.glyph(8).code < 0xF800)
        }
        val icons = added.filter { it.name.startsWith("v4_icon_") }
        assertTrue(icons.size >= 20, "six tabs and all row icons")
        icons.forEach { s ->
            val image = MenuPack.image(s)
            assertEquals(18, s.width)
            assertEquals(18, s.height)
            assertEquals(64, image.width)
            assertEquals(64, image.height)
            for (edge in 0 until 64) {
                assertEquals(0, image.getRGB(edge, 0) ushr 24)
                assertEquals(0, image.getRGB(edge, 63) ushr 24)
                assertEquals(0, image.getRGB(0, edge) ushr 24)
                assertEquals(0, image.getRGB(63, edge) ushr 24)
            }
            val right =
                (0 until image.width).last { x ->
                    (0 until image.height).any { y -> image.getRGB(x, y) ushr 24 != 0 }
                }
            assertEquals(
                s.advance,
                ClientSim.lines(
                        net.kyori.adventure.text.Component.text(s.glyph(0).toString())
                            .font(MenuFonts.ART)
                    )
                    .single()
                    .single()
                    .advance,
            )
            val providers =
                JsonParser.parseString(
                        MenuPack.files()
                            .getValue("assets/grounds/font/menu/art.json")
                            .toString(Charsets.UTF_8)
                    )
                    .asJsonObject
                    .getAsJsonArray("providers")
            val provider =
                providers
                    .map { it.asJsonObject }
                    .first { it["file"].asString.endsWith("/${s.name}.png") }
            assertEquals(18, provider["height"].asInt)
            assertEquals(
                s.advance,
                (0.5f + (right + 1) * s.height.toFloat() / image.height).toInt() + 1,
            )
        }
    }

    @Test
    fun `title providers keep vanilla shape scale and bound accented ink`() {
        val json =
            JsonParser.parseString(
                    MenuPack.files()
                        .getValue("assets/grounds/font/menu/title.json")
                        .toString(Charsets.UTF_8)
                )
                .asJsonObject
        val providers = json.getAsJsonArray("providers").drop(1).map { it.asJsonObject }
        VanillaFonts.providers.zip(providers).forEach { (vanilla, title) ->
            assertEquals(vanilla.file, title["file"].asString)
            assertEquals(vanilla.height * 2, title["height"].asInt)
            assertEquals(7 + (vanilla.ascent - 7) * 2, title["ascent"].asInt)
            val top = 7 - title["ascent"].asInt
            val bottom = top + title["height"].asInt
            val hasLabels =
                vanilla.chars.any { row ->
                    row.codePoints().anyMatch { it in MenuFonts.LABEL_RANGE }
                }
            if (hasLabels) {
                assertTrue(top >= -MenuFonts.TITLE_TOP_OVERHANG)
                assertTrue(bottom <= MenuFonts.TITLE_GLYPH_HEIGHT + MenuFonts.TITLE_BOTTOM_OVERHANG)
            }
        }
        for (locale in listOf("en", "de", "fr", "es")) {
            val props = java.util.Properties()
            javaClass
                .getResourceAsStream(
                    "/gg/grounds/player/settings/messages${if (locale == "en") "" else "_$locale"}.properties"
                )!!
                .reader(Charsets.UTF_8)
                .use { props.load(it) }
            props.values.forEach { value ->
                value
                    .toString()
                    .codePoints()
                    .filter { it in MenuFonts.LABEL_RANGE }
                    .forEach { cp ->
                        assertTrue(MenuFonts.titleWidth(String(Character.toChars(cp))) > 0)
                    }
            }
        }
    }

    @Test
    fun `edge fill strips permit exact one pixel popup clipping`() {
        for (name in listOf("frame_fill", "card", "header", "dim")) {
            val strip = MenuArt.sprites.single { it.name == "v4_${name}_edge" }
            assertEquals(1, strip.width)
            assertEquals(9, strip.height)
            val image = MenuPack.image(strip)
            assertTrue((0 until 9).all { y -> image.getRGB(0, y) ushr 24 != 0 })
        }
    }

    @Test
    fun `client coverage simulation includes accented title lower overhang`() {
        val canvas = BodyCanvas(240, 54)
        canvas.label("Région", 10, 0, title = true)
        canvas.art(MenuArt.v4Card, 10, 17)
        assertFailsWith<AssertionError> { ClientSim.assertNoCoveredText(canvas) }
    }

    @Test
    fun `client title glyph bounds preserve ASCII and match accented provider`() {
        assertEquals(0 to 16, ClientSim.titleBounds('A'))
        assertEquals(-6 to 18, ClientSim.titleBounds('é'))
    }

    @Test
    fun `writes visual overview of original sources and logical icons`() {
        val image =
            java.awt.image.BufferedImage(640, 480, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        g.color = java.awt.Color(0xc6c6c6)
        g.fillRect(0, 0, 640, 480)
        MenuArt.v4Icons.entries.forEachIndexed { index, (name, sprite) ->
            val x = index % 6 * 106
            val y = index / 6 * 110
            val source = MenuPack.image(sprite)
            g.drawImage(source, x + 4, y + 4, null)
            g.drawImage(source, x + 76, y + 27, 18, 18, null)
            g.color = java.awt.Color.BLACK
            g.drawString(name.take(16), x + 3, y + 85)
        }
        g.dispose()
        val path = Path.of("build/menu-pack/settings-overview.png")
        Files.createDirectories(path.parent)
        javax.imageio.ImageIO.write(image, "png", path.toFile())
        val pieces =
            java.awt.image.BufferedImage(640, 340, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        val pg = pieces.createGraphics()
        pg.color = java.awt.Color(0xc6c6c6)
        pg.fillRect(0, 0, 640, 340)
        MenuArt.sprites
            .drop(90)
            .filter { it.sourceSize == null }
            .forEachIndexed { index, sprite ->
                val x = index % 4 * 160 + 4
                val y = index / 4 * 64 + 4
                pg.drawImage(MenuPack.image(sprite), x, y, null)
                pg.color = java.awt.Color.BLACK
                pg.drawString(sprite.name.removePrefix("v4_"), x, y + 48)
            }
        pg.dispose()
        javax.imageio.ImageIO.write(
            pieces,
            "png",
            path.resolveSibling("settings-pieces-overview.png").toFile(),
        )
    }

    @Test
    fun `title supports accented settings labels without changing ASCII widths`() {
        listOf("français", "español", "Paramètres", "Région", "Allgemein", "Deutsch").forEach {
            assertTrue(MenuFonts.titleWidth(it) > 0)
        }
        assertEquals(11, MenuFonts.titleWidth("A"))
    }
}

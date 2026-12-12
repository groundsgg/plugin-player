package gg.grounds.player.settings

import java.nio.file.Path
import kotlin.test.*
import org.junit.jupiter.api.Test

class VanillaMaterialTest {
    private fun source(path: String) = VanillaMaterials.texture(path)

    @Test
    fun `menu panels retain original inventory gray and a neutral dark header`() {
        val inventory = source("gui/container/inventory.png")
        val nativeGray = inventory.getRGB(80, 40)
        for (sprite in listOf(MenuArt.v4FrameFillTall, MenuArt.v4CardTall)) {
            val image = MenuPack.image(sprite)
            for (y in 0 until image.height) for (x in 0 until image.width) {
                assertEquals(nativeGray, image.getRGB(x, y), "${sprite.name} at $x,$y")
            }
        }
        val header = MenuPack.image(MenuArt.v4HeaderTall)
        for (y in 0 until header.height) for (x in 0 until header.width) {
            assertEquals(0xff4e4e4e.toInt(), header.getRGB(x, y), "header at $x,$y")
        }
    }

    @Test
    fun `classic button uses declared native piece composition without changing panel source`() {
        val button = MenuPack.image(MenuArt.v4CompactTab)
        assertEquals(0xff000000.toInt(), button.getRGB(0, 0))
        assertEquals(0xffbababa.toInt(), button.getRGB(1, 1))
        assertEquals(0xff949494.toInt(), button.getRGB(2, 2))
        assertEquals(0xffbababa.toInt(), button.getRGB(2, button.height - 3))
        assertEquals(0xff58585a.toInt(), button.getRGB(2, button.height - 2))
        assertEquals(0xff000000.toInt(), button.getRGB(2, button.height - 1))
    }

    @Test
    fun `native sources are pinned and derivation records real icon bounds`() {
        val manifest =
            com.google.gson.JsonParser.parseString(
                    VanillaMaterials.resource("vanilla-sources.json").toString(Charsets.UTF_8)
                )
                .asJsonObject
        val jar = VanillaFonts.clientJarPath
        fun hash(bytes: ByteArray, kind: String) =
            java.security.MessageDigest.getInstance(kind).digest(bytes).joinToString("") {
                "%02x".format(it)
            }
        assertEquals(
            manifest["clientSha1"].asString,
            hash(java.nio.file.Files.readAllBytes(jar), "SHA-1"),
        )
        manifest.getAsJsonObject("entries").entrySet().forEach { (entry, pin) ->
            assertEquals(pin.asString, hash(VanillaFonts.clientEntry(entry), "SHA-256"), entry)
        }
        val out = Path.of("build/vanilla-round2")
        java.nio.file.Files.createDirectories(out)
        val rows = mutableListOf("name,inkWidth,left,right,top,bottom")
        val sheet =
            java.awt.image.BufferedImage(
                MenuArt.v4Icons.size * 22,
                22,
                java.awt.image.BufferedImage.TYPE_INT_ARGB,
            )
        val g = sheet.createGraphics()
        g.color = java.awt.Color(0xc6c6c6)
        g.fillRect(0, 0, sheet.width, sheet.height)
        MenuArt.v4Icons.entries.forEachIndexed { index, (name, sprite) ->
            val image = VanillaMaterials.icon(name)
            val xs =
                (0 until 18).filter { x ->
                    (0 until 18).any { y -> image.getRGB(x, y) ushr 24 != 0 }
                }
            val ys =
                (0 until 18).filter { y ->
                    (0 until 18).any { x -> image.getRGB(x, y) ushr 24 != 0 }
                }
            rows += "$name,${xs.last()+1},${xs.first()},${xs.last()},${ys.first()},${ys.last()}"
            g.drawImage(image, index * 22 + 2, 2, null)
        }
        g.dispose()
        javax.imageio.ImageIO.write(sheet, "png", out.resolve("icons-18.png").toFile())
        java.nio.file.Files.writeString(out.resolve("icon-metrics.csv"), rows.joinToString("\n"))
    }

    @Test
    fun `opaque native surfaces and separate warm gold and quiet green stay readable`() {
        for (sprite in listOf(MenuArt.v4HeaderTall, MenuArt.v4FrameFillTall, MenuArt.v4CardTall)) {
            val image = MenuPack.image(sprite)
            assertTrue(
                (0 until image.height).all { y ->
                    (0 until image.width).all { x -> image.getRGB(x, y) ushr 24 == 255 }
                },
                sprite.name,
            )
        }
        val selected = MenuPack.image(MenuArt.v4CompactTabSelected).getRGB(8, 10)
        val on = MenuPack.image(MenuArt.toggleOn).getRGB(6, 7)
        assertEquals(0xffe6bb36.toInt(), selected, "Selected gold remains a center-only adaptation")
        assertEquals(
            0xff388228.toInt(),
            on,
            "Existing green feedback stays calibrated after raw decoding",
        )
        fun channel(p: Int, shift: Int) = p shr shift and 255
        assertTrue(
            channel(selected, 16) > channel(selected, 8) &&
                channel(selected, 8) > channel(selected, 0) * 2
        )
        assertTrue(
            channel(on, 8) > channel(on, 16) * 2 &&
                channel(on, 8) in 90..170 &&
                channel(on, 16) < 90
        )
    }

    @Test
    fun `pixel icons stay one to one and rejected library notices are absent`() {
        val files = MenuPack.files()
        assertTrue(files.keys.none { "phosphor" in it.lowercase() })
        assertTrue(files.containsKey("licenses/vanilla-settings-texture-provenance.json"))
        for (sprite in MenuArt.v4Icons.values) {
            val image = MenuPack.image(sprite)
            assertEquals(18, image.width, sprite.name)
            assertEquals(18, image.height, sprite.name)
            assertTrue(
                (0 until 18).all { y ->
                    (0 until 18).all { x -> image.getRGB(x, y) ushr 24 in listOf(0, 255) }
                },
                sprite.name,
            )
        }
    }
}

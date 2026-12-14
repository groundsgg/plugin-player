package gg.grounds.player.settings

import com.google.gson.JsonParser
import java.security.MessageDigest
import kotlin.test.*

class CurrentIconFamilyTest {
    private fun hash(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private val contract
        get() =
            JsonParser.parseString(
                    VanillaMaterials.resource("icons-previous-contract.json")
                        .toString(Charsets.UTF_8)
                )
                .asJsonObject

    @Test
    fun `approved family has its own complete font namespace`() {
        assertEquals(29, MenuArt.sprites.count { it.name.startsWith("v4_current_") })
        val files = MenuPack.files()
        assertTrue("assets/grounds/font/menu/current_art.json" in files)
    }

    @Test
    fun `previous artwork glyphs and backdrop providers stay byte identical`() {
        val files = MenuPack.files()
        assertEquals(
            contract["artFontSha256"].asString,
            hash(files.getValue("assets/grounds/font/menu/art.json")),
        )
        for ((name, value) in contract.getAsJsonObject("sprites").entrySet()) {
            val sprite = MenuArt.sprites.single { it.name == name }
            assertEquals(value.asJsonObject["index"].asInt, sprite.index, name)
            assertEquals(
                value.asJsonObject["sha256"].asString,
                hash(files.getValue(MenuPack.texturePath(sprite))),
                name,
            )
        }
        for ((path, value) in contract.getAsJsonObject("backdrop").entrySet()) assertEquals(
            value.asJsonObject["sha256"].asString,
            hash(files.getValue(path)),
            path,
        )
    }

    @Test
    fun `current glyphs resolve by font even when their codepoints match legacy art`() {
        val current = MenuArt.currentIcons.getValue("general")
        val legacy = MenuArt.sprites.first()
        assertEquals(legacy.glyph(0), current.glyph(0))
        val a =
            ClientSim.lines(
                    net.kyori.adventure.text.Component.text(current.glyph(0).toString())
                        .font(MenuFonts.CURRENT_ART)
                )
                .flatten()
                .single()
        val b =
            ClientSim.lines(
                    net.kyori.adventure.text.Component.text(legacy.glyph(0).toString())
                        .font(MenuFonts.ART)
                )
                .flatten()
                .single()
        assertEquals(current.advance, a.advance)
        assertEquals(legacy.advance, b.advance)
        assertNotEquals(a.advance, b.advance)
    }

    @Test
    fun `approved icons contain binary alpha and centered visible ink only`() {
        assertEquals(MenuArt.v4Icons.keys, MenuArt.currentIcons.keys)
        for (sprite in MenuArt.sprites.filter { it.name.startsWith("v4_current_") }) {
            val image = MenuPack.image(sprite)
            val xs = mutableListOf<Int>()
            val ys = mutableListOf<Int>()
            for (y in 0 until image.height) for (x in 0 until image.width) {
                val alpha = image.getRGB(x, y) ushr 24
                assertTrue(
                    alpha in setOf(0, 255) ||
                        (x == image.width - 1 && y == image.height - 1 && alpha == 1),
                    "${sprite.name} alpha@$x,$y=$alpha",
                )
                if (alpha >= 128) {
                    xs += x
                    ys += y
                }
            }
            assertTrue(xs.isNotEmpty(), sprite.name)
            val limit =
                if (sprite == MenuArt.currentPopupLanguage) 14
                else if (sprite.height == 20) 18 else 20
            assertTrue(
                xs.max() - xs.min() + 1 <= limit && ys.max() - ys.min() + 1 <= limit,
                sprite.name,
            )
            assertTrue(
                kotlin.math.abs((xs.min() + xs.max() + 1) / 2.0 - image.width / 2.0) <= .5,
                sprite.name,
            )
            assertTrue(
                kotlin.math.abs((ys.min() + ys.max() + 1) / 2.0 - image.height / 2.0) <= .5,
                sprite.name,
            )
        }
    }

    @Test
    fun `current font providers resolve every registered glyph within private use range`() {
        val files = MenuPack.files()
        val providers =
            JsonParser.parseString(
                    files
                        .getValue("assets/grounds/font/menu/current_art.json")
                        .toString(Charsets.UTF_8)
                )
                .asJsonObject
                .getAsJsonArray("providers")
        for (sprite in MenuArt.sprites.filter { it.font == MenuFonts.CURRENT_ART }) for (dy in
            0 until 9) {
            assertTrue(sprite.glyph(dy).code in 0xE000..0xF7FF)
            val provider =
                providers
                    .map { it.asJsonObject }
                    .single { p ->
                        p.getAsJsonArray("chars").any { sprite.glyph(dy) in it.asString }
                    }
            assertEquals("grounds:font/menu/${sprite.name}.png", provider["file"].asString)
            assertEquals(7 - dy, provider["ascent"].asInt)
            assertTrue(MenuPack.texturePath(sprite) in files)
        }
    }

    @Test
    fun `native keeper sprites retain their original exported pixels`() {
        val files = MenuPack.files()
        for (role in CurrentIconSource.nativeRoles) {
            assertEquals(
                hash(files.getValue(MenuPack.texturePath(MenuArt.conceptIcons.getValue(role)))),
                hash(files.getValue(MenuPack.texturePath(MenuArt.currentIcons.getValue(role)))),
                role,
            )
            if (role in MenuArt.currentNavigationIcons)
                assertEquals(
                    hash(
                        files.getValue(
                            MenuPack.texturePath(MenuArt.navigation28Icons.getValue(role))
                        )
                    ),
                    hash(
                        files.getValue(
                            MenuPack.texturePath(MenuArt.currentNavigationIcons.getValue(role))
                        )
                    ),
                    "$role nav",
                )
        }
    }
}

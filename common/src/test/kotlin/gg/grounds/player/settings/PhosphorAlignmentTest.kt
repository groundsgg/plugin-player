package gg.grounds.player.settings

import com.google.gson.JsonParser
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.test.*
import org.junit.jupiter.api.Test

class PhosphorAlignmentTest {
    @Test
    fun `official sources are pinned and full MIT license ships with generated pack`() {
        val root = Path.of("src/test/resources/menu-pack-source/settings/phosphor-duotone-2.1.1")
        val provenance =
            JsonParser.parseString(Files.readString(root.resolve("provenance.json"))).asJsonObject
        assertEquals("2.1.1", provenance["version"].asString)
        provenance.getAsJsonObject("files").entrySet().forEach { (name, hash) ->
            val digest =
                MessageDigest.getInstance("SHA-256")
                    .digest(Files.readAllBytes(root.resolve(name)))
                    .joinToString("") { "%02x".format(it) }
            assertEquals(hash.asString, digest, name)
        }
        assertTrue(Files.isRegularFile(root.resolve("sword-duotone.svg")))
        assertContentEquals(
            Files.readAllBytes(root.resolve("LICENSE")),
            MenuPack.files()["licenses/phosphor-icons-core-2.1.1-MIT.txt"],
        )
    }

    @Test
    fun `pinned SVG raster is deterministic and optical sizes expose actual ink and advances`() {
        val out = Path.of("build/phosphor-round1")
        Files.createDirectories(out)
        val metrics = mutableListOf("name,inkWidth,sourceLeft,sourceRight,sourceTop,sourceBottom")
        for (size in listOf(16, 18, 24)) {
            val sheet =
                java.awt.image.BufferedImage(
                    MenuArt.v4Icons.size * (size + 4),
                    2 * (size + 4),
                    java.awt.image.BufferedImage.TYPE_INT_ARGB,
                )
            val graphics = sheet.createGraphics()
            graphics.color = java.awt.Color(0xc6c6c6)
            graphics.fillRect(0, 0, sheet.width, sheet.height)
            MenuArt.v4Icons.entries.forEachIndexed { index, (name, sprite) ->
                graphics.drawImage(
                    PhosphorIcons.raster(name, size),
                    index * (size + 4) + 2,
                    2,
                    null,
                )
                graphics.drawImage(
                    PhosphorIcons.image(name),
                    index * (size + 4) + 2,
                    size + 6,
                    size,
                    size,
                    null,
                )
                if (size == 18) {
                    val source = PhosphorIcons.raster(name, 64)
                    val second = PhosphorIcons.raster(name, 64)
                    assertContentEquals(
                        source.getRGB(0, 0, 64, 64, null, 0, 64),
                        second.getRGB(0, 0, 64, 64, null, 0, 64),
                        name,
                    )
                    val xs =
                        (0 until 64).filter { x ->
                            (0 until 64).any { y -> source.getRGB(x, y) ushr 24 != 0 }
                        }
                    val ys =
                        (0 until 64).filter { y ->
                            (0 until 64).any { x -> source.getRGB(x, y) ushr 24 != 0 }
                        }
                    assertTrue(
                        xs.first() >= 4 && xs.last() <= 59 && ys.first() >= 4 && ys.last() <= 59,
                        "$name padding",
                    )
                    assertTrue(
                        abs((xs.first() + xs.last() + 1) / 2.0 - 32) <= .5,
                        "$name horizontal ink center",
                    )
                    assertTrue(
                        abs((ys.first() + ys.last() + 1) / 2.0 - 32) <= .5,
                        "$name vertical ink center",
                    )
                    assertEquals(
                        sprite.advance,
                        (.5f + (xs.last() + 1) * 18f / 64).toInt() + 1,
                        name,
                    )
                    metrics +=
                        "$name,${(.5f+(xs.last()+1)*18f/64).toInt()},${xs.first()},${xs.last()},${ys.first()},${ys.last()}"
                }
            }
            graphics.dispose()
            javax.imageio.ImageIO.write(sheet, "png", out.resolve("library-$size.png").toFile())
        }
        Files.writeString(out.resolve("icon-metrics.csv"), metrics.joinToString("\n"))
    }

    @Test
    fun `header and every language name center their actual ink in all four locales`() {
        val translations =
            gg.grounds.i18n.Translations.forBundle(
                "gg.grounds.player.settings.messages",
                SettingsMenu::class.java.classLoader,
            )
        val report = mutableListOf("locale,kind,text,inkTop,inkBottom,center,target")
        for (locale in listOf("en", "de", "fr", "es")) {
            val text = SettingsMenu.textFor(translations, java.util.Locale.forLanguageTag(locale))
            for (language in SettingsMenu.LANGUAGES.indices) {
                val canvas =
                    SettingsMenu.layout(SettingsMenu.State(language, null, true, true), text)
                val labels = canvas.elements.filterIsInstance<Element.Label>()
                val header = labels.single { it.text == text(SettingsMessage.SETTINGS_TITLE) }
                val name =
                    SettingsMenu.LANGUAGES[language].let {
                        if (it.code == null) text(SettingsMessage.SETTINGS_CLIENT_DEFAULT)
                        else it.name
                    }
                val choice = labels.single { it.text == name }
                val button =
                    canvas.elements.filterIsInstance<Element.Art>().single {
                        it.sprite == MenuArt.v4CompactLanguage
                    }
                for ((kind, label, target) in
                    listOf(
                        Triple("header", header, 22.5),
                        Triple("language", choice, button.y + 9.0),
                    )) {
                    val image = VanillaFonts.inkImage(label.text, label.bold)
                    val ys =
                        (0 until image.height).filter { y ->
                            (0 until image.width).any { x -> image.getRGB(x, y) ushr 24 != 0 }
                        }
                    val top = label.y - 8 + ys.first()
                    val bottom = label.y - 8 + ys.last() + 1
                    val center = (top + bottom) / 2.0
                    assertTrue(
                        abs(center - target) <= .5,
                        "$locale/$name/$kind: center=$center,target=$target",
                    )
                    val measured = MenuFonts.inkBounds(label.text, label.bold)
                    assertEquals(top, label.y + measured.y)
                    assertEquals(bottom, label.y + measured.y + measured.height)
                    report += "$locale,$kind,${label.text},$top,$bottom,$center,$target"
                }
            }
        }
        Files.createDirectories(Path.of("build/phosphor-round1"))
        Files.writeString(Path.of("build/phosphor-round1/alignment.csv"), report.joinToString("\n"))
    }

    @Test
    fun `main title visible ink centers on the real dark header surface`() {
        val text =
            SettingsMenu.textFor(
                gg.grounds.i18n.Translations.forBundle(
                    "gg.grounds.player.settings.messages",
                    SettingsMenu::class.java.classLoader,
                ),
                java.util.Locale.GERMAN,
            )
        val canvas = SettingsMenu.layout(SettingsMenu.State(2, null, true, true), text)
        val label =
            canvas.elements.filterIsInstance<Element.Label>().single {
                it.text == text(SettingsMessage.SETTINGS_TITLE)
            }
        val image = VanillaFonts.inkImage(label.text, label.bold)
        val rows =
            (0 until image.height).filter { y ->
                (0 until image.width).any { x -> image.getRGB(x, y) ushr 24 != 0 }
            }
        val center = label.y - 8 + (rows.first() + rows.last() + 1) / 2.0
        assertTrue(
            abs(center - 22.5) <= .5,
            "dark header y9..35 center22.5; actual title center=$center",
        )
    }
}

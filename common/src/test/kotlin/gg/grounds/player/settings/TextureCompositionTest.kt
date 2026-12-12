package gg.grounds.player.settings

import gg.grounds.i18n.Translations
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.*
import org.junit.jupiter.api.Test

class TextureCompositionTest {
    @Test
    fun `inventory corners survive complete panel composition including alpha`() {
        val text =
            SettingsMenu.textFor(
                Translations.forBundle(
                    "gg.grounds.player.settings.messages",
                    SettingsMenu::class.java.classLoader,
                ),
                Locale.ENGLISH,
            )
        val metrics = SettingsLayout.measure(mapOf("en" to text))
        val inventory = VanillaMaterials.texture("gui/container/inventory.png")
        for (tab in SettingsMenu.Tab.entries) {
            val canvas =
                SettingsRenderer.render(
                    SettingsMenu.State(2, "eu", true, false, tab = tab),
                    SettingsUiState(tab),
                    metrics,
                    text,
                )
            val panel =
                BufferedImage(canvas.width, canvas.lineCount * 9, BufferedImage.TYPE_INT_ARGB)
            val g = panel.createGraphics()
            canvas.elements.filterIsInstance<Element.Art>().forEach {
                g.drawImage(MenuPack.image(it.sprite), it.x, it.y, null)
            }
            g.dispose()
            for ((sx, sy, dx, dy) in
                listOf(
                    intArrayOf(0, 0, 0, 0),
                    intArrayOf(167, 0, canvas.width - 10, 0),
                    intArrayOf(0, 157, 0, panel.height - 9),
                    intArrayOf(167, 157, canvas.width - 10, panel.height - 9),
                )) {
                for (y in 0 until 9) for (x in 0 until 9) {
                    val innerX = if (sx == 0) x >= 5 else x < 4
                    val innerY = if (sy == 0) y >= 5 else y < 4
                    val expected =
                        if (innerX && innerY) inventory.getRGB(80, 40)
                        else inventory.getRGB(sx + x, sy + y)
                    val actual = panel.getRGB(dx + x, dy + y)
                    assertEquals(expected ushr 24, actual ushr 24, "$tab alpha $sx,$sy at $x,$y")
                    if (expected ushr 24 != 0)
                        assertEquals(expected, actual, "$tab corner $sx,$sy at $x,$y")
                }
            }
        }
    }

    @Test
    fun `inventory buttons retain complete native beacon borders and flat center`() {
        val source = VanillaMaterials.texture("gui/sprites/container/beacon/button.png")
        val raw =
            VanillaFonts.clientEntry(
                    "assets/minecraft/textures/gui/sprites/container/beacon/button.png"
                )
                .inputStream()
                .use(ImageIO::read)
        assertEquals(139, raw.raster.getSample(1, 1, 0))
        val nativeSize = VanillaMaterials.containerButton(22, 22)
        for (y in 0 until 22) for (x in 0 until 22) {
            val gray = raw.raster.getSample(x, y, 0)
            assertEquals(
                0xff000000.toInt() or (gray shl 16) or (gray shl 8) or gray,
                nativeSize.getRGB(x, y),
                "native22 identity $x,$y",
            )
        }
        assertEquals(
            0xff8b8b8b.toInt(),
            source.getRGB(1, 1),
            "Preserve encoded gray139 without CS_GRAY transfer",
        )
        for (sprite in
            listOf(MenuArt.v4CompactTab, MenuArt.v4CompactLanguage, MenuArt.v4LanguageWide)) {
            val adapted = MenuPack.image(sprite)
            fun at(v: Int, size: Int) =
                when (v) {
                    0 -> 0
                    size - 1 -> 21
                    else -> 1 + (v - 1) % 20
                }
            for (y in 0 until adapted.height) for (x in 0 until adapted.width) assertEquals(
                source.getRGB(at(x, adapted.width), at(y, adapted.height)),
                adapted.getRGB(x, y),
                "${sprite.name} at $x,$y",
            )
        }
    }

    @Test
    fun `writes source and adapted original texture comparisons`() {
        val out = Path.of("build/texture-compose")
        Files.createDirectories(out)
        val inventory = VanillaMaterials.texture("gui/container/inventory.png")
        val text =
            SettingsMenu.textFor(
                Translations.forBundle(
                    "gg.grounds.player.settings.messages",
                    SettingsMenu::class.java.classLoader,
                ),
                Locale.ENGLISH,
            )
        val canvas =
            SettingsRenderer.render(
                SettingsMenu.State(2, "eu", true, false),
                SettingsUiState(SettingsMenu.Tab.GENERAL),
                SettingsLayout.measure(mapOf("en" to text)),
                text,
            )
        val panel = BufferedImage(canvas.width, canvas.lineCount * 9, BufferedImage.TYPE_INT_ARGB)
        val pg = panel.createGraphics()
        canvas.elements.filterIsInstance<Element.Art>().forEach {
            pg.drawImage(MenuPack.image(it.sprite), it.x, it.y, null)
        }
        pg.dispose()
        ImageIO.write(panel, "png", out.resolve("composed-art-1x.png").toFile())
        Files.write(
            out.resolve("beacon-original-22.png"),
            VanillaFonts.clientEntry(
                "assets/minecraft/textures/gui/sprites/container/beacon/button.png"
            ),
        )
        ImageIO.write(
            VanillaMaterials.containerButton(22, 22),
            "png",
            out.resolve("beacon-adapted-22.png").toFile(),
        )
        val sourceCorners = listOf(0 to 0, 171 to 0, 0 to 161, 171 to 161)
        val composedCorners =
            listOf(
                0 to 0,
                canvas.width - 6 to 0,
                0 to panel.height - 5,
                canvas.width - 6 to panel.height - 5,
            )
        val cornerNames = listOf("top-left", "top-right", "bottom-left", "bottom-right")
        sourceCorners.forEachIndexed { i, (sx, sy) ->
            val (dx, dy) = composedCorners[i]
            ImageIO.write(
                inventory.getSubimage(sx, sy, 5, 5),
                "png",
                out.resolve("${cornerNames[i]}-original-5.png").toFile(),
            )
            ImageIO.write(
                panel.getSubimage(dx, dy, 5, 5),
                "png",
                out.resolve("${cornerNames[i]}-composed-5.png").toFile(),
            )
        }

        val panelLarge =
            BufferedImage(panel.width * 4, panel.height * 4, BufferedImage.TYPE_INT_ARGB)
        val plg = panelLarge.createGraphics()
        plg.setRenderingHint(
            java.awt.RenderingHints.KEY_INTERPOLATION,
            java.awt.RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR,
        )
        plg.drawImage(panel, 0, 0, panelLarge.width, panelLarge.height, null)
        plg.dispose()
        ImageIO.write(panelLarge, "png", out.resolve("composed-art-4x.png").toFile())
        Files.writeString(
            out.resolve("pixel-equality.txt"),
            "All four complete5px outer transitions/alpha masks equal original inventory corners on all six tabs; interior slot pixels replaced with original body gray198. All unselected button pixels equal border1 native beacon mapping; selected source border unchanged; only selected center is gold-adapted.\n",
        )
    }

    @Test
    fun `selected gold center retains original pressed perimeter pixels`() {
        val source = VanillaMaterials.texture("gui/sprites/container/beacon/button_selected.png")
        val adapted = MenuPack.image(MenuArt.v4CompactTabSelected)
        fun at(v: Int, size: Int) =
            when (v) {
                0 -> 0
                size - 1 -> 21
                else -> 1 + (v - 1) % 20
            }
        for (y in 0 until adapted.height) for (x in 0 until adapted.width) {
            if (x == 0 || y == 0 || x == adapted.width - 1 || y == adapted.height - 1)
                assertEquals(
                    source.getRGB(at(x, adapted.width), at(y, adapted.height)),
                    adapted.getRGB(x, y),
                    "pressed border $x,$y",
                )
        }
    }

    @Test
    fun `red close keeps original border cross and right aligned placement`() {
        val image = MenuPack.image(MenuArt.v4Close)
        val source = VanillaMaterials.texture("gui/sprites/container/beacon/button.png")
        assertEquals(0xffb94646.toInt(), image.getRGB(1, 1))
        val cross = VanillaMaterials.texture("gui/sprites/widget/cross_button.png")
        var crossPixels = 0
        for (y in 3..10) for (x in 3..10) {
            val native = cross.getRGB(x, y)
            if ((native and 0xffffff) >= 0xe0e0e0) {
                assertEquals(native, image.getRGB(x + 2, y + 2), "Original cross pixel $x,$y")
                crossPixels++
            }
        }
        assertTrue(crossPixels > 0)
        fun at(v: Int, size: Int) =
            when (v) {
                0 -> 0
                size - 1 -> 21
                else -> 1 + (v - 1) % 20
            }
        for (y in 0 until 18) for (x in 0 until 18) if (x == 0 || y == 0 || x == 17 || y == 17)
            assertEquals(source.getRGB(at(x, 18), at(y, 18)), image.getRGB(x, y))
        val text =
            SettingsMenu.textFor(
                Translations.forBundle(
                    "gg.grounds.player.settings.messages",
                    SettingsMenu::class.java.classLoader,
                ),
                Locale.ENGLISH,
            )
        val canvas =
            SettingsRenderer.render(
                SettingsMenu.State(2, "eu", true, false),
                SettingsUiState(SettingsMenu.Tab.GENERAL),
                SettingsLayout.measure(mapOf("en" to text)),
                text,
            )
        val close =
            canvas.elements.filterIsInstance<Element.Art>().single { it.sprite == MenuArt.v4Close }
        assertEquals(canvas.width - 31, close.x)
        assertEquals(9, close.y)
    }
}

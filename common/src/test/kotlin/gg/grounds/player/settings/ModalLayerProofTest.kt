package gg.grounds.player.settings

import com.google.gson.JsonArray
import com.google.gson.JsonParser
import gg.grounds.i18n.Translations
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.test.*
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.format.ShadowColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.junit.jupiter.api.Test

/** Bounded test-only proof; no live renderer/pack integration until the measured gate. */
class ModalLayerProofTest {
    private val texts =
        listOf("en", "de", "fr", "es").associateWith {
            SettingsMenu.textFor(
                Translations.forBundle(
                    "gg.grounds.player.settings.messages",
                    SettingsMenu::class.java.classLoader,
                ),
                Locale.forLanguageTag(it),
            )
        }
    private val factor = 136

    private fun multiply(color: TextColor) =
        TextColor.color(
            color.red() * factor / 255,
            color.green() * factor / 255,
            color.blue() * factor / 255,
        )

    private fun baseFont(e: Element): Key =
        Key.key(
            "grounds",
            when (e) {
                is Element.Art -> ModalBackdropFonts.art(e.y, e.sprite.font).value()
                is Element.Label -> "menu/modal_base_${e.role?.name?.lowercase() ?: "text"}_${e.y}"
                else -> error("No font for hits")
            },
        )

    private fun base(
        text: (SettingsMessage) -> String,
        index: Int,
        status: SettingsMenu.SaveStatus,
    ): BodyCanvas {
        val state = SettingsMenu.State(index, "eu", true, false)
        state.language.status = status
        state.language.latest = SettingsMenu.Change(index)
        return SettingsRenderer.render(
            state,
            SettingsUiState(SettingsMenu.Tab.GENERAL),
            SettingsRenderer.metrics,
            text,
        )
    }

    private fun definitions(): Map<String, ByteArray> = ModalBackdropFontSource.files()

    private fun dimmed(source: BodyCanvas): BodyCanvas =
        BodyCanvas(source.width, source.lineCount * 9).apply {
            elements +=
                source.elements.mapNotNull { e ->
                    when (e) {
                        is Element.Art -> e.copy(tint = multiply(e.tint))
                        is Element.Label -> e.copy(color = multiply(e.color))
                        else -> null
                    }
                }
        }

    private fun component(base: BodyCanvas, front: BodyCanvas): Component {
        val b = Component.text()
        var cursor = 0
        for (e in
            base.elements.sortedWith(
                compareBy<Element> { it.y / 9 }.thenBy { if (it is Element.Art) 0 else 1 }
            )) when (e) {
            is Element.Art -> {
                b.append(Component.text(MenuFonts.move(e.x - cursor)).font(MenuFonts.SPACE))
                b.append(
                    Component.text(e.sprite.glyph(0).toString())
                        .font(baseFont(e))
                        .color(e.tint)
                        .shadowColor(ShadowColor.none())
                )
                cursor = e.x + e.sprite.advance
            }
            is Element.Label -> {
                b.append(Component.text(MenuFonts.move(e.x - cursor)).font(MenuFonts.SPACE))
                b.append(
                    Component.text(e.text)
                        .font(baseFont(e))
                        .color(e.color)
                        .decoration(TextDecoration.BOLD, e.bold)
                        .shadowColor(ShadowColor.none())
                )
                cursor = e.x + e.width
            }
            else -> Unit
        }
        b.append(Component.text(MenuFonts.move(-cursor)).font(MenuFonts.SPACE))
        return Component.text().append(b.build()).append(front.render()).build()
    }

    private fun raster(
        body: Component,
        files: Map<String, ByteArray>,
        width: Int,
        height: Int,
    ): BufferedImage {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        val spaces =
            MenuFonts.powers
                .flatMap {
                    listOf(
                        MenuFonts.negChar(it) to -(1 shl it),
                        MenuFonts.posChar(it) to (1 shl it),
                    )
                }
                .toMap()
        val fonts = mutableMapOf<Key, com.google.gson.JsonArray>()
        val textures = mutableMapOf<String, BufferedImage>()
        var x = 0
        var line = 0
        fun walk(c: Component) {
            if (c is TextComponent)
                for (ch in c.content()) {
                    if (ch == '\n') {
                        line++
                        x = 0
                        continue
                    }
                    val font = c.font() ?: continue
                    if (font.value() == "menu/nav_hit") {
                        // Transparent strip from the platform pack. Only its advance affects the
                        // raster.
                        x += listOf(18, 28, 28, 96, 126, 144, 190, 99)[(ch.code - 0xe000) / 16]
                        continue
                    }
                    if (font == MenuFonts.SPACE) {
                        x += spaces.getValue(ch)
                        continue
                    }
                    if (ch == ' ') {
                        x +=
                            4 +
                                (if (c.decoration(TextDecoration.BOLD) == TextDecoration.State.TRUE)
                                    1
                                else 0)
                        continue
                    }
                    val providers =
                        fonts.getOrPut(font) {
                            JsonParser.parseString(
                                    files
                                        .getValue(
                                            "assets/${font.namespace()}/font/${font.value()}.json"
                                        )
                                        .toString(Charsets.UTF_8)
                                )
                                .asJsonObject
                                .getAsJsonArray("providers")
                        }
                    val provider =
                        providers
                            .map { it.asJsonObject }
                            .first { p ->
                                p.has("chars") &&
                                    p.getAsJsonArray("chars").any { ch in it.asString }
                            }
                    val chars = provider.getAsJsonArray("chars").map { it.asString }
                    val row = chars.indexOfFirst { ch in it }
                    val col = chars[row].indexOf(ch)
                    val file = provider["file"].asString
                    val texture =
                        textures.getOrPut(file) {
                            if (file.startsWith("grounds:"))
                                ImageIO.read(
                                    files
                                        .getValue(
                                            "assets/grounds/textures/" + file.substringAfter(':')
                                        )
                                        .inputStream()
                                )
                            else
                                VanillaFonts.clientEntry(
                                        "assets/minecraft/textures/" + file.substringAfter(':')
                                    )
                                    .inputStream()
                                    .use(ImageIO::read)
                        }
                    val cw = texture.width / chars[0].length
                    val cellHeight = texture.height / chars.size
                    val h = provider["height"].asInt
                    val w = cw * h / cellHeight
                    val tinted = BufferedImage(cw, cellHeight, BufferedImage.TYPE_INT_ARGB)
                    var right = -1
                    val color = c.color() ?: TextColor.color(0xffffff)
                    for (py in 0 until cellHeight) for (px in 0 until cw) {
                        val p = texture.getRGB(col * cw + px, row * cellHeight + py)
                        if (p ushr 24 != 0) right = maxOf(right, px)
                        val rgb =
                            if (file.startsWith("grounds:"))
                                (((p shr 16 and 255) * color.red() / 255 shl 16) or
                                    ((p shr 8 and 255) * color.green() / 255 shl 8) or
                                    ((p and 255) * color.blue() / 255))
                            else color.value()
                        // Pinned native text.fsh discards alpha<0.1. Alpha1 still counts above for
                        // bitmap advance.
                        val alpha = if (p ushr 24 < 26) 0 else p and -0x1000000
                        tinted.setRGB(px, py, alpha or rgb)
                    }
                    val y = line * 9 + 7 - provider["ascent"].asInt
                    g.drawImage(tinted, x, y, w, h, null)
                    val bold = c.decoration(TextDecoration.BOLD) == TextDecoration.State.TRUE
                    if (bold) g.drawImage(tinted, x + 1, y, w, h, null)
                    x +=
                        (.5f + (right + 1) * h.toFloat() / cellHeight).toInt() +
                            1 +
                            (if (bold) 1 else 0)
                }
            c.children().forEach(::walk)
        }
        walk(body)
        g.dispose()
        return image
    }

    private fun zip(files: Map<String, ByteArray>): ByteArray =
        ByteArrayOutputStream().use { out ->
            ZipOutputStream(out).use { z ->
                for ((name, bytes) in files.toSortedMap()) {
                    z.putNextEntry(ZipEntry(name).apply { time = 0 })
                    z.write(bytes)
                    z.closeEntry()
                }
            }
            out.toByteArray()
        }

    @Test
    fun `bounded native first-line fonts preserve pixels and alpha1 advances with native alpha cutoff`() {
        val out = Path.of("build/modal-layer-proof")
        Files.createDirectories(out)
        val extra = definitions()
        val before = MenuPack.files().filterKeys { it !in extra }
        assertEquals(extra.keys, definitions().keys)
        for ((name, bytes) in extra) assertContentEquals(bytes, definitions().getValue(name))
        val files = before + extra
        val popup = SettingsRenderer.LANGUAGE_POPUP
        for ((locale, text) in texts) for (index in SettingsMenu.LANGUAGES.indices) for (status in
            SettingsMenu.SaveStatus.entries) {
            val source = base(text, index, status)
            val background = dimmed(source)
            val modalState = SettingsMenu.State(index, "eu", true, false)
            modalState.language.status = status
            modalState.language.latest = SettingsMenu.Change(index)
            val originalModal =
                SettingsRenderer.render(
                    modalState,
                    SettingsUiState(SettingsMenu.Tab.GENERAL, modal = SettingsModal.Language),
                    SettingsRenderer.metrics,
                    text,
                )
            val front =
                BodyCanvas(384, originalModal.lineCount * 9).apply {
                    elements += originalModal.drawingLayers().last()
                }
            val actual = raster(originalModal.render(), files, 384, originalModal.lineCount * 9)
            val reference =
                raster(component(background, front), files, 384, originalModal.lineCount * 9)
            val expected = raster(background.render(), files, 384, originalModal.lineCount * 9)
            val foreground = raster(front.render(), files, 384, originalModal.lineCount * 9)
            val nativePreview = ConceptCompositionPreviewTest().nativePreview(originalModal)
            var outside = 0
            var opaqueFront = 0
            for (y in 0 until actual.height) for (x in 0 until actual.width) {
                assertEquals(
                    actual.getRGB(x, y),
                    nativePreview.getRGB(x, y),
                    "Native preview/runtime mismatch $locale/$index/$status@$x,$y",
                )
                assertEquals(
                    reference.getRGB(x, y),
                    actual.getRGB(x, y),
                    "Runtime draw-pass mismatch $locale/$index/$status@$x,$y",
                )
                val p = foreground.getRGB(x, y)
                if (p ushr 24 == 255) {
                    assertEquals(p, actual.getRGB(x, y), "$locale/$index popup@$x,$y")
                    opaqueFront++
                }
                if (
                    x !in popup.x until popup.x + popup.width ||
                        y !in popup.y until popup.y + popup.height
                ) {
                    assertEquals(
                        expected.getRGB(x, y),
                        actual.getRGB(x, y),
                        "$locale/$index backdrop@$x,$y",
                    )
                    outside++
                }
            }
            assertTrue(outside > 10000)
            assertTrue(opaqueFront > 10000)
            if (index == 2 && status == SettingsMenu.SaveStatus.IDLE)
                ImageIO.write(actual, "png", out.resolve("$locale-layered-popup.png").toFile())
        }
        val artPlacements =
            extra
                .filterKeys { "_art_" in it }
                .values
                .sumOf {
                    JsonParser.parseString(it.toString(Charsets.UTF_8))
                        .asJsonObject
                        .getAsJsonArray("providers")
                        .size()
                }
        val oldZip = zip(before)
        val newZip = zip(files)
        Files.write(out.resolve("proof-pack.zip"), newZip)
        Files.writeString(
            out.resolve("budget.txt"),
            "scenarios=100\nnewFontFiles=${extra.size}\nartPlacements=$artPlacements\nnewPngFiles=0\noldZipBytes=${oldZip.size}\nproofZipBytes=${newZip.size}\nzipDelta=${newZip.size-oldZip.size}\n",
        )
        for ((name, bytes) in before) assertContentEquals(
            bytes,
            files.getValue(name),
            "Original file changed: $name",
        )
    }
}

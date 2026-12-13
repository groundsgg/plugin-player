package gg.grounds.player.settings

import gg.grounds.i18n.Translations
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import javax.imageio.ImageIO
import org.junit.jupiter.api.Test

/** Evidence generation only; these images do not establish client acceptance. */
class ConceptCompositionPreviewTest {
    @Test
    fun `generate all native composition views`() {
        val translations =
            Translations.forBundle(
                "gg.grounds.player.settings.messages",
                SettingsMenu::class.java.classLoader,
            )
        val texts =
            listOf("en", "de", "fr", "es").associateWith {
                SettingsMenu.textFor(translations, Locale.forLanguageTag(it))
            }
        val metrics = SettingsLayout.measure(texts)
        val out = Path.of("build/concept-native")
        Files.createDirectories(out)
        val report = mutableListOf("locale,tab,panelWidth,cardWidth,cardHeight,navSpan,headerWidth")
        for ((locale, text) in texts) {
            for (tab in SettingsMenu.Tab.entries) {
                val state = SettingsMenu.State(2, "eu", true, false, tab = tab)
                val canvas = SettingsRenderer.render(state, SettingsUiState(tab), metrics, text)
                ImageIO.write(
                    nativePreview(canvas),
                    "png",
                    out.resolve("$locale-${tab.name.lowercase()}.png").toFile(),
                )
                val navHits =
                    canvas.elements.filterIsInstance<Element.Hit>().filter { h ->
                        SettingsMenu.Tab.entries.any { it.key == h.action }
                    }
                val navSpan = navHits.maxOf { it.x + it.w } - navHits.minOf { it.x }
                report +=
                    "$locale,$tab,${metrics.canvasWidth-1},${metrics.cardWidth},${metrics.cardHeight},${navSpan-8},${MenuFonts.roleWidth(text(SettingsMessage.SETTINGS_TITLE),MenuFonts.Role.HEADER)}"
            }
            for (selection in SettingsMenu.LANGUAGES.indices) {
                val selected = SettingsMenu.State(selection, "eu", true, false)
                val view =
                    SettingsRenderer.render(
                        selected,
                        SettingsUiState(SettingsMenu.Tab.GENERAL),
                        metrics,
                        text,
                    )
                ImageIO.write(
                    nativePreview(view),
                    "png",
                    out.resolve("$locale-language-$selection.png").toFile(),
                )
            }
            val state = SettingsMenu.State(2, "eu", true, false)
            val popup =
                SettingsRenderer.render(
                    state,
                    SettingsUiState(SettingsMenu.Tab.GENERAL, modal = SettingsModal.Language),
                    metrics,
                    text,
                )
            ImageIO.write(
                nativePreview(popup),
                "png",
                out.resolve("$locale-language-popup.png").toFile(),
            )
        }
        Files.writeString(out.resolve("fit.csv"), report.joinToString("\n"))
        val pack = Path.of("build/concept-menu-pack")
        for ((name, bytes) in MenuPack.files()) {
            val target = pack.resolve(name)
            Files.createDirectories(target.parent)
            Files.write(target, bytes)
        }
    }

    internal fun nativePreview(canvas: BodyCanvas): BufferedImage {
        val result = BufferedImage(canvas.width, canvas.lineCount * 9, BufferedImage.TYPE_INT_ARGB)
        val g = result.createGraphics()
        val textures = VanillaFonts.providers.associate { it.file to VanillaFonts.texture(it) }
        for (layer in canvas.visualLayers()) for (line in 0 until canvas.lineCount) {
            for (element in
                layer
                    .filter { it.y / 9 == line }
                    .sortedBy { if (it is Element.Art) 0 else 1 }) when (element) {
                is Element.Art ->
                    g.drawImage(
                        MenuPack.image(element.sprite).let { image ->
                            multiplyPixels(image, element.tint)
                        },
                        element.x,
                        element.y,
                        element.sprite.width,
                        element.sprite.height,
                        null,
                    )
                is Element.Label -> {
                    var x = element.x
                    for (ch in element.text) {
                        if (ch != ' ') {
                            val provider =
                                VanillaFonts.providers.first { p -> p.chars.any { ch in it } }
                            val row = provider.chars.indexOfFirst { ch in it }
                            val column = provider.chars[row].indexOf(ch)
                            val texture = textures.getValue(provider.file)
                            val cellWidth = texture.width / provider.chars[0].length
                            val cellHeight = texture.height / provider.chars.size
                            val scale =
                                element.role?.let { it.size / 8.0 }
                                    ?: if (element.title) 2.0 else 1.0
                            val scaledHeight =
                                kotlin.math.floor(provider.height * scale + .5).toInt()
                            val glyphWidth = cellWidth * scaledHeight / cellHeight
                            val glyphHeight = scaledHeight
                            val tinted =
                                BufferedImage(cellWidth, cellHeight, BufferedImage.TYPE_INT_ARGB)
                            for (gy in 0 until cellHeight) for (gx in 0 until cellWidth) {
                                val alpha =
                                    texture.getRGB(
                                        column * cellWidth + gx,
                                        row * cellHeight + gy,
                                    ) ushr 24
                                tinted.setRGB(gx, gy, (alpha shl 24) or element.color.value())
                            }
                            val y =
                                element.y +
                                    kotlin.math.floor((7 - provider.ascent) * scale + .5).toInt()
                            if (element.shadow) {
                                val shadow =
                                    BufferedImage(
                                        cellWidth,
                                        cellHeight,
                                        BufferedImage.TYPE_INT_ARGB,
                                    )
                                val color =
                                    ((element.color.red() / 4) shl 16) or
                                        ((element.color.green() / 4) shl 8) or
                                        (element.color.blue() / 4)
                                for (gy in 0 until cellHeight) for (gx in 0 until cellWidth) shadow
                                    .setRGB(gx, gy, (tinted.getRGB(gx, gy) and -0x1000000) or color)
                                g.drawImage(shadow, x + 1, y + 1, glyphWidth, glyphHeight, null)
                                if (element.bold)
                                    g.drawImage(shadow, x + 2, y + 1, glyphWidth, glyphHeight, null)
                            }
                            g.drawImage(tinted, x, y, glyphWidth, glyphHeight, null)
                            if (element.bold)
                                g.drawImage(tinted, x + 1, y, glyphWidth, glyphHeight, null)
                        }
                        x +=
                            if (element.role != null)
                                MenuFonts.roleWidth(ch.toString(), element.role, element.bold)
                            else if (element.title)
                                MenuFonts.titleWidth(ch.toString(), element.bold)
                            else MenuFonts.textWidth(ch.toString(), element.bold)
                    }
                }
                is Element.Hit -> Unit
            }
        }
        g.dispose()
        return result
    }

    private fun multiplyPixels(
        source: BufferedImage,
        tint: net.kyori.adventure.text.format.TextColor,
    ): BufferedImage =
        BufferedImage(source.width, source.height, BufferedImage.TYPE_INT_ARGB).apply {
            for (y in 0 until height) for (x in 0 until width) {
                val p = source.getRGB(x, y)
                setRGB(
                    x,
                    y,
                    (if (p ushr 24 < 26) 0 else p and -0x1000000) or
                        (((p shr 16 and 255) * tint.red() / 255) shl 16) or
                        (((p shr 8 and 255) * tint.green() / 255) shl 8) or
                        ((p and 255) * tint.blue() / 255),
                )
            }
        }
}

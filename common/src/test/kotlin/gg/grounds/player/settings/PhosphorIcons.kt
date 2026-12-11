package gg.grounds.player.settings

import com.google.gson.JsonParser
import java.awt.image.BufferedImage
import java.io.StringReader
import org.apache.batik.transcoder.TranscoderInput
import org.apache.batik.transcoder.TranscoderOutput
import org.apache.batik.transcoder.image.ImageTranscoder

/**
 * Original pinned Duotone paths, recolored only at layer attributes and rasterized by Batik1.19.
 */
internal object PhosphorIcons {
    private const val ROOT = "/menu-pack-source/settings/phosphor-duotone-2.1.1/"
    private val icons by lazy {
        javaClass.getResourceAsStream("/menu-pack-source/settings/icons.json")!!.reader().use {
            JsonParser.parseReader(it).asJsonObject
        }
    }
    private val cache = mutableMapOf<String, BufferedImage>()

    fun resource(name: String): ByteArray =
        javaClass.getResourceAsStream(ROOT + name)!!.use { it.readAllBytes() }

    fun image(name: String): BufferedImage = cache.getOrPut(name) { raster(name, 64) }

    /** Common 7/8 viewport keeps padding; only translation then centers the true alpha bounds. */
    fun raster(name: String, size: Int): BufferedImage {
        require(size >= 8)
        val icon = icons.getAsJsonObject(name)
        val svg =
            resource(icon["svg"].asString)
                .toString(Charsets.UTF_8)
                .replace("fill=\"currentColor\"", "fill=\"#20262b\"")
                .replace("opacity=\"0.2\"", "fill=\"#${icon["color"].asString}\" opacity=\"1\"")
        val transcoder =
            object : ImageTranscoder() {
                lateinit var result: BufferedImage

                override fun createImage(w: Int, h: Int) =
                    BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)

                override fun writeImage(image: BufferedImage, output: TranscoderOutput?) {
                    result = image
                }
            }
        transcoder.addTranscodingHint(ImageTranscoder.KEY_WIDTH, (size * 7 / 8).toFloat())
        transcoder.addTranscodingHint(ImageTranscoder.KEY_HEIGHT, (size * 7 / 8).toFloat())
        transcoder.transcode(TranscoderInput(StringReader(svg)), null)
        val raw = transcoder.result
        val xs =
            (0 until raw.width).filter { x ->
                (0 until raw.height).any { y -> raw.getRGB(x, y) ushr 24 != 0 }
            }
        val ys =
            (0 until raw.height).filter { y ->
                (0 until raw.width).any { x -> raw.getRGB(x, y) ushr 24 != 0 }
            }
        val result = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = result.createGraphics()
        g.drawImage(
            raw,
            (size - (xs.last() - xs.first() + 1)) / 2 - xs.first(),
            (size - (ys.last() - ys.first() + 1)) / 2 - ys.first(),
            null,
        )
        g.dispose()
        return result
    }
}

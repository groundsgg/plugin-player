package gg.grounds.player.settings

import com.google.gson.JsonParser
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

/** Pinned original Vanilla pixels; no Origin Realms assets or vector rasterizer. */
internal object VanillaMaterials {
    private const val TEXTURES = "assets/minecraft/textures/"
    private val cache = mutableMapOf<String, BufferedImage>()
    private val icons by lazy {
        resource("icons.json").inputStream().reader().use {
            JsonParser.parseReader(it).asJsonObject
        }
    }

    fun resource(name: String): ByteArray =
        checkNotNull(javaClass.getResourceAsStream("/menu-pack-source/settings/$name")).use {
            it.readAllBytes()
        }

    fun texture(path: String): BufferedImage =
        cache.getOrPut(path) {
            VanillaFonts.clientEntry(if (path.startsWith("assets/")) path else TEXTURES + path)
                .inputStream()
                .use(ImageIO::read)
                .let { image ->
                    // Mojang grayscale PNG samples are already GUI color values. ImageIO's
                    // CS_GRAY getRGB applies a transfer conversion (139 becomes195).
                    if (image.colorModel.colorSpace.type != java.awt.color.ColorSpace.TYPE_GRAY)
                        image
                    else
                        BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_ARGB)
                            .apply {
                                require(image.colorModel.getComponentSize(0) == 8)
                                for (y in 0 until height) for (x in 0 until width) {
                                    val gray = image.raster.getSample(x, y, 0)
                                    val alpha =
                                        if (image.colorModel.hasAlpha())
                                            image.raster.getSample(x, y, 1)
                                        else 255
                                    setRGB(
                                        x,
                                        y,
                                        (alpha shl 24) or (gray shl 16) or (gray shl 8) or gray,
                                    )
                                }
                            }
                }
        }

    /** Exact native pixels, with only declared crops and the neutral GUI-button background mask. */
    fun icon(name: String, size: Int = 18): BufferedImage {
        val spec = icons.getAsJsonObject(name)
        var image = texture(spec["entry"].asString)
        spec.getAsJsonArray("crop")?.let { c ->
            image = image.getSubimage(c[0].asInt, c[1].asInt, c[2].asInt, c[3].asInt)
        }
        val source = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until image.height) for (x in 0 until image.width) {
            val p = image.getRGB(x, y)
            val r = p shr 16 and 255
            val g = p shr 8 and 255
            val b = p and 255
            val background = spec.has("maskNeutralBackground") && r == g && g == b && r < 220
            source.setRGB(x, y, if (background) 0 else p)
        }
        require(source.width <= size && source.height <= size)
        val xs =
            (0 until source.width).filter { x ->
                (0 until source.height).any { y -> source.getRGB(x, y) ushr 24 != 0 }
            }
        val ys =
            (0 until source.height).filter { y ->
                (0 until source.width).any { x -> source.getRGB(x, y) ushr 24 != 0 }
            }
        val out = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val ox = (size - (xs.last() - xs.first() + 1)) / 2 - xs.first()
        val oy = (size - (ys.last() - ys.first() + 1)) / 2 - ys.first()
        for (y in 0 until source.height) for (x in 0 until source.width) {
            if (source.getRGB(x, y) ushr 24 != 0) out.setRGB(x + ox, y + oy, source.getRGB(x, y))
        }
        return out
    }

    /** Mojang's nine-slice metadata: native border pixels and tiled, unstretched center pixels. */
    fun nineSlice(path: String, w: Int, h: Int): BufferedImage {
        val image = texture(path)
        val json =
            VanillaFonts.clientEntry(TEXTURES + path + ".mcmeta").inputStream().reader().use {
                JsonParser.parseReader(it).asJsonObject
            }
        val scaling = json.getAsJsonObject("gui").getAsJsonObject("scaling")
        require(scaling["type"].asString == "nine_slice")
        require(scaling["width"].asInt == image.width && scaling["height"].asInt == image.height)
        val border = scaling["border"]
        fun side(name: String) =
            if (border.isJsonPrimitive) border.asInt else border.asJsonObject[name].asInt
        val left = side("left")
        val right = side("right")
        val top = side("top")
        val bottom = side("bottom")
        require(w >= left + right && h >= top + bottom)
        fun at(v: Int, target: Int, size: Int, before: Int, after: Int) =
            when {
                v < before -> v
                v >= target - after -> size - (target - v)
                else -> before + (v - before) % (size - before - after)
            }
        return BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB).apply {
            for (y in 0 until h) for (x in 0 until w) setRGB(
                x,
                y,
                image.getRGB(
                    at(x, w, image.width, left, right),
                    at(y, h, image.height, top, bottom),
                ),
            )
        }
    }

    /** Native 22px beacon control: one-pixel bevel, no mcmeta; repeat only its flat center. */
    fun containerButton(w: Int, h: Int, selected: Boolean = false): BufferedImage {
        val image =
            texture("gui/sprites/container/beacon/button${if (selected) "_selected" else ""}.png")
        require(image.width == 22 && image.height == 22 && w >= 2 && h >= 2)
        fun at(v: Int, size: Int) =
            when (v) {
                0 -> 0
                size - 1 -> 21
                else -> 1 + (v - 1) % 20
            }
        return BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB).apply {
            for (y in 0 until h) for (x in 0 until w) setRGB(x, y, image.getRGB(at(x, w), at(y, h)))
        }
    }

    /** Grounds classic variant: compose original Vanilla slices, then declared region colors. */
    fun classicButton(w: Int, h: Int, face: Int = 0x949494): BufferedImage {
        require(w >= 5 && h >= 6)
        val out = nineSlice("gui/sprites/widget/button.png", w, h)
        // Original menu outline stays black; the native text-field border supplies a full rim.
        paste(
            out,
            tint(
                nineSlice("gui/sprites/widget/text_field_highlighted.png", w - 2, h - 3),
                186,
                186,
                186,
                255,
            ),
            1,
            1,
        )
        paste(
            out,
            tint(
                tile("gui/sprites/container/beacon/button.png", 1, 1, 20, 20, w - 4, h - 5),
                face shr 16 and 255,
                face shr 8 and 255,
                face and 255,
                139,
            ),
            2,
            2,
        )
        paste(
            out,
            tint(tile("gui/container/inventory.png", 80, 163, 9, 1, w - 2, 1), 88, 88, 90, 85),
            1,
            h - 2,
        )
        return out
    }

    fun tint(image: BufferedImage, r: Int, g: Int, b: Int, base: Int = 112): BufferedImage =
        BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_ARGB).apply {
            for (y in 0 until height) for (x in 0 until width) {
                val p = image.getRGB(x, y)
                val light = p shr 16 and 255
                setRGB(
                    x,
                    y,
                    (p and -0x1000000) or
                        ((light * r / base).coerceIn(0, 255) shl 16) or
                        ((light * g / base).coerceIn(0, 255) shl 8) or
                        (light * b / base).coerceIn(0, 255),
                )
            }
        }

    /**
     * Warm selected gold retains source shading without clipping the bright native face to yellow.
     */
    fun gold(image: BufferedImage): BufferedImage =
        BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_ARGB).apply {
            for (y in 0 until height) for (x in 0 until width) {
                val p = image.getRGB(x, y)
                val l = p shr 16 and 255
                val r = if (l < 64) l * 110 / 64 else 215 + (l - 64) * 40 / 191
                val g = if (l < 64) l * 80 / 64 else 157 + (l - 64) * 78 / 191
                val b = if (l < 64) l * 20 / 64 else 25 + (l - 64) * 75 / 191
                setRGB(x, y, (p and -0x1000000) or (r shl 16) or (g shl 8) or b)
            }
        }

    fun tile(path: String, x0: Int, y0: Int, sw: Int, sh: Int, w: Int, h: Int): BufferedImage {
        val source = texture(path)
        return BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB).apply {
            for (y in 0 until h) for (x in 0 until w) setRGB(
                x,
                y,
                source.getRGB(x0 + x % sw, y0 + y % sh),
            )
        }
    }

    fun paste(target: BufferedImage, source: BufferedImage, x0: Int, y0: Int) {
        for (y in 0 until source.height) for (x in 0 until source.width) if (
            source.getRGB(x, y) ushr 24 != 0
        )
            target.setRGB(x + x0, y + y0, source.getRGB(x, y))
    }

    /** Nearest-pixel reduction is used only for the existing small check marker, never icons. */
    fun marker(w: Int, h: Int): BufferedImage {
        val source = texture("gui/sprites/icon/checkmark.png")
        return BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB).apply {
            for (y in 0 until h) for (x in 0 until w) setRGB(
                x,
                y,
                source.getRGB(x * source.width / w, y * source.height / h),
            )
        }
    }
}

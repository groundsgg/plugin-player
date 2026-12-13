package gg.grounds.player.settings

import com.google.gson.JsonParser
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.security.MessageDigest
import javax.imageio.ImageIO

/**
 * Engineering export of the approved transparent atlas; existing Vanilla originals stay literal.
 */
internal object CurrentIconSource {
    private val manifest by lazy {
        JsonParser.parseString(
                VanillaMaterials.resource("approved-icons.json").toString(Charsets.UTF_8)
            )
            .asJsonObject
    }
    private val atlas by lazy {
        val bytes = VanillaMaterials.resource("approved-icons.png")
        val hash =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
                "%02x".format(it)
            }
        check(hash == manifest["sourceSHA256"].asString) { "Approved icon atlas hash mismatch" }
        ImageIO.read(bytes.inputStream())
    }
    val nativeRoles =
        setOf("region", "region_preference", "alerts", "gameplay", "particles", "chat_filter")

    fun image(sprite: MenuSprite): BufferedImage {
        val compact = sprite.name.startsWith("v4_current_nav_")
        val popup = sprite.name == "v4_current_popup_language"
        val name =
            if (popup) "language"
            else sprite.name.removePrefix("v4_current_icon_").removePrefix("v4_current_nav_")
        if (name in nativeRoles)
            return MenuPack.image(
                if (compact) MenuArt.navigation28Icons.getValue(name)
                else MenuArt.conceptIcons.getValue(name)
            )
        val crop =
            manifest.getAsJsonObject("icons").getAsJsonObject(name).getAsJsonArray("crop").map {
                it.asInt
            }
        val source = atlas.getSubimage(crop[0], crop[1], crop[2], crop[3])
        val binary = BufferedImage(source.width, source.height, BufferedImage.TYPE_INT_ARGB)
        val threshold = manifest["alphaThreshold"].asInt
        for (y in 0 until source.height) for (x in 0 until source.width) {
            val pixel = source.getRGB(x, y)
            if (pixel ushr 24 >= threshold) binary.setRGB(x, y, pixel or 0xff000000.toInt())
        }
        val maxInk = if (popup) 14 else if (compact) 18 else 20
        val factor = maxInk.toDouble() / maxOf(source.width, source.height)
        val width = kotlin.math.round(source.width * factor).toInt()
        val height = kotlin.math.round(source.height * factor).toInt()
        return BufferedImage(sprite.width, sprite.height, BufferedImage.TYPE_INT_ARGB).apply {
            val g = createGraphics()
            g.setRenderingHint(
                RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR,
            )
            g.drawImage(
                binary,
                (sprite.width - width) / 2,
                (sprite.height - height) / 2,
                width,
                height,
                null,
            )
            g.dispose()
            // Invisible native-cutoff carrier preserves the declared bitmap advance, as in old
            // icons.
            setRGB(sprite.width - 1, sprite.height - 1, 0x01ffffff)
        }
    }
}

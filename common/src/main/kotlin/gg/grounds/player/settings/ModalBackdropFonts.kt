package gg.grounds.player.settings

import net.kyori.adventure.key.Key

/** Backdrop-only font keys; identical source glyphs are lowered to their absolute canvas Y. */
internal object ModalBackdropFonts {
    fun art(y: Int, font: Key = MenuFonts.ART): Key =
        Key.key(
            "grounds",
            "menu/modal_${if (font == MenuFonts.CURRENT_ART) "current" else "base"}_art_$y",
        )

    fun sourceArt(font: Key?): Key? =
        when {
            font?.value()?.startsWith("menu/modal_current_art_") == true -> MenuFonts.CURRENT_ART
            font?.value()?.startsWith("menu/modal_base_art_") == true -> MenuFonts.ART
            else -> font
        }

    fun text(role: MenuFonts.Role?, title: Boolean, y: Int): Key =
        Key.key(
            "grounds",
            "menu/modal_base_${role?.name?.lowercase() ?: if(title) "title" else "text"}_$y",
        )

    fun isArt(font: Key?): Boolean = font != null && font != sourceArt(font)

    fun isBase(font: Key?): Boolean =
        font?.value()?.startsWith("menu/modal_base_") == true || isArt(font)
}

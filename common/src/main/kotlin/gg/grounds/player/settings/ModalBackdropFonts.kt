package gg.grounds.player.settings

import net.kyori.adventure.key.Key

/** Backdrop-only font keys; identical source glyphs are lowered to their absolute canvas Y. */
internal object ModalBackdropFonts {
    fun art(y: Int): Key = Key.key("grounds", "menu/modal_base_art_$y")

    fun text(role: MenuFonts.Role?, title: Boolean, y: Int): Key =
        Key.key(
            "grounds",
            "menu/modal_base_${role?.name?.lowercase() ?: if(title) "title" else "text"}_$y",
        )

    fun isArt(font: Key?): Boolean = font?.value()?.startsWith("menu/modal_base_art_") == true

    fun isBase(font: Key?): Boolean = font?.value()?.startsWith("menu/modal_base_") == true
}

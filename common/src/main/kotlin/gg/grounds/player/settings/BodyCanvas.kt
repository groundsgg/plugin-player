package gg.grounds.player.settings

import net.kyori.adventure.key.Key
import net.kyori.adventure.nbt.api.BinaryTagHolder
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.ShadowColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration

/** Something placed on the canvas, in panel pixels (origin top-left). */
internal sealed interface Element {
    val y: Int

    data class Art(
        val sprite: MenuSprite,
        val x: Int,
        override val y: Int,
        val tint: TextColor = NamedTextColor.WHITE,
    ) : Element

    data class Label(
        val text: String,
        val x: Int,
        override val y: Int,
        val color: TextColor = NamedTextColor.WHITE,
        val shadow: Boolean = true,
        /** Drawn twice the size in [MenuFonts.TITLE]; only on a line's top (y a multiple of 9). */
        val title: Boolean = false,
        val bold: Boolean = false,
        val role: MenuFonts.Role? = null,
    ) : Element {
        val width: Int
            get() =
                if (role != null) MenuFonts.roleWidth(text, role, bold)
                else if (title) MenuFonts.titleWidth(text, bold)
                else MenuFonts.textWidth(text, bold)
    }

    /**
     * An invisible rectangle with a click [action] and/or a [hover] tooltip. Draw its look with
     * [Art]/[Label].
     */
    data class Hit(
        val x: Int,
        override val y: Int,
        val w: Int,
        val h: Int,
        val action: Key?,
        val hover: Component? = null,
        val outlined: Boolean = false,
    ) : Element
}

/**
 * Paints [Element]s into one dialog body component.
 *
 * The body is lines of text [MenuFonts.LINE_HEIGHT] apart, each centred. Every line is built to
 * advance exactly [width] px net, so centring puts every line's x = 0 on the same column, and
 * within a line the cursor is steered with [MenuFonts.move].
 *
 * An element is drawn on the line its top falls into, dropped by the remaining 0..8 px via the dy
 * variant of its font. Hits are different. The 26.3 client tests a click against every glyph of a
 * line whose *visible* glyphs' bounds contain the point, and the last glyph with a click event
 * under it wins. So each line *starts* with a strictly left-to-right run covering
 * [0, width): invisible bitmap strips ([MenuArt.hits]) where a hit overlaps that line's 9 px band,
 * plain space elsewhere. The strips both make the band count as part of the line and carry the
 * click; the art drawn after them has no click and never takes one.
 *
 * Ordinary hits therefore belong on the 9 px grid (y and h multiples of 9): two hits sharing a line
 * cannot be told apart, and the line goes to whichever covers more of it.
 */
internal class BodyCanvas(val width: Int, private val height: Int) {
    internal val elements = mutableListOf<Element>()
    private val modals = mutableListOf<Modal>()
    val hasModal: Boolean
        get() = modals.isNotEmpty()

    private data class Modal(
        val x: Int,
        val y: Int,
        val w: Int,
        val h: Int,
        val elements: List<Element>,
    ) {
        fun intersects(left: Int, top: Int, right: Int, bottom: Int) =
            x < right && left < x + w && y < bottom && top < y + h

        fun clip(hit: Element.Hit): Element.Hit? {
            val left = maxOf(hit.x, x)
            val top = maxOf(hit.y, y)
            val right = minOf(hit.x + hit.w, x + w)
            val bottom = minOf(hit.y + hit.h, y + h)
            return if (left < right && top < bottom)
                hit.copy(x = left, y = top, w = right - left, h = bottom - top)
            else null
        }
    }

    fun art(sprite: MenuSprite, x: Int, y: Int) = apply { elements += Element.Art(sprite, x, y) }

    /** Opaque tiled surface, partitioned around a future popup before modal masking. */
    fun fill(rect: UiRect, tile: MenuSprite, edge: MenuSprite, cutout: UiRect? = null) = apply {
        require(
            rect.y % 9 == 0 && rect.height >= 0 && rect.height % tile.height == 0 && rect.width >= 0
        )
        require(edge.width == 1 && edge.height == tile.height)
        require(cutout == null || (cutout.y % 9 == 0 && cutout.height % 9 == 0))
        for (y in rect.y until rect.y + rect.height step tile.height) {
            val spans =
                if (cutout != null && y < cutout.y + cutout.height && cutout.y < y + tile.height) {
                    listOf(
                        rect.x to minOf(rect.x + rect.width, cutout.x),
                        maxOf(rect.x, cutout.x + cutout.width) to rect.x + rect.width,
                    )
                } else listOf(rect.x to rect.x + rect.width)
            for ((left, right) in spans) {
                var x = left
                while (x + tile.width <= right) {
                    art(tile, x, y)
                    x += tile.width
                }
                while (x < right) {
                    art(edge, x, y)
                    x++
                }
            }
        }
    }

    /** Multiplies existing colors; dark text stays dark and colored artwork keeps its hue. */
    fun tintBase(art: TextColor, text: TextColor) = apply {
        elements.replaceAll { element ->
            when (element) {
                is Element.Art -> element.copy(tint = multiply(element.tint, art))
                is Element.Label -> element.copy(color = multiply(element.color, text))
                is Element.Hit -> element
            }
        }
    }

    private fun multiply(color: TextColor, factor: TextColor): TextColor =
        TextColor.color(
            color.red() * factor.red() / 255,
            color.green() * factor.green() / 255,
            color.blue() * factor.blue() / 255,
        )

    fun label(
        text: String,
        x: Int,
        y: Int,
        color: TextColor = NamedTextColor.WHITE,
        shadow: Boolean = true,
        title: Boolean = false,
        bold: Boolean = false,
        role: MenuFonts.Role? = null,
    ) = apply { elements += Element.Label(text, x, y, color, shadow, title, bold, role) }

    /** Centers painted pixels, rather than a provider's line box or trailing advance. */
    fun centeredLabel(
        text: String,
        rect: UiRect,
        color: TextColor = NamedTextColor.WHITE,
        bold: Boolean = false,
        role: MenuFonts.Role? = null,
        shadow: Boolean = false,
    ) = apply {
        val ink =
            if (role == null) MenuFonts.inkBounds(text, bold)
            else MenuFonts.roleInk(text, role, bold)
        label(
            text,
            rect.x + (rect.width - ink.width - if (shadow) MenuFonts.SHADOW_OFFSET else 0) / 2 -
                ink.x,
            rect.y + (rect.height - ink.height - if (shadow) MenuFonts.SHADOW_OFFSET else 0) / 2 -
                ink.y,
            color,
            shadow = shadow,
            bold = bold,
            role = role,
        )
    }

    fun closeButton(x: Int, y: Int, action: Key, label: String) {
        art(MenuArt.materialClose, x, y)
        elements += Element.Hit(x, y, 18, 18, action, Component.text(label), outlined = true)
    }

    /** Exact per-pixel hit rows. Bank indices and row codes match CompassOutline. */
    fun button(x: Int, y: Int, w: Int, h: Int, action: Key?, hover: Component? = null) {
        if (action != null) elements += Element.Hit(x, y, w, h, action, hover, outlined = true)
    }

    fun hit(x: Int, y: Int, w: Int, h: Int, action: Key?, hover: Component? = null) = apply {
        elements += Element.Hit(x, y, w, h, action, hover)
    }

    /**
     * Add an explicit top layer. Its rectangle masks intersecting visuals and blocks all base hits.
     */
    fun modal(x: Int, y: Int, w: Int, h: Int, content: BodyCanvas.() -> Unit) = apply {
        require(w > 0 && h > 0) { "modal bounds must be positive" }
        require(y % MenuFonts.LINE_HEIGHT == 0 && h % MenuFonts.LINE_HEIGHT == 0) {
            "modal vertical bounds must align to ${MenuFonts.LINE_HEIGHT}px hit rows"
        }
        val layer = BodyCanvas(width, height).apply(content)
        require(layer.modals.isEmpty()) { "nested modal layers are not supported" }
        modals += Modal(x, y, w, h, layer.elements.toList())
    }

    val lineCount: Int
        get() = (height + MenuFonts.LINE_HEIGHT - 1) / MenuFonts.LINE_HEIGHT

    /**
     * [clickKey] turns each logical action into the key actually sent, e.g. a [ClickTokens] token.
     */
    fun render(
        clickKey: (Key) -> Key = { it },
        outlineHover: (Component) -> HoverEvent<*>? = { null },
    ): Component {
        val root = Component.text()
        for (line in 0 until lineCount) {
            if (line > 0) root.append(Component.newline())
            renderLine(line, clickKey, outlineHover).forEach(root::append)
        }
        return root.build()
    }

    private fun renderLine(
        line: Int,
        clickKey: (Key) -> Key,
        outlineHover: (Component) -> HoverEvent<*>?,
    ): List<Component> {
        val out = mutableListOf<Component>()
        val top = line * MenuFonts.LINE_HEIGHT
        val bottom = top + MenuFonts.LINE_HEIGHT

        // 1. hit spans, strictly left to right, covering the full width. Where two hits share
        // this line, it goes to whichever covers more of it and the other drops out where their
        // x ranges collide.
        var cursor = 0
        val claimed = mutableListOf<Element.Hit>()
        val hits =
            if (modals.isEmpty()) elements.filterIsInstance<Element.Hit>()
            else
                modals.flatMap { modal ->
                    modal.elements.filterIsInstance<Element.Hit>().mapNotNull(modal::clip)
                }
        hits
            .filter { !it.outlined && it.y < bottom && it.y + it.h > top }
            .sortedByDescending { minOf(bottom, it.y + it.h) - maxOf(top, it.y) }
            .forEach { hit ->
                if (claimed.none { it.x < hit.x + hit.w && hit.x < it.x + it.w }) claimed += hit
            }
        for (hit in claimed.sortedBy { it.x }) {
            val to = minOf(hit.x + hit.w, width)
            if (hit.x > cursor) out += space(hit.x - cursor)
            out += span(to - hit.x, hit, clickKey)
            cursor = to
        }
        if (cursor < width) out += space(width - cursor)
        out += space(-width)
        cursor = 0

        // The nav_hit bitmap uses a negative ascent to target a pixel on the following line.
        for (hit in hits.filter { it.outlined }) {
            val first = maxOf(hit.y, bottom)
            val end = minOf(hit.y + hit.h, bottom + 9)
            if (first >= end) continue
            val label = hit.hover as? TextComponent
            val click =
                ClickEvent.custom(
                    clickKey(requireNotNull(hit.action)),
                    BinaryTagHolder.binaryTagHolder("{}"),
                )
            val bank =
                when (hit.w to hit.h) {
                    18 to 18 -> 0
                    28 to 28 -> 1
                    28 to 14 -> 2
                    96 to 18 -> 3
                    126 to 18 -> 4
                    144 to 18 -> 5
                    190 to 18 -> 6
                    99 to 18 -> 7
                    else -> error("Unsupported settings control size")
                }
            val row = if (bank == 0) 62 else 53 + bank
            val tooltipWidth =
                label?.content()?.lines()?.maxOf { MenuFonts.textWidth(it) }?.coerceAtMost(511) ?: 0
            val payload = (tooltipWidth shl 15) or (row shl 9) or hit.x
            out += space(hit.x)
            for (y in first until end) {
                val marker =
                    Component.text(
                            String(CharArray(8) { (0xe010 + (y - hit.y) * 8 + it).toChar() })
                        )
                        .font(Key.key("grounds", "menu/outline"))
                        .color(TextColor.color(payload))
                        .shadowColor(ShadowColor.none())
                        .append(space(-16))
                val tooltip =
                    if (label == null) outlineHover(marker)
                    else HoverEvent.showText(Component.text().append(marker).append(label).build())
                out +=
                    Component.text((0xe000 + bank * 16 + y % 9).toChar())
                        .font(Key.key("grounds", "menu/nav_hit"))
                        .shadowColor(ShadowColor.none())
                        .clickEvent(click)
                        .hoverEvent(tooltip)
                out += space(-hit.w)
            }
            out += space(-hit.x)
        }

        // A modal backdrop is emitted entirely on the first body line. Its absolute-Y fonts
        // keep the same glyph pixels/advances while every popup row draws strictly afterwards.
        val passes =
            if (modals.isEmpty())
                listOf(
                    false to
                        elements
                            .filter { it !is Element.Hit && it.y in top until bottom }
                            .sortedBy { if (it is Element.Art) 0 else 1 }
                )
            else
                listOf(
                    true to
                        if (line == 0)
                            elements
                                .filter { it !is Element.Hit }
                                .sortedWith(
                                    compareBy<Element> { it.y / 9 }
                                        .thenBy { if (it is Element.Art) 0 else 1 }
                                )
                        else emptyList(),
                    false to
                        modals
                            .flatMap { it.elements }
                            .filter { it !is Element.Hit && it.y in top until bottom }
                            .sortedBy { if (it is Element.Art) 0 else 1 },
                )
        for ((backdrop, anchored) in passes) for (e in anchored) {
            val dy = if (backdrop) e.y else e.y - top
            when (e) {
                is Element.Art -> {
                    out += space(e.x - cursor)
                    out +=
                        Component.text(e.sprite.glyph(if (backdrop) 0 else dy).toString())
                            .font(
                                if (backdrop) ModalBackdropFonts.art(e.y, e.sprite.font)
                                else e.sprite.font
                            )
                            .color(e.tint)
                            .shadowColor(ShadowColor.none())
                    cursor = e.x + e.sprite.advance
                }
                is Element.Label -> {
                    out += space(e.x - cursor)
                    require(!e.title || backdrop || dy == 0) {
                        "a title sits on a line's top, not ${dy}px into it"
                    }
                    val font =
                        if (backdrop) ModalBackdropFonts.text(e.role, e.title, e.y)
                        else
                            e.role?.let { MenuFonts.roleFont(it, dy) }
                                ?: if (e.title) MenuFonts.TITLE else MenuFonts.text(dy)
                    val label =
                        Component.text(e.text)
                            .font(font)
                            .color(e.color)
                            .decoration(TextDecoration.BOLD, e.bold)
                    out += if (e.shadow) label else label.shadowColor(ShadowColor.none())
                    cursor = e.x + e.width
                }
                is Element.Hit -> error("unreachable")
            }
        }

        // 3. end the line exactly `width` px from where it started
        out += space(width - cursor)
        return out.filter { it !is TextComponent || it.content().isNotEmpty() }
    }

    /** Unmasked scene layers, used to verify a true backdrop-first native draw pass. */
    internal fun drawingLayers(): List<List<Element>> =
        listOf(elements.toList()) +
            modals.map { modal ->
                modal.elements.mapNotNull { element ->
                    if (element is Element.Hit) modal.clip(element) else element
                }
            }

    /** Complete painter layers; opaque foreground pixels, rather than element deletion, occlude. */
    internal fun visualLayers(): List<List<Element>> =
        drawingLayers().map { layer -> layer.filter { it !is Element.Hit } }

    internal fun visualElements(): List<Element> = visualLayers().flatten()

    private fun space(px: Int): Component = Component.text(MenuFonts.move(px)).font(MenuFonts.SPACE)

    /**
     * A hit's span: [MenuArt.hits] strips adding up to [px], each followed by a 1 px step back (a
     * bitmap glyph advances one past its art). The strips carry the click and the tooltip; the step
     * back carries nothing.
     */
    private fun span(px: Int, hit: Element.Hit, clickKey: (Key) -> Key): List<Component> {
        // Minestom cannot encode a custom click without a payload, so send an empty compound
        val click =
            hit.action?.let {
                ClickEvent.custom(clickKey(it), BinaryTagHolder.binaryTagHolder("{}"))
            }
        val hover = hit.hover?.let { HoverEvent.showText(it) }
        return MenuFonts.powers
            .filter { px and (1 shl it) != 0 }
            .flatMap { bit ->
                val strip =
                    Component.text(MenuArt.hits[bit].glyph(0).toString())
                        .font(MenuFonts.ART)
                        .color(NamedTextColor.WHITE)
                        .shadowColor(ShadowColor.none())
                        .clickEvent(click)
                        .hoverEvent(hover)
                listOf(strip, space(-1))
            }
    }
}

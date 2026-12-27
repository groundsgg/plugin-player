package gg.grounds.player.settings

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.TextDecoration

/**
 * Lays a body out and resolves clicks and hovers the way the 26.3 client does.
 *
 * 26.3 does not walk advances any more (`ActiveTextCollector.findElementUnderCursor`). Every body
 * line is its own render state; a point counts for a line only inside that line's bounds, and the
 * bounds grow with *visible* glyphs alone (bitmap quads), never with space-font glyphs. Inside the
 * bounds every glyph is tested against its active rectangle (a bitmap glyph: its quad's top/bottom,
 * x to x + advance; a space glyph: x to x + advance over the 9 px line), visible glyphs first, then
 * the empty areas, and the last match that carries the wanted event wins.
 */
internal object ClientSim {
    /** One glyph as laid out: its advance, the font it came from and the style events on it. */
    data class Glyph(
        val advance: Int,
        val font: Key?,
        val ch: Char,
        val click: Key?,
        val hover: Component?,
    )

    private val titleGlyphBounds: Map<Int, Pair<Int, Int>> by lazy {
        val json =
            com.google.gson.JsonParser.parseString(
                    MenuPack.files()
                        .getValue("assets/grounds/font/menu/title.json")
                        .toString(Charsets.UTF_8)
                )
                .asJsonObject
        buildMap {
            json.getAsJsonArray("providers").forEach { element ->
                val provider = element.asJsonObject
                if (provider["type"].asString == "bitmap") {
                    val top = 7 - provider["ascent"].asInt
                    val bounds = top to top + provider["height"].asInt
                    provider.getAsJsonArray("chars").forEach { row ->
                        row.asString
                            .codePoints()
                            .filter { it != 0 }
                            .forEach { cp -> putIfAbsent(cp, bounds) }
                    }
                }
            }
        }
    }

    internal fun titleBounds(ch: Char): Pair<Int, Int> = titleGlyphBounds.getValue(ch.code)

    /** First matching provider bounds, including the accented 12px provider's -3/+1 overhang. */
    internal fun textBounds(ch: Char): Pair<Int, Int> {
        if (ch == ' ') return 0 to 9
        val provider = VanillaFonts.providers.first { it.chars.any { row -> ch in row } }
        val top = 7 - provider.ascent
        return top to top + provider.height
    }

    private data class Area(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val visible: Boolean,
        val click: Key?,
        val hover: Component?,
    ) {
        fun contains(x: Int, y: Int) = x >= left && x < right && y >= top && y < bottom
    }

    private val spaceAdvance: Map<Char, Int> =
        MenuFonts.powers
            .flatMap {
                listOf(MenuFonts.negChar(it) to -(1 shl it), MenuFonts.posChar(it) to (1 shl it))
            }
            .toMap()

    private val spriteByGlyph: Map<Pair<Key, Char>, Pair<MenuSprite, Int>> =
        MenuArt.sprites
            .flatMap { s ->
                (0 until MenuFonts.LINE_HEIGHT).map { (s.font to s.glyph(it)) to (s to it) }
            }
            .toMap()

    private fun role(font: Key?): MenuFonts.Role? =
        MenuFonts.Role.entries.firstOrNull {
            font?.value()?.startsWith("menu/concept_${it.name.lowercase()}_") == true ||
                font?.value()?.startsWith("menu/modal_base_${it.name.lowercase()}_") == true
        }

    /** Independent bitmap-width scan at the new provider height, as in BitmapProvider. */
    internal fun roleAdvance(ch: Char, role: MenuFonts.Role): Int {
        if (ch == ' ') return 4
        val provider = VanillaFonts.providers.first { it.chars.any { row -> ch in row } }
        val row = provider.chars.indexOfFirst { ch in it }
        val col = provider.chars[row].indexOf(ch)
        val image = VanillaFonts.texture(provider)
        val cw = image.width / provider.chars[0].length
        val chh = image.height / provider.chars.size
        var right = -1
        for (x in 0 until cw) for (y in 0 until chh) if (
            image.getRGB(col * cw + x, row * chh + y) ushr 24 != 0
        )
            right = maxOf(right, x)
        val height = kotlin.math.floor(provider.height * role.size / 8.0 + .5).toInt()
        return (.5f + (right + 1) * height.toFloat() / chh).toInt() + 1
    }

    private fun roleBounds(ch: Char, role: MenuFonts.Role): Pair<Int, Int> {
        if (ch == ' ') return 0 to 9
        val provider = VanillaFonts.providers.first { it.chars.any { row -> ch in row } }
        val scale = role.size / 8.0
        val top = kotlin.math.floor((7 - provider.ascent) * scale + .5).toInt()
        return top to top + kotlin.math.floor(provider.height * scale + .5).toInt()
    }

    /** Flattens the body into lines of glyphs, the way the client lays it out. */
    fun tooltip(component: Component): Component? {
        val hover = component.hoverEvent()?.value() as? Component ?: return null
        if (component.font()?.value() != "menu/nav_hit") return hover
        val children = hover.children()
        check(children.first().font()?.value() == "menu/outline")
        return children[1]
    }

    fun lines(body: Component): List<List<Glyph>> {
        val lines = mutableListOf(mutableListOf<Glyph>())
        fun walk(c: Component) {
            if (c is TextComponent) {
                val click = (c.clickEvent()?.payload() as? ClickEvent.Payload.Custom)?.key()
                val visibleHover = tooltip(c)
                for (ch in c.content()) {
                    if (ch == '\n') {
                        lines += mutableListOf<Glyph>()
                        continue
                    }
                    val adv =
                        when {
                            c.font()?.value() == "menu/nav_hit" ->
                                listOf(18, 28, 28, 96, 126, 144, 190, 99)[(ch.code - 0xe000) / 16]
                            c.font() == MenuFonts.SPACE -> spaceAdvance.getValue(ch)
                            c.font() in setOf(MenuFonts.ART, MenuFonts.CURRENT_ART) ||
                                ModalBackdropFonts.isArt(c.font()) ->
                                spriteByGlyph
                                    .getValue(ModalBackdropFonts.sourceArt(c.font())!! to ch)
                                    .first
                                    .advance
                            c.font() == MenuFonts.TITLE ||
                                c.font()?.value()?.startsWith("menu/modal_base_title_") == true ->
                                MenuFonts.titleWidth(
                                    ch.toString(),
                                    c.decoration(TextDecoration.BOLD) == TextDecoration.State.TRUE,
                                )
                            else ->
                                role(c.font())?.let {
                                    roleAdvance(ch, it) +
                                        if (
                                            c.decoration(TextDecoration.BOLD) ==
                                                TextDecoration.State.TRUE
                                        )
                                            1
                                        else 0
                                }
                                    ?: MenuFonts.textWidth(
                                        ch.toString(),
                                        c.decoration(TextDecoration.BOLD) ==
                                            TextDecoration.State.TRUE,
                                    )
                        }
                    lines.last() += Glyph(adv, c.font(), ch, click, visibleHover)
                }
            }
            c.children().forEach(::walk)
        }
        walk(body)
        return lines
    }

    /** Every glyph of every line as the client measures it, in canvas pixels. */
    private fun areas(canvas: BodyCanvas): List<List<Area>> = areas(canvas.render())

    private fun areas(body: Component): List<List<Area>> =
        lines(body).mapIndexed { index, line ->
            val top = index * MenuFonts.LINE_HEIGHT
            var x = 0
            line.map { g ->
                val area =
                    when {
                        g.font?.value() == "menu/nav_hit" -> {
                            val y = top + 9 + (g.ch.code - 0xe000) % 16
                            Area(x, y, x + g.advance, y + 1, true, g.click, g.hover)
                        }
                        g.font == MenuFonts.SPACE ->
                            Area(x, top, x + g.advance, top + 9, false, g.click, g.hover)
                        g.font in setOf(MenuFonts.ART, MenuFonts.CURRENT_ART) ||
                            ModalBackdropFonts.isArt(g.font) -> {
                            val (sprite, normalDy) =
                                spriteByGlyph.getValue(
                                    ModalBackdropFonts.sourceArt(g.font)!! to g.ch
                                )
                            val dy =
                                if (ModalBackdropFonts.isArt(g.font))
                                    g.font!!.value().substringAfterLast('_').toInt()
                                else normalDy
                            Area(
                                x,
                                top + dy,
                                x + g.advance,
                                top + dy + sprite.height,
                                true,
                                g.click,
                                g.hover,
                            )
                        }
                        g.font == MenuFonts.TITLE ->
                            Area(
                                x,
                                top + titleBounds(g.ch).first,
                                x + g.advance,
                                top + titleBounds(g.ch).second,
                                g.ch != ' ',
                                g.click,
                                g.hover,
                            )
                        else -> {
                            val dy = g.font?.value()?.substringAfterLast('_')?.toIntOrNull() ?: 0
                            val bounds =
                                role(g.font)?.let { roleBounds(g.ch, it) } ?: textBounds(g.ch)
                            Area(
                                x,
                                top + dy + bounds.first,
                                x + g.advance,
                                top + dy + bounds.second,
                                g.ch != ' ',
                                g.click,
                                g.hover,
                            )
                        }
                    }
                x += g.advance
                area
            }
        }

    private fun <T : Any> find(layout: List<List<Area>>, x: Int, y: Int, pick: (Area) -> T?): T? {
        var result: T? = null
        for (line in layout) {
            val visible = line.filter { it.visible }
            if (visible.isEmpty()) continue
            val inBounds =
                x >= visible.minOf { it.left } &&
                    x < visible.maxOf { it.right } &&
                    y >= visible.minOf { it.top } &&
                    y < visible.maxOf { it.bottom }
            if (!inBounds) continue
            for (area in visible + line.filter { !it.visible }) {
                if (area.contains(x, y)) pick(area)?.let { result = it }
            }
        }
        return result
    }

    /** The click a press at canvas pixel (x, y) sends, or null. */
    fun clickAt(canvas: BodyCanvas, x: Int, y: Int): Key? = find(areas(canvas), x, y) { it.click }

    fun clickAt(body: Component, x: Int, y: Int): Key? = find(areas(body), x, y) { it.click }

    /** The tooltip shown with the mouse at canvas pixel (x, y), or null. */
    fun hoverAt(canvas: BodyCanvas, x: Int, y: Int): Component? =
        find(areas(canvas), x, y) { it.hover }

    /**
     * Every line nets exactly the canvas width and never runs outside ±width (so nothing wraps).
     */
    fun assertWellFormed(canvas: BodyCanvas) {
        val lines = lines(canvas.render())
        assertEquals(canvas.lineCount, lines.size)
        lines.forEachIndexed { i, line ->
            assertEquals(canvas.width, line.sumOf { it.advance }, "line $i width")
            var x = 0
            for (g in line) {
                x += g.advance
                assertTrue(x in -canvas.width..canvas.width, "line $i reaches $x")
            }
        }
    }

    /**
     * Every pixel row of every hit, at its left edge, centre and right edge, resolves to that hit:
     * its click if it has one, its tooltip otherwise. A whole row must answer, not just the part
     * that happens to sit on the first of its lines.
     */
    fun assertHitsExact(canvas: BodyCanvas) {
        val layout = areas(canvas)
        for (hit in canvas.elements.filterIsInstance<Element.Hit>()) {
            for (y in hit.y until hit.y + hit.h) {
                for (x in listOf(hit.x, hit.x + hit.w / 2, hit.x + hit.w - 1)) {
                    if (hit.action != null) {
                        assertEquals(
                            hit.action,
                            find(layout, x, y) { it.click },
                            "click at ($x, $y)",
                        )
                    }
                    if (hit.hover != null) {
                        assertEquals(
                            hit.hover,
                            find(layout, x, y) { it.hover },
                            "hover at ($x, $y)",
                        )
                    }
                }
            }
        }
    }

    /**
     * No label is painted over by art. Lines draw top to bottom, and a label dropped into its line
     * reaches into the next one, so art anchored on a later line would cover its lower rows.
     */
    fun assertNoCoveredText(canvas: BodyCanvas) {
        val arts = canvas.elements.filterIsInstance<Element.Art>()
        for (label in canvas.elements.filterIsInstance<Element.Label>()) {
            val line = label.y / MenuFonts.LINE_HEIGHT
            val ink =
                if (label.role != null) MenuFonts.roleInk(label.text, label.role, label.bold)
                else if (label.title)
                    UiRect(
                        0,
                        -MenuFonts.TITLE_TOP_OVERHANG,
                        label.width,
                        MenuFonts.TITLE_GLYPH_HEIGHT +
                            MenuFonts.TITLE_TOP_OVERHANG +
                            MenuFonts.TITLE_BOTTOM_OVERHANG,
                    )
                else MenuFonts.inkBounds(label.text, label.bold)
            val inkBottom = label.y + ink.y + ink.height
            val left = label.x + ink.x
            val right = left + ink.width
            for (art in arts) {
                val covers =
                    art.y / MenuFonts.LINE_HEIGHT > line &&
                        art.y < inkBottom &&
                        art.x < right &&
                        art.x + art.sprite.width > left &&
                        !art.sprite.name.startsWith("hit_")
                assertTrue(
                    !covers,
                    "'${label.text}' at y=${label.y} is covered by ${art.sprite.name}",
                )
            }
        }
    }
}

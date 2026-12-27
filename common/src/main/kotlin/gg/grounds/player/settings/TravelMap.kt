package gg.grounds.player.settings

import java.util.Locale
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component

/** Reuse the settings bitmap and sampling, without a preference action or automatic selection. */
object TravelMap {
    fun supports(code: String) = WorldMap.Continent.of(code) != null

    fun render(
        locale: Locale,
        current: String?,
        targets: Map<String, Pair<Key, Component>>,
    ): Component {
        val c = BodyCanvas(384, 162)
        c.fill(UiRect(3, 0, 377, 153), MenuArt.regionMapBackdrop, MenuArt.regionMapBackdropEdge)
        for (y in 0 until 153 step 9) {
            c.art(MenuArt.v4CompactFrameLeft, 0, y)
            c.art(MenuArt.v4CompactFrameRight, 380, y)
        }
        c.fill(UiRect(9, 153, 365, 9), MenuArt.v4CompactFrameBottom, MenuArt.v4InventoryBottomEdge)
        c.art(MenuArt.v4InventoryBottomLeft, 0, 153)
        c.art(MenuArt.v4InventoryBottomRight, 374, 153)
        val language = locale.language.takeIf { it in setOf("de", "es", "fr") } ?: "en"
        RegionTab.drawMap(c, 9, 0, current, language) { continent, picked ->
            targets[continent.code]?.takeUnless { continent == picked } ?: (null to null)
        }
        return c.render()
    }
}

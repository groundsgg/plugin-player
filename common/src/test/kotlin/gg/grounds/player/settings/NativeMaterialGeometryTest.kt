package gg.grounds.player.settings

import gg.grounds.i18n.Translations
import java.util.Locale
import kotlin.math.abs
import kotlin.test.*
import org.junit.jupiter.api.Test

class NativeMaterialGeometryTest {
    @Test
    fun `new controls retain genuine pinned widget grain bevel and outer outline`() {
        for (sprite in
            listOf(
                MenuArt.materialTab,
                MenuArt.materialTabShort,
                MenuArt.materialTabSquare32,
                MenuArt.materialTabSquare28,
                MenuArt.materialLanguage,
                MenuArt.materialLanguageMedium,
                MenuArt.materialLanguageWide,
                MenuArt.materialPopupOption,
            )) {
            val expected =
                VanillaMaterials.nineSlice(
                    "gui/sprites/widget/button.png",
                    sprite.width,
                    sprite.height,
                )
            val actual = MenuPack.image(sprite)
            for (y in 0 until sprite.height) for (x in 0 until sprite.width) assertEquals(
                expected.getRGB(x, y),
                actual.getRGB(x, y),
                "${sprite.name}@$x,$y",
            )
            val interior =
                (3 until sprite.height - 3)
                    .flatMap { y -> (3 until sprite.width - 3).map { x -> actual.getRGB(x, y) } }
                    .toSet()
            assertTrue(interior.size > 2, "Native grain must not become a flat face")
        }
        val normal = MenuPack.image(MenuArt.materialTab)
        val selected = MenuPack.image(MenuArt.materialTabSelected)
        for (x in 0 until 36) {
            assertEquals(normal.getRGB(x, 0), selected.getRGB(x, 0))
            assertEquals(normal.getRGB(x, 35), selected.getRGB(x, 35))
        }
        assertTrue((3 until 33).map { selected.getRGB(it, 10) }.toSet().size > 2)
    }

    @Test
    fun `thin corner adaptation retains the original native outer three pixel perimeter`() {
        for ((new, old) in
            listOf(
                MenuArt.materialTopLeft to MenuArt.v4InventoryTopLeft,
                MenuArt.materialTopRight to MenuArt.v4InventoryTopRight,
            )) {
            val actual = MenuPack.image(new)
            val original = MenuPack.image(old)
            for (y in 0 until 9) for (x in 0 until 9) {
                val outer = if (new == MenuArt.materialTopLeft) x < 3 else x >= 6
                if (y < 3 || outer) assertEquals(original.getRGB(x, y), actual.getRGB(x, y))
            }
        }
    }

    @Test
    fun `thin native cap and recentered header close keep exact client hits in every locale`() {
        val bundle =
            Translations.forBundle(
                "gg.grounds.player.settings.messages",
                SettingsMenu::class.java.classLoader,
            )
        for (locale in listOf("en", "de", "fr", "es")) {
            val text = SettingsMenu.textFor(bundle, Locale.forLanguageTag(locale))
            for (modal in listOf<SettingsModal?>(null, SettingsModal.Language)) {
                val canvas =
                    SettingsRenderer.render(
                        SettingsMenu.State(2, "eu", true, false),
                        SettingsUiState(SettingsMenu.Tab.GENERAL, modal = modal),
                        SettingsRenderer.metrics,
                        text,
                    )
                ClientSim.assertWellFormed(canvas)
                ClientSim.assertNoCoveredText(canvas)
                val image = ConceptCompositionPreviewTest().nativePreview(canvas)
                val p =
                    if (modal == null) UiRect(0, 0, 384, 36) else SettingsRenderer.LANGUAGE_POPUP
                val sampleX = if (modal == null) 80 else p.x + 70
                for (y in p.y + 3 until p.y + 9) assertTrue(
                    (image.getRGB(sampleX, y) and 255) < 90,
                    "Extra body-colored cap must not remain",
                )
                val close =
                    canvas.visualElements().filterIsInstance<Element.Art>().single {
                        it.sprite == MenuArt.materialClose && (modal == null || it.y >= p.y)
                    }
                val target = if (modal == null) 19.0 else p.y + 14.5
                assertTrue(abs(close.y + 9.0 - target) <= .5)
                val action =
                    if (modal == null) SettingsRenderer.CLOSE_MENU else SettingsRenderer.CLOSE_MODAL
                for (y in close.y until close.y + 18) assertEquals(
                    action,
                    ClientSim.clickAt(canvas, close.x + 9, y),
                )
                for (y in listOf(close.y - 1, close.y + 18)) assertTrue(
                    ClientSim.clickAt(canvas, close.x + 9, y) != action
                )
                val title =
                    canvas.visualElements().filterIsInstance<Element.Label>().single {
                        it.role == MenuFonts.Role.HEADER && (modal == null || it.y >= p.y)
                    }
                if (modal != null)
                    assertEquals(
                        p.x + 33,
                        title.x,
                        "Popup icon/title retain their left-aligned group",
                    )
                val ink = MenuFonts.roleInk(title.text, MenuFonts.Role.HEADER, title.bold)
                assertTrue(abs(title.y + ink.y + ink.height / 2.0 - target) <= .5)
            }
        }
    }
}

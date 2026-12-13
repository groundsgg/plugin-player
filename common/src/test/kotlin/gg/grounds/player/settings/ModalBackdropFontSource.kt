package gg.grounds.player.settings

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import gg.grounds.i18n.Translations
import java.util.Locale
import net.kyori.adventure.key.Key

/** Actual pack compiler metadata: only finite General/language/status backdrop placements. */
internal object ModalBackdropFontSource {
    private val texts =
        listOf("en", "de", "fr", "es").associateWith {
            SettingsMenu.textFor(
                Translations.forBundle(
                    "gg.grounds.player.settings.messages",
                    SettingsMenu::class.java.classLoader,
                ),
                Locale.forLanguageTag(it),
            )
        }

    private fun baseFont(e: Element): Key =
        when (e) {
            is Element.Art -> ModalBackdropFonts.art(e.y, e.sprite.font)
            is Element.Label -> ModalBackdropFonts.text(e.role, e.title, e.y)
            else -> error("No font for hits")
        }

    private fun base(
        text: (SettingsMessage) -> String,
        index: Int,
        status: SettingsMenu.SaveStatus,
    ): BodyCanvas {
        val state = SettingsMenu.State(index, "eu", true, false)
        state.language.status = status
        state.language.latest = SettingsMenu.Change(index)
        return SettingsRenderer.render(
            state,
            SettingsUiState(SettingsMenu.Tab.GENERAL),
            SettingsRenderer.metrics,
            text,
        )
    }

    fun files(): Map<String, ByteArray> {
        val placements = linkedMapOf<Key, MutableSet<MenuSprite>>()
        val labels = linkedMapOf<Key, Element.Label>()
        val previous =
            com.google.gson.JsonParser.parseString(
                    VanillaMaterials.resource("icons-previous-contract.json")
                        .toString(Charsets.UTF_8)
                )
                .asJsonObject
        for ((path, contract) in previous.getAsJsonObject("backdrop").entrySet()) {
            val key =
                Key.key("grounds", path.removePrefix("assets/grounds/font/").removeSuffix(".json"))
            placements[key] =
                contract.asJsonObject
                    .getAsJsonArray("sprites")
                    .map { name -> MenuArt.sprites.single { it.name == name.asString } }
                    .toMutableSet()
        }
        // Edge80's 32px navigation remains usable while a new compatible pack rolls out first.
        placements[ModalBackdropFonts.art(47)] =
            linkedSetOf(MenuArt.materialTabSquare32, MenuArt.materialTabSquare32Selected)
        placements[ModalBackdropFonts.art(51)] =
            MenuArt.conceptIcons
                .filterKeys {
                    it in setOf("general", "region", "social", "chat", "alerts", "gameplay")
                }
                .values
                .toMutableSet()

        for (text in texts.values) for (index in SettingsMenu.LANGUAGES.indices) for (status in
            SettingsMenu.SaveStatus.entries) {
            for (e in base(text, index, status).elements) when (e) {
                is Element.Art -> placements.getOrPut(baseFont(e)) { linkedSetOf() }.add(e.sprite)
                is Element.Label -> labels[baseFont(e)] = e
                else -> Unit
            }
        }
        val result = linkedMapOf<String, ByteArray>()
        for ((font, sprites) in placements) {
            val y = font.value().substringAfterLast('_').toInt()
            val providers = JsonArray()
            for (sprite in sprites.sortedBy { it.index }) providers.add(
                JsonObject().apply {
                    addProperty("type", "bitmap")
                    addProperty("file", "grounds:font/menu/${sprite.name}.png")
                    addProperty("height", sprite.height)
                    addProperty("ascent", 7 - y)
                    add("chars", JsonArray().apply { add(sprite.glyph(0).toString()) })
                }
            )
            result["assets/grounds/font/${font.value()}.json"] =
                JsonObject().apply { add("providers", providers) }.toString().toByteArray()
        }
        for ((font, label) in labels) result["assets/grounds/font/${font.value()}.json"] =
            (label.role?.let { MenuPack.roleFontJson(it, label.y) }
                    ?: MenuPack.textFontJson(label.y))
                .toByteArray()
        // Preserve the per-word-centered General heading used by already running clients.
        result.putIfAbsent(
            "assets/grounds/font/menu/modal_base_section_89.json",
            MenuPack.roleFontJson(MenuFonts.Role.SECTION, 89).toByteArray(),
        )
        return result
    }
}

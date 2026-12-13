package gg.grounds.player.settings

import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.abs
import kotlin.test.*
import org.junit.jupiter.api.Test

class VanillaAlignmentTest {
    @Test
    fun `header and every language name center their actual ink in all four locales`() {
        val translations =
            gg.grounds.i18n.Translations.forBundle(
                "gg.grounds.player.settings.messages",
                SettingsMenu::class.java.classLoader,
            )
        val report = mutableListOf("locale,kind,text,inkTop,inkBottom,center,target")
        for (locale in listOf("en", "de", "fr", "es")) {
            val text = SettingsMenu.textFor(translations, java.util.Locale.forLanguageTag(locale))
            for (language in SettingsMenu.LANGUAGES.indices) {
                val canvas =
                    SettingsMenu.layout(SettingsMenu.State(language, null, true, true), text)
                val labels = canvas.elements.filterIsInstance<Element.Label>()
                val header = labels.single { it.text == text(SettingsMessage.SETTINGS_TITLE) }
                val name =
                    SettingsMenu.LANGUAGES[language].let {
                        if (it.code == null) text(SettingsMessage.SETTINGS_CLIENT_DEFAULT)
                        else it.name
                    }
                val choice = labels.single { it.text == name }
                val button =
                    canvas.elements.filterIsInstance<Element.Art>().single {
                        it.sprite == SettingsRenderer.languageField(language, text).sprite
                    }
                for ((kind, label, target) in
                    listOf(
                        Triple("header", header, 19.0),
                        Triple("language", choice, button.y + 9.0),
                    )) {
                    val (top, bottom) = nativeInkRows(label)
                    val center = (top + bottom) / 2.0
                    assertTrue(
                        abs(center - target) <= .5,
                        "$locale/$name/$kind: center=$center,target=$target",
                    )
                    val measured =
                        if (label.role == null) MenuFonts.inkBounds(label.text, label.bold)
                        else MenuFonts.roleInk(label.text, requireNotNull(label.role), label.bold)
                    assertEquals(top, label.y + measured.y)
                    assertEquals(bottom, label.y + measured.y + measured.height)
                    report += "$locale,$kind,${label.text},$top,$bottom,$center,$target"
                }
            }
        }
        Files.createDirectories(Path.of("build/vanilla-round2"))
        Files.writeString(Path.of("build/vanilla-round2/alignment.csv"), report.joinToString("\n"))
    }

    @Test
    fun `main title visible ink centers on the real dark header surface`() {
        val text =
            SettingsMenu.textFor(
                gg.grounds.i18n.Translations.forBundle(
                    "gg.grounds.player.settings.messages",
                    SettingsMenu::class.java.classLoader,
                ),
                java.util.Locale.GERMAN,
            )
        val canvas = SettingsMenu.layout(SettingsMenu.State(2, null, true, true), text)
        val label =
            canvas.elements.filterIsInstance<Element.Label>().single {
                it.text == text(SettingsMessage.SETTINGS_TITLE)
            }
        val (top, bottom) = nativeInkRows(label)
        val center = (top + bottom) / 2.0
        assertTrue(
            abs(center - 19.0) <= .5,
            "dark header y3..35 including shade center19.0; actual title center=$center",
        )
    }

    private fun nativeInkRows(label: Element.Label): Pair<Int, Int> {
        val canvas = BodyCanvas(400, 180)
        canvas.elements += label.copy(x = 8)
        val image = ConceptCompositionPreviewTest().nativePreview(canvas)
        val rows =
            (0 until image.height).filter { y ->
                (0 until image.width).any { x -> image.getRGB(x, y) ushr 24 != 0 }
            }
        return rows.first() to rows.last() + 1
    }
}

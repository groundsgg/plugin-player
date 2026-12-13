package gg.grounds.player.settings

import com.google.gson.JsonParser
import gg.grounds.i18n.Translations
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Locale
import kotlin.test.*
import org.junit.jupiter.api.Test

class CompactNavigationTest {
    private fun hash(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun `navigation stays centered with compact squares motifs and unchanged exact hits`() {
        val translations =
            Translations.forBundle(
                "gg.grounds.player.settings.messages",
                SettingsMenu::class.java.classLoader,
            )
        for (locale in listOf("de", "en", "fr", "es")) for (tab in SettingsMenu.Tab.entries) {
            val text = SettingsMenu.textFor(translations, Locale.forLanguageTag(locale))
            val c =
                SettingsRenderer.render(
                    SettingsMenu.State(2, "eu", true, false),
                    SettingsUiState(tab),
                    SettingsRenderer.metrics,
                    text,
                )
            val hits =
                c.elements
                    .filterIsInstance<Element.Hit>()
                    .filter { h -> SettingsMenu.Tab.entries.any { it.key == h.action } }
                    .sortedBy { it.x }
            assertEquals(6, hits.size)
            val arts = c.elements.filterIsInstance<Element.Art>()
            for ((index, hit) in hits.withIndex()) {
                assertEquals(36, hit.w)
                assertEquals(36, hit.h)
                assertEquals(45, hit.y)
                if (index > 0) assertEquals(5, hit.x - hits[index - 1].x - 36)
                val face =
                    arts.single { it.x == hit.x + 4 && it.y == 49 && it.sprite.width in 27..36 }
                assertEquals(28, face.sprite.width)
                assertEquals(28, face.sprite.height)
                assertEquals(63, face.y + face.sprite.height / 2)
                val icon = arts.single { it.x == hit.x + 8 && it.y == 53 }
                assertEquals(20, icon.sprite.width)
                assertEquals(20, icon.sprite.height)
                val image = MenuPack.image(icon.sprite)
                val ink =
                    (0 until image.width).flatMap { x ->
                        (0 until image.height)
                            .filter { y -> image.getRGB(x, y) ushr 24 >= 26 }
                            .map { y -> x to y }
                    }
                assertTrue(ink.maxOf { it.first } - ink.minOf { it.first } + 1 <= 18)
                assertTrue(ink.maxOf { it.second } - ink.minOf { it.second } + 1 <= 18)
            }
            assertEquals(233, hits.last().x + 4 + 28 - (hits.first().x + 4))
            assertTrue(
                kotlin.math.abs((hits.first().x + hits.last().x + 36) / 2.0 - c.width / 2.0) <= .5
            )
            ClientSim.assertWellFormed(c)
            ClientSim.assertHitsExact(c)
        }
    }

    @Test
    fun `entire published font and sprite contracts survive navigation append`() {
        val fixture =
            JsonParser.parseString(
                    javaClass
                        .getResourceAsStream(
                            "/gg/grounds/player/settings/nav28-published-contract.json"
                        )!!
                        .reader()
                        .readText()
                )
                .asJsonObject
        val files = MenuPack.files()
        for ((path, expected) in fixture.getAsJsonObject("fonts").entrySet()) {
            assertTrue(path in files, "Published font disappeared: $path")
            if (!path.endsWith("/art.json"))
                assertEquals(expected.asString, hash(files.getValue(path)), path)
        }
        val providers =
            JsonParser.parseString(
                    files.getValue("assets/grounds/font/menu/art.json").toString(Charsets.UTF_8)
                )
                .asJsonObject
                .getAsJsonArray("providers")
        val prefix = com.google.gson.JsonArray()
        for (i in 0 until fixture["artProviderPrefixCount"].asInt) prefix.add(providers[i])
        assertEquals(
            fixture["artProviderPrefixSha256"].asString,
            hash(prefix.toString().toByteArray()),
        )
        for ((name, expected) in fixture.getAsJsonObject("sprites").entrySet()) {
            val sprite = MenuArt.sprites.single { it.name == name }
            val image = MenuPack.image(sprite)
            val bytes =
                ByteBuffer.allocate(8 + image.width * image.height * 4)
                    .putInt(image.width)
                    .putInt(image.height)
            for (y in 0 until image.height) for (x in 0 until image.width) bytes.putInt(
                image.getRGB(x, y)
            )
            assertEquals(expected.asString, hash(bytes.array()), name)
        }
    }
}

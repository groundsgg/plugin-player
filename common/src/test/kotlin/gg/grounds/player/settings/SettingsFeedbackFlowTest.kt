package gg.grounds.player.settings

import java.nio.file.Path
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.test.*
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class SettingsFeedbackFlowTest {
    @TempDir lateinit var temporary: Path
    private val plain = PlainTextComponentSerializer.plainText()
    private val y
        get() = SettingsRenderer.metrics.contentTop + 18

    private fun SettingsFlowFixture.feedback() =
        plain.serialize(checkNotNull(current.messages.poll(5, TimeUnit.SECONDS)))

    @Test
    fun `non language failure uses confirmed stored German and preserves prefix recipient capability`() {
        SettingsFlowFixture(temporary).use { f ->
            f.language = "de"
            f.platformLanguage = SettingsLanguage("de", Locale.GERMAN, Locale.ENGLISH)
            f.chatFontReady = true
            f.writeStatus = { _, _ -> 503 }
            f.click(f.open(SettingsMenu.Tab.SOCIAL), 330, y)
            val failed = f.dialog()
            assertTrue("Wert prüfen" in plain.serialize(failed.body))
            val chat = f.feedback()
            assertTrue("Deine Änderung" in chat, chat)
            assertTrue("Settings" in chat, chat)
            assertSame(
                f.current,
                f.readinessRecipients.poll(5, TimeUnit.SECONDS),
                "System renderer must see the real recipient",
            )
            assertEquals(
                2,
                f.requests.count { it.startsWith("GET") },
                "No extra language REST read",
            )
        }
    }

    @Test
    fun `automatic confirmed language uses client English failure feedback`() {
        SettingsFlowFixture(temporary).use { f ->
            f.language = null
            f.platformLanguage = SettingsLanguage(null, Locale.ENGLISH, Locale.ENGLISH)
            f.writeStatus = { _, _ -> 503 }
            f.click(f.open(SettingsMenu.Tab.SOCIAL), 330, y)
            f.dialog()
            assertTrue("Your change" in f.feedback())
            assertEquals(2, f.requests.count { it.startsWith("GET") })
        }
    }

    @Test
    fun `successful automatic selection changes confirmed feedback back to client English without language reads`() {
        SettingsFlowFixture(temporary).use { f ->
            f.language = "de"
            f.platformLanguage = SettingsLanguage("de", Locale.GERMAN, Locale.ENGLISH)
            val popup = f.click(f.open(), 320, y)
            f.click(popup, 120, 108)
            val saved = f.dialog()
            assertNull(f.language)
            val social = f.click(saved, "Social")
            f.writeStatus = { _, _ -> 503 }
            f.click(social, 330, y)
            f.dialog()
            assertTrue("Your change" in f.feedback())
            assertEquals(2, f.requests.count { it.startsWith("GET") })
            f.platformLanguage = SettingsLanguage(null, Locale.FRENCH, Locale.FRENCH)
            val reopened = f.open()
            assertNull(
                f.language,
                "Client default must remain automatic after a client language change",
            )
            assertTrue("Langue" in plain.serialize(reopened.body))
        }
    }

    @Test
    fun `uncertain language selection cannot redefine confirmed German error language`() {
        SettingsFlowFixture(temporary).use { f ->
            f.language = "de"
            f.platformLanguage = SettingsLanguage("de", Locale.GERMAN, Locale.ENGLISH)
            f.writeStatus = { _, _ -> 503 }
            val popup = f.click(f.open(), 320, y)
            f.click(popup, 120, 189)
            f.dialog()
            assertTrue("Deine Änderung" in f.feedback())
            assertEquals(2, f.requests.count { it.startsWith("GET") })
        }
    }

    @Test
    fun `open failure uses known German before snapshots are available`() {
        SettingsFlowFixture(temporary).use { f ->
            f.platformLanguage = SettingsLanguage("de", Locale.GERMAN, Locale.ENGLISH)
            f.readStatus = 503
            f.menu.open(f.current)
            assertTrue("Deine Einstellungen" in f.feedback())
            assertEquals(2, f.requests.count { it.startsWith("GET") })
        }
    }

    @Test
    fun `busy feedback uses confirmed German while accepted FIFO writes remain held`() {
        SettingsFlowFixture(temporary).use { f ->
            f.language = "de"
            f.platformLanguage = SettingsLanguage("de", Locale.GERMAN, Locale.ENGLISH)
            f.hold = true
            var view = f.open(SettingsMenu.Tab.SOCIAL)
            repeat(9) { view = f.click(view, 330, y) }
            assertTrue("Deine Änderung kann" in f.feedback())
            assertEquals(1, f.writes.size)
        }
    }

    @Test
    fun `superseded failure does not advertise an unavailable check before newer success`() {
        SettingsFlowFixture(temporary).use { f ->
            f.hold = true
            f.writeStatus = { _, body -> if ("false" in body) 503 else 200 }
            val pending = f.click(f.open(SettingsMenu.Tab.SOCIAL), 330, y)
            f.entered.get(5, TimeUnit.SECONDS)
            f.click(pending, 330, y)
            f.release.complete(Unit)
            f.dialog()
            val saved = f.dialog()
            assertTrue("Saved" in plain.serialize(saved.body))
            assertTrue(
                f.current.messages.isEmpty(),
                "Superseded failure must not send Check value chat",
            )
        }
    }

    @Test
    fun `latest failure after native close advises reopening instead of unavailable check`() {
        SettingsFlowFixture(temporary).use { f ->
            f.hold = true
            f.writeStatus = { _, _ -> 503 }
            val pending = f.click(f.open(SettingsMenu.Tab.SOCIAL), 330, y)
            f.entered.get(5, TimeUnit.SECONDS)
            f.menu.onClick(f.current, pending.close)
            assertEquals(f.current, f.closed.poll(5, TimeUnit.SECONDS))
            f.release.complete(Unit)
            val chat = f.feedback()
            assertTrue("Reopen" in chat, chat)
            assertFalse("Check value" in chat, chat)
            assertTrue(f.shown.isEmpty(), "Accepted failure must not reopen a closed dialog")
        }
    }
}

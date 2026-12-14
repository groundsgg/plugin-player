package gg.grounds.player.settings

import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.test.*
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class SettingsSaveFeedbackTest {
    @TempDir lateinit var temporary: Path
    private val plain = PlainTextComponentSerializer.plainText()

    private fun text(dialog: SettingsDialog) =
        plain
            .serialize(dialog.body)
            .filterNot { it.code in 0xE000..0xF8FF }
            .replace(Regex("\\s+"), " ")

    @Test
    fun `pending then confirmed status occupies existing hint without changing height`() {
        SettingsFlowFixture(temporary).use { f ->
            f.hold = true
            val main = f.open(SettingsMenu.Tab.SOCIAL)
            val pending = f.click(main, 330, 126)
            f.entered.get(5, TimeUnit.SECONDS)
            assertTrue(text(pending).contains("Saving"))
            assertFalse(text(pending).contains("Saved"))
            assertEquals(ClientSim.lines(main.body).size, ClientSim.lines(pending.body).size)
            f.release.complete(Unit)
            assertTrue(text(f.dialog()).contains("Saved"))
            assertEquals(3, f.requests.size)
        }
    }

    @Test
    fun `committed write with lost response remains unconfirmed and check reads saved value`() {
        SettingsFlowFixture(temporary).use { f ->
            f.loseResponse = true
            val main = f.open()
            val popup = f.click(main, 320, 126)
            f.click(popup, 120, 162)
            val uncertain = f.dialog()
            assertTrue(text(uncertain).contains("Wert prüfen"))
            assertTrue(text(uncertain).contains("Deutsch"))
            assertFalse(text(uncertain).contains("Gespeichert"))
            val checking = f.click(uncertain, 70, 120)
            assertTrue(text(checking).contains("Wird geprüft"))
            val checked = f.dialog()
            assertTrue(text(checked).contains("Deutsch"))
            assertFalse(text(checked).contains("Gespeichert"), "Read is not a write confirmation")
            assertEquals(1, f.writes.size)
            assertEquals(4, f.requests.size, "Two opening snapshots, one PUT and one check GET")
        }
    }

    @Test
    fun `timeout retains attempted region and checking an older stored value never says saved`() {
        SettingsFlowFixture(temporary).use { f ->
            // Gate before storage changes, so the timed-out request may still commit later.
            f.hold = true
            val pending = f.pick(f.open(SettingsMenu.Tab.REGION), 48.0, 10.0)
            f.entered.get(5, TimeUnit.SECONDS)
            assertTrue(text(pending).contains("Saving"))
            val uncertain = f.dialog()
            assertTrue(text(uncertain).contains("Europe"))
            assertTrue(text(uncertain).contains("Check value"))
            assertFalse(text(uncertain).contains("Saved"))
            val checking = f.click(uncertain, 80, SettingsRenderer.REGION_CARD_TOP + 18)
            assertTrue(text(checking).contains("Checking"))
            val checked = f.dialog()
            assertTrue(text(checked).contains("Automatic"))
            assertFalse(text(checked).contains("Saved"))
            assertEquals(4, f.requests.size)
            assertEquals(1, f.writes.size)
            f.release.complete(Unit)
        }
    }

    @Test
    fun `older authoritative check cannot cover newer pending region or redraw after close`() {
        SettingsFlowFixture(temporary).use { f ->
            val readEntered = java.util.concurrent.CompletableFuture<Unit>()
            val readRelease = java.util.concurrent.CompletableFuture<Unit>()
            val writeEntered = java.util.concurrent.CompletableFuture<Unit>()
            val writeRelease = java.util.concurrent.CompletableFuture<Unit>()
            f.loseResponse = true
            try {
                f.pick(f.open(SettingsMenu.Tab.REGION), 48.0, 10.0)
                val uncertain = f.dialog()
                f.loseResponse = false
                f.beforeRead = {
                    readEntered.complete(Unit)
                    readRelease.get(5, TimeUnit.SECONDS)
                }
                val checking = f.click(uncertain, 80, SettingsRenderer.REGION_CARD_TOP + 18)
                readEntered.get(5, TimeUnit.SECONDS)
                f.beforeWrite = { _, _ ->
                    writeEntered.complete(Unit)
                    writeRelease.get(5, TimeUnit.SECONDS)
                }
                val newer = f.pick(checking, 40.0, -100.0)
                assertTrue(text(newer).contains("North America"))
                assertTrue(text(newer).contains("Saving"))
                readRelease.complete(Unit)
                writeEntered.get(5, TimeUnit.SECONDS)
                assertTrue(f.shown.isEmpty(), "Older check cannot render over newer pending choice")
                f.menu.onClick(f.current, newer.close)
                writeRelease.complete(Unit)
                f.beforeRead = {}
                val reopened = f.open(SettingsMenu.Tab.REGION)
                assertTrue(text(reopened).contains("North America"))
                assertTrue(f.shown.isEmpty())
                assertEquals(7, f.requests.size)
                assertEquals(2, f.writes.size)
            } finally {
                readRelease.complete(Unit)
                writeRelease.complete(Unit)
            }
        }
    }

    @Test
    fun `all actual UTF8 bundles define every key and language names without redundant option hovers`() {
        val loader = SettingsMenu::class.java.classLoader
        for (suffix in listOf("", "_de", "_fr", "_es")) {
            val bundle =
                checkNotNull(
                        loader.getResourceAsStream(
                            "gg/grounds/player/settings/messages$suffix.properties"
                        )
                    )
                    .reader(Charsets.UTF_8)
                    .use { java.util.PropertyResourceBundle(it) }
            for (key in SettingsMessage.entries) assertTrue(
                bundle.containsKey(key.id),
                "$suffix: ${key.id}",
            )
            val translations = SettingsMenu.messages { false }
            val locale =
                java.util.Locale.forLanguageTag(if (suffix.isEmpty()) "en" else suffix.drop(1))
            val text = SettingsMenu.textFor(translations, locale)
            assertFalse(text(SettingsMessage.SETTINGS_SAVING).contains("Ã"))
            val main =
                SettingsRenderer.render(
                    SettingsMenu.State(0, null, true, true),
                    SettingsUiState(SettingsMenu.Tab.GENERAL),
                    SettingsRenderer.metrics,
                    text,
                )
            val closeLabel =
                when (suffix) {
                    "_de" -> "Schließen"
                    "_fr" -> "Fermer"
                    "_es" -> "Cerrar"
                    else -> "Close"
                }
            assertTrue(
                ClientSim.lines(main.render()).flatten().any {
                    it.hover?.let(plain::serialize) == closeLabel
                }
            )
            val canvas =
                SettingsRenderer.render(
                    SettingsMenu.State(0, null, true, true),
                    SettingsUiState(SettingsMenu.Tab.GENERAL, modal = SettingsModal.Language),
                    SettingsRenderer.metrics,
                    text,
                )
            assertTrue(
                ClientSim.lines(canvas.render()).flatten().any {
                    it.hover?.let(plain::serialize) == closeLabel
                }
            )
            val p = SettingsRenderer.LANGUAGE_POPUP
            for ((index, language) in SettingsMenu.LANGUAGES.withIndex()) {
                if (language.code != null)
                    assertTrue(language.name in plain.serialize(canvas.render()))
                assertNull(ClientSim.hoverAt(canvas, p.x + 30, p.y + 63 + index * 27 + 9))
            }
        }
    }

    @Test
    fun `authoritative locale check stabilizes shortcut while newer platform locale and reconnect take precedence`() {
        SettingsFlowFixture(temporary).use { f ->
            val english = java.util.Locale.ENGLISH
            f.platformLanguage = SettingsLanguage("en", english)
            f.loseResponse = true
            f.click(f.click(f.open(), 320, 126), 120, 162)
            val uncertain = f.dialog()
            f.click(uncertain, 80, 120)
            f.dialog()
            assertTrue(f.notifications.isEmpty(), "Read must not send a write notification")
            val before = f.requests.size
            f.menu.openShortcut(f.current)
            val immediate = f.dialog()
            assertTrue(text(immediate).contains("Deine Einstellungen"))
            assertTrue(text(immediate).contains("Deutsch"))
            f.dialog()
            assertEquals(before + 2, f.requests.size)
            f.platformLanguage = SettingsLanguage("fr", java.util.Locale.FRENCH)
            f.menu.openShortcut(f.current)
            assertTrue(text(f.dialog()).contains("français"))
            f.dialog()
            val previous = f.current
            f.menu.forget(previous)
            f.current = SettingsFlowFixture.Player(previous.id)
            f.platformLanguage = SettingsLanguage("en", english)
            f.menu.openShortcut(f.current)
            assertTrue(
                text(f.dialog()).contains("English"),
                "Old session hint must not reach replacement",
            )
            f.dialog()
        }
    }

    @Test
    fun `every status stays compact and preserves original hint in four recipient locales`() {
        val translations = SettingsMenu.messages { false }
        for (locale in listOf("en", "de", "fr", "es")) for (status in
            SettingsMenu.SaveStatus.entries) {
            val text = SettingsMenu.textFor(translations, java.util.Locale.forLanguageTag(locale))
            val state = SettingsMenu.State(0, null, true, true, tab = SettingsMenu.Tab.SOCIAL)
            val setting = state.flags.getValue(PlayerSettingsClient.Flag.FRIEND_REQUESTS)
            setting.status = status
            setting.latest = SettingsMenu.Change(true)
            val canvas =
                SettingsRenderer.render(
                    state,
                    SettingsUiState(SettingsMenu.Tab.SOCIAL),
                    SettingsRenderer.metrics,
                    text,
                )
            assertEquals(54, SettingsRenderer.metrics.cardHeight)
            ClientSim.assertWellFormed(canvas)
            ClientSim.assertNoCoveredText(canvas)
            ClientSim.assertHitsExact(canvas)
            val hovers =
                ClientSim.lines(canvas.render()).flatten().mapNotNull {
                    it.hover?.let(plain::serialize)
                }
            assertTrue(hovers.any { text(SettingsMessage.SETTINGS_FRIEND_REQUESTS_HINT) in it })
            if (status == SettingsMenu.SaveStatus.UNCONFIRMED)
                assertTrue(
                    hovers.any {
                        text(SettingsMessage.SETTINGS_UNCONFIRMED) in it &&
                            text(SettingsMessage.SETTINGS_CHECK_VALUE) in it
                    }
                )
            if (status == SettingsMenu.SaveStatus.SAVING)
                assertTrue(
                    hovers.any { text(SettingsMessage.SETTINGS_SAVING) in it },
                    "Preserve natural ellipsis in hover",
                )
        }
    }

    @Test
    fun `check finishing after close and reconnect neither redraws nor seeds replacement opening`() {
        SettingsFlowFixture(temporary).use { f ->
            val readEntered = java.util.concurrent.CompletableFuture<Unit>()
            val readRelease = java.util.concurrent.CompletableFuture<Unit>()
            f.loseResponse = true
            try {
                f.pick(f.open(SettingsMenu.Tab.REGION), 48.0, 10.0)
                val uncertain = f.dialog()
                f.beforeRead = {
                    readEntered.complete(Unit)
                    readRelease.get(5, TimeUnit.SECONDS)
                }
                val checking = f.click(uncertain, 80, SettingsRenderer.REGION_CARD_TOP + 18)
                readEntered.get(5, TimeUnit.SECONDS)
                val stale = f.token(checking, "General")
                f.menu.onClick(f.current, checking.close)
                val previous = f.current
                f.menu.forget(previous)
                f.current = SettingsFlowFixture.Player(previous.id)
                f.menu.open(f.current, SettingsMenu.Tab.REGION)
                readRelease.complete(Unit)
                val replacement = f.dialog()
                assertTrue(text(replacement).contains("Europe"))
                assertFalse(text(replacement).contains("Checking"))
                f.menu.onClick(f.current, stale)
                f.menu.onClick(previous, stale)
                assertTrue(f.shown.isEmpty())
                assertTrue(f.notifications.isEmpty())
                assertEquals(6, f.requests.size)
                assertEquals(1, f.writes.size)
            } finally {
                readRelease.complete(Unit)
            }
        }
    }
}

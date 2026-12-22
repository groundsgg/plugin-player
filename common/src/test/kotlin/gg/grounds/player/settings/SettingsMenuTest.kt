package gg.grounds.player.settings

import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpServer
import gg.grounds.i18n.Translations
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import net.kyori.adventure.audience.Audience
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class SettingsMenuTest {

    @TempDir lateinit var temporary: Path

    private val messages =
        Translations.forBundle(
            "gg.grounds.player.settings.messages",
            SettingsMenu::class.java.classLoader,
        )

    /** The menu's text in each language the lobby ships. */
    private val texts =
        listOf("en", "de", "fr", "es").associateWith {
            SettingsMenu.textFor(messages, Locale.forLanguageTag(it))
        }
    private val english = texts.getValue("en")

    // General: every menu language × every chosen language (the longest decides whether a row
    // fits). Every other tab: every menu language × both toggle states. The region tab's own
    // states are RegionTabTest's.
    private val variants =
        texts.values.flatMap { text ->
            SettingsMenu.LANGUAGES.indices.map { language ->
                SettingsMenu.layout(SettingsMenu.State(language, null, true, true), text)
            } +
                SettingsMenu.Tab.entries
                    .filter { it != SettingsMenu.Tab.GENERAL }
                    .flatMap { tab ->
                        listOf(true, false).flatMap { on ->
                            VOICE_STATES.map { status ->
                                val state =
                                    SettingsMenu.State(
                                            0,
                                            null,
                                            on,
                                            !on,
                                            tab = tab,
                                            globalChat = !on,
                                            voice = VoicePreferences(on, !on),
                                            voiceStatus = status,
                                        )
                                        .apply { previews.replaceAll { _, _ -> on } }
                                SettingsMenu.layout(state, text)
                            }
                        }
                    }
        }

    @Test
    fun `every tab label fits its button, in every language`() {
        for ((language, text) in texts) {
            for (tab in SettingsMenu.Tab.entries) {
                val width = MenuFonts.textWidth(text(tab.label))
                assertTrue(width <= 80, "$language: '${text(tab.label)}' is $width px wide")
            }
        }
    }

    @Test
    fun `every tab is reachable from the navigation and previews stay read only`() {
        val state = SettingsMenu.State(0, null, true, true)
        for (tab in SettingsMenu.Tab.entries) {
            state.tab = tab
            val hits = SettingsMenu.layout(state, english).elements.filterIsInstance<Element.Hit>()
            // the rail offers every tab, whichever is open
            for (other in SettingsMenu.Tab.entries) {
                assertTrue(hits.any { it.action == other.key }, "$tab: no way to ${other.name}")
            }
            for (preview in SettingsMenu.Preview.entries) {
                assertEquals(false, hits.any { it.action == preview.key }, "$tab: ${preview.name}")
            }
        }
    }

    @Test
    fun `the chat tab's global chat row is a stored setting, not a preview`() {
        val state = SettingsMenu.State(0, null, true, true).apply { tab = SettingsMenu.Tab.CHAT }
        val canvas = SettingsMenu.layout(state, english)
        val hits = canvas.elements.filterIsInstance<Element.Hit>()
        assertTrue(hits.any { it.action?.value() == "menu/settings/global-chat" })
        val labels = canvas.elements.filterIsInstance<Element.Label>().map { it.text }
        assertTrue(english(SettingsMessage.SETTINGS_GLOBAL_CHAT) in labels)
        // its row is first, the previews below
        assertEquals(1, SettingsMenu.Tab.CHAT.previews.size)
        assertTrue(hits.any { it.action?.value() == "menu/settings/mention-sounds" })
    }

    /** A row's label and its value share one strip; in no language may they run into each other. */
    @Test
    fun `labels and values never overlap, in any language`() {
        for (canvas in variants) {
            val labels = canvas.elements.filterIsInstance<Element.Label>()
            for (row in labels.groupBy { it.y }.values.filter { it.size > 1 }) {
                for ((left, right) in row.sortedBy { it.x }.zipWithNext()) {
                    assertTrue(
                        left.x + left.width <= right.x,
                        "'${left.text}' runs into '${right.text}'",
                    )
                }
            }
        }
    }

    @Test
    fun `each language reads its own bundle, not the English fallback`() {
        val title = SettingsMessage.SETTINGS_TITLE
        assertEquals("Your settings", english(title))
        assertEquals("Deine Einstellungen", texts.getValue("de")(title))
        assertEquals("Tes réglages", texts.getValue("fr")(title))
        assertEquals("Tus ajustes", texts.getValue("es")(title))
    }

    @Test
    fun `every menu text exists in every language`() {
        for ((language, text) in texts) {
            for (key in SettingsMessage.entries.filter { it.id.startsWith("settings.") }) {
                assertFalse(text(key).isBlank(), "$language: ${key.id} is empty")
            }
        }
    }

    @Test
    fun `lines are well formed for every state`() = variants.forEach(ClientSim::assertWellFormed)

    @Test fun `every hit is exact`() = variants.forEach(ClientSim::assertHitsExact)

    @Test fun `no label is painted over`() = variants.forEach(ClientSim::assertNoCoveredText)

    @Test
    fun `a stored language maps to its entry, by language only`() {
        val index = { tag: String? -> SettingsMenu.LANGUAGES[SettingsMenu.languageIndex(tag)].name }
        assertEquals("Client default", index(null))
        assertEquals("Deutsch", index("de"))
        assertEquals("Deutsch", index("de-DE"))
        assertEquals("español", index("es"))
        assertEquals("Client default", index("ja"))
    }

    @Test
    fun `a token resolves once, and only for its player`() {
        val tokens = ClickTokens()
        val player = UUID.randomUUID()
        val action = net.kyori.adventure.key.Key.key("grounds", "menu/settings/friend-requests")
        val token = tokens.revision(player)(action)
        assertEquals(null, tokens.consume(UUID.randomUUID(), token))
        assertEquals(action, tokens.consume(player, token))
        assertEquals(null, tokens.consume(player, token))
    }

    @Test
    fun `the chat and voice tab stores party voice and voice hints, then shows the voice`() {
        val state = SettingsMenu.State(0, null, true, true).apply { tab = SettingsMenu.Tab.CHAT }
        val canvas = SettingsMenu.layout(state, english)
        val actions =
            canvas.elements.filterIsInstance<Element.Hit>().mapNotNull { it.action?.value() }
        assertTrue("menu/settings/party-voice" in actions)
        assertTrue("menu/settings/voice-hints" in actions)
        val labels = canvas.elements.filterIsInstance<Element.Label>().map { it.text }
        assertTrue(english(SettingsMessage.SETTINGS_VOICE) in labels)
        assertEquals("Chat & Voice", english(SettingsMenu.Tab.CHAT.label))
    }

    @Test
    fun `the voice row says where the voice is, or why there is none`() {
        assertEquals("You cannot use voice on this server", SettingsMenu.voiceName(null, english))
        assertEquals(
            "You have no voice mod connected",
            SettingsMenu.voiceName(VoiceStatus(false, null), english),
        )
        assertEquals("Nearby", SettingsMenu.voiceName(VoiceStatus(true, null), english))
        assertEquals("Team Red", SettingsMenu.voiceName(VoiceStatus(true, "Team Red"), english))
    }

    @Test
    fun `a region shows by name, an unknown one as its code`() {
        assertEquals("Nearest", SettingsMenu.regionName(null, english))
        assertEquals("Europe", SettingsMenu.regionName("eu", english))
        assertEquals("XX", SettingsMenu.regionName("xx", english))
    }

    @Test
    fun `hub back is scoped to the viewer and revision and absent for direct opens`() {
        val player = TestPlayer()
        var returns = 0
        withMenu { menu, platform, _ ->
            menu.openFromHub(player) { returns++ }
            val opening = assertNotNull(platform.shown.takeNext().second.back).second
            val key = assertNotNull(platform.shown.takeNext().second.back).second
            menu.onClick(player, opening)
            menu.onClick(TestPlayer(), key)
            assertEquals(0, returns)
            menu.onClick(player, key)
            menu.onClick(player, key)
            assertEquals(1, returns)
            menu.open(player)
            assertTrue(platform.shown.takeNext().second.back == null)
            menu.onClick(player, key)
            assertEquals(1, returns)
        }
    }

    @Test
    fun `shortcut shows the real loading dialog before held snapshots and updates the same geometry`() {
        val player = TestPlayer()
        val release = CompletableFuture<Unit>()
        val requests = LinkedBlockingQueue<String>()
        withMenu { menu, platform, backend ->
            backend.beforeResponse = { path ->
                requests.add(path)
                release.get(5, TimeUnit.SECONDS)
            }
            try {
                menu.openShortcut(player)
                val opening = platform.openings.takeNext().second
                assertTrue("Loading your settings" in plain.serialize(opening.body))
                assertFalse(
                    english(SettingsMessage.SETTINGS_CLIENT_DEFAULT) in
                        plain.serialize(opening.body)
                )
                assertFalse("On - click" in plain.serialize(opening.body))
                val openingActions =
                    bodyNodes(opening.body)
                        .mapNotNull {
                            (it.clickEvent()?.payload() as? ClickEvent.Payload.Custom)?.key()
                        }
                        .toSet()
                assertEquals(1, openingActions.size, "Only current opening header X is active")
                assertEquals(ClientSim.clickAt(opening.body, 360, 18), openingActions.single())
                assertTrue(
                    ClientSim.clickAt(opening.body, 320, 126) == null,
                    "Language and settings remain disabled while opening",
                )
                menu.openShortcut(player)
                assertTrue(
                    platform.openings.isEmpty(),
                    "A duplicate must not redraw the loading dialog",
                )
                repeat(2) { requests.takeNext() }
                assertTrue(requests.isEmpty())
                assertTrue(platform.shown.isEmpty())
                release.complete(Unit)
                val ready = platform.shown.takeNext().second
                assertEquals(opening.width, ready.width)
                assertEquals(plain.serialize(opening.title), plain.serialize(ready.title))
                assertEquals(opening.close, ready.close)
                assertEquals(
                    opening.body.children().count { it == Component.newline() },
                    ready.body.children().count { it == Component.newline() },
                )
            } finally {
                release.complete(Unit)
            }
        }
    }

    @Test
    fun `current opening header X closes held snapshots before ready state and never reopens`() {
        val player = TestPlayer()
        val release = CompletableFuture<Unit>()
        val reads = LinkedBlockingQueue<String>()
        withMenu { menu, platform, backend ->
            backend.beforeResponse = { path ->
                reads.add(path)
                release.get(5, TimeUnit.SECONDS)
            }
            try {
                menu.openShortcut(player)
                val opening = platform.openings.takeNext().second
                repeat(2) { reads.takeNext() }
                val close =
                    assertNotNull(
                        ClientSim.clickAt(opening.body, 360, 18),
                        "Current opening X must be active",
                    )
                assertFalse(close == opening.close, "Opening X must be revision-bound")
                menu.onClick(player, close)
                assertEquals(player, platform.closed.takeNext())
                menu.open(player)
                release.complete(Unit)
                platform.shown.takeNext()
                menu.onClick(player, close)
                assertTrue(platform.closed.isEmpty(), "Stale opening X cannot close the ready view")
                assertTrue(platform.shown.isEmpty(), "Closed snapshot completion must not reopen")
                assertEquals(
                    2,
                    reads.size,
                    "Only explicit reopening starts another pair of snapshots",
                )
            } finally {
                release.complete(Unit)
            }
        }
    }

    @Test
    fun `loaded language makes the first General view complete before snapshots arrive`() {
        val player = TestPlayer()
        val release = CompletableFuture<Unit>()
        withMenu { menu, platform, backend ->
            platform.loadedLanguage = SettingsLanguage("de", Locale.GERMAN)
            backend.localeFor = { "de" }
            backend.beforeResponse = { release.get(5, TimeUnit.SECONDS) }
            try {
                menu.openShortcut(player)
                val opening = platform.openings.takeNext().second
                assertEquals("Deine Einstellungen", plain.serialize(opening.title))
                assertEquals("Fertig", plain.serialize(opening.done))
                assertTrue("Sprache" in plain.serialize(opening.body))
                assertTrue("Deutsch" in plain.serialize(opening.body))
                assertFalse("geladen" in plain.serialize(opening.body))
                val openingActions =
                    bodyNodes(opening.body)
                        .mapNotNull {
                            (it.clickEvent()?.payload() as? ClickEvent.Payload.Custom)?.key()
                        }
                        .toSet()
                assertEquals(1, openingActions.size, "Only current opening header X is active")
                assertEquals(ClientSim.clickAt(opening.body, 360, 18), openingActions.single())
                assertTrue(
                    ClientSim.clickAt(opening.body, 320, 126) == null,
                    "Language and settings remain disabled while opening",
                )
                release.complete(Unit)
                val ready = platform.shown.takeNext().second
                assertEquals(plain.serialize(opening.title), plain.serialize(ready.title))
                assertEquals(plain.serialize(opening.done), plain.serialize(ready.done))
                assertEquals(visibleText(opening), visibleText(ready))
            } finally {
                release.complete(Unit)
            }
        }
    }

    @Test
    fun `client language fallback is used by both opening and ready dialogs`() {
        val player = TestPlayer()
        withMenu { menu, platform, backend ->
            platform.loadedLanguage = SettingsLanguage(null, Locale.GERMAN)
            backend.localeFor = { null }
            menu.openShortcut(player)
            val opening = platform.openings.takeNext().second
            val ready = platform.shown.takeNext().second
            assertEquals("Deine Einstellungen", plain.serialize(opening.title))
            assertEquals(plain.serialize(opening.title), plain.serialize(ready.title))
            assertEquals(visibleText(opening), visibleText(ready))
        }
    }

    @Test
    fun `fresh automatic language uses the client instead of an old stored override`() {
        val player = TestPlayer()
        withMenu { menu, platform, backend ->
            platform.loadedLanguage = SettingsLanguage("de", Locale.GERMAN, Locale.ENGLISH)
            backend.localeFor = { null }
            menu.openShortcut(player)
            assertEquals(
                "Deine Einstellungen",
                plain.serialize(platform.openings.takeNext().second.title),
            )
            val ready = platform.shown.takeNext().second
            assertEquals("Your settings", plain.serialize(ready.title))
            assertTrue(english(SettingsMessage.SETTINGS_CLIENT_DEFAULT) in visibleText(ready))
        }
    }

    @Test
    fun `known language opening has identical visible elements to the ready General view`() {
        for (text in texts.values) {
            for (language in SettingsMenu.LANGUAGES.indices) {
                val opening = SettingsMenu.openingLayout(SettingsMenu.Tab.GENERAL, text, language)
                val ready =
                    SettingsMenu.layout(SettingsMenu.State(language, null, true, true), text)
                assertEquals(
                    ready.elements.filterNot { it is Element.Hit },
                    opening.elements.filterNot { it is Element.Hit },
                )
                ClientSim.assertWellFormed(opening)
                ClientSim.assertNoCoveredText(opening)
            }
        }
    }

    @Test
    fun `opening navigation labels have the same appearance as ready navigation`() {
        for (text in texts.values) {
            val opening = SettingsMenu.openingLayout(SettingsMenu.Tab.GENERAL, text)
            val ready = SettingsMenu.layout(SettingsMenu.State(0, null, true, true), text)
            assertEquals(
                ready.elements.filterIsInstance<Element.Label>().filter {
                    it.y + MenuFonts.inkBounds(it.text, it.bold).y == 66
                },
                opening.elements.filterIsInstance<Element.Label>().filter {
                    it.y + MenuFonts.inkBounds(it.text, it.bold).y == 66
                },
            )
        }
    }

    @Test
    fun `loading layout is localized bounded and has no enabled navigation or saved values`() {
        for ((language, text) in texts) {
            for (tab in SettingsMenu.Tab.entries) {
                val canvas = SettingsMenu.openingLayout(tab, text)
                val ready =
                    SettingsMenu.layout(SettingsMenu.State(0, null, true, true, tab = tab), text)
                assertEquals(ready.width, canvas.width)
                assertEquals(ready.lineCount, canvas.lineCount)
                assertEquals(
                    listOf(SettingsRenderer.CLOSE_MENU),
                    canvas.elements.filterIsInstance<Element.Hit>().map { it.action },
                    "Only opening close remains active",
                )
                assertTrue(
                    canvas.elements.filterIsInstance<Element.Label>().all {
                        it.x + it.width <= canvas.width
                    },
                    language,
                )
                assertTrue(
                    canvas.elements.filterIsInstance<Element.Label>().any {
                        it.text == text(SettingsMessage.SETTINGS_LOADING)
                    }
                )
                ClientSim.assertWellFormed(canvas)
                ClientSim.assertNoCoveredText(canvas)
            }
        }
        assertEquals(4, texts.values.map { it(SettingsMessage.SETTINGS_LOADING) }.toSet().size)
    }

    @Test
    fun `a shortcut upgrades an outstanding command read without another snapshot pair`() {
        val player = TestPlayer()
        val release = CompletableFuture<Unit>()
        val requests = LinkedBlockingQueue<String>()
        withMenu { menu, platform, backend ->
            backend.beforeResponse = { path ->
                requests.add(path)
                release.get(5, TimeUnit.SECONDS)
            }
            try {
                menu.open(player)
                repeat(2) { requests.takeNext() }
                assertTrue(platform.openings.isEmpty())
                menu.openShortcut(player)
                platform.openings.takeNext()
                release.complete(Unit)
                assertEquals(player, platform.shown.takeNext().first)
                assertTrue(requests.isEmpty())
            } finally {
                release.complete(Unit)
            }
        }
    }

    @Test
    fun `closing during loading presentation discards the registered read before HTTP starts`() {
        val player = TestPlayer()
        val requests = LinkedBlockingQueue<String>()
        withMenu { menu, platform, backend ->
            backend.beforeResponse = { requests.add(it) }
            platform.onOpening = { _, dialog -> menu.onClick(player, dialog.close) }
            menu.openShortcut(player)
            assertEquals(player, platform.closed.takeNext())
            // A second player completing proves the workers were free, rather than a timed sleep.
            val other = TestPlayer()
            menu.open(other)
            assertEquals(other, platform.shown.takeNext().first)
            assertEquals(2, requests.size)
            assertTrue(requests.none { player.id.toString() in it })
        }
    }

    @Test
    fun `Escape closes a held loading dialog without a late reopen and a new shortcut can reopen`() {
        val player = TestPlayer()
        val entered = CompletableFuture<Unit>()
        val release = CompletableFuture<Unit>()
        withMenu { menu, platform, backend ->
            backend.beforeLocaleResponse = {
                if (entered.complete(Unit)) release.get(5, TimeUnit.SECONDS)
            }
            try {
                menu.openShortcut(player)
                val opening = platform.openings.takeNext().second
                entered.get(5, TimeUnit.SECONDS)
                menu.onClick(player, opening.close)
                assertEquals(player, platform.closed.takeNext())
                menu.openShortcut(player)
                platform.openings.takeNext()
                release.complete(Unit)
                assertEquals(player, platform.shown.takeNext().first)
                assertTrue(platform.shown.isEmpty(), "The discarded old read must not reopen")
            } finally {
                release.complete(Unit)
            }
        }
    }

    private fun bodyNodes(component: Component): Sequence<Component> = sequence {
        yield(component)
        component.children().forEach { yieldAll(bodyNodes(it)) }
    }

    @Test
    fun `the two service snapshots start before either response completes`() {
        val player = TestPlayer()
        val requests = LinkedBlockingQueue<String>()
        val release = CompletableFuture<Unit>()
        withMenu { menu, platform, backend ->
            backend.beforeResponse = { path ->
                requests.add(path)
                release.get(5, TimeUnit.SECONDS)
            }
            try {
                menu.open(player)
                val paths = List(2) { requests.takeNext() }.toSet()
                assertEquals(
                    setOf(
                        "/v1/players/${player.id}/settings",
                        "/v1/social/players/${player.id}/settings",
                    ),
                    paths,
                )
                assertTrue(platform.shown.isEmpty(), "Settings must wait for the full snapshot")
            } finally {
                release.complete(Unit)
            }
            assertEquals(player, platform.shown.takeNext().first)
            assertTrue(requests.isEmpty(), "Opening settings must issue exactly two HTTP reads")
        }
    }

    @Test
    fun `identical opens share a read while another player can open independently`() {
        val first = TestPlayer()
        val second = TestPlayer()
        val release = CompletableFuture<Unit>()
        val reads = LinkedBlockingQueue<UUID>()
        withMenu { menu, platform, backend ->
            backend.beforeLocaleResponse = { id ->
                reads.add(id)
                if (id == first.id) release.get(5, TimeUnit.SECONDS)
            }
            try {
                menu.open(first)
                assertEquals(first.id, reads.takeNext())
                menu.open(first)
                menu.open(second)
                assertEquals(second.id, reads.takeNext())
                assertEquals(second, platform.shown.takeNext().first)
            } finally {
                release.complete(Unit)
            }
            assertEquals(first, platform.shown.takeNext().first)
            menu.open(second)
            assertEquals(second.id, reads.takeNext())
            assertEquals(second, platform.shown.takeNext().first)
        }
    }

    @Test
    fun `done discards an outstanding read`() {
        val player = TestPlayer()
        val release = CompletableFuture<Unit>()
        val firstRead = CompletableFuture<Unit>()
        withMenu { menu, platform, backend ->
            val reads = AtomicInteger()
            backend.localeFor = { if (reads.incrementAndGet() == 1) "en" else "de" }
            backend.beforeLocaleResponse = {
                if (firstRead.complete(Unit)) release.get(5, TimeUnit.SECONDS)
            }
            menu.open(player)
            firstRead.get(5, TimeUnit.SECONDS)
            assertTrue(menu.onClick(player, Key.key("grounds", "menu/close")))
            menu.open(player)
            release.complete(Unit)
            val (owner, dialog) = platform.shown.takeNext()
            assertEquals(player, owner)
            assertEquals("Deine Einstellungen", plain.serialize(dialog.title))
            assertEquals(2, reads.get())
        }
    }

    @Test
    fun `a failed voice write does not leak its field into a later successful write`() {
        val player = TestPlayer()
        val other = TestPlayer()
        val release = CompletableFuture<Unit>()
        val firstPut = CompletableFuture<Unit>()
        withMenu { menu, platform, backend ->
            backend.voices[other.id] = VoicePreferences(false, true)
            backend.allowVoiceWrite = { _, _ ->
                if (firstPut.complete(Unit)) {
                    release.get(5, TimeUnit.SECONDS)
                    false
                } else true
            }
            menu.open(player, SettingsMenu.Tab.CHAT)
            val original = platform.shown.takeNext().second
            menu.onClick(player, voiceClick(original, "Party voice"))
            val optimistic = platform.shown.takeNext().second
            firstPut.get(5, TimeUnit.SECONDS)
            menu.onClick(player, voiceClick(optimistic, "Voice hints"))
            platform.shown.takeNext()
            val reopenSnapshot = CompletableFuture<VoicePreferences>()
            backend.beforeLocaleResponse = { id ->
                if (id == player.id) reopenSnapshot.complete(backend.voices.getValue(id))
            }
            menu.open(player, SettingsMenu.Tab.CHAT)
            release.complete(Unit)
            assertEquals(player.id to VoicePreferences(false, true), backend.voiceWrites.takeNext())
            assertEquals(player.id to VoicePreferences(true, false), backend.voiceWrites.takeNext())
            assertEquals(VoicePreferences(true, false), reopenSnapshot.get(5, TimeUnit.SECONDS))
            assertTrue(
                player.errors.isEmpty(),
                "A queued reopening replaces Check value with a fresh snapshot",
            )
            menu.open(other, SettingsMenu.Tab.CHAT)
            val nextOwner =
                generateSequence { platform.shown.takeNext() }.first { it.first === other }
            assertEquals("Off - click to turn on", voiceIndicator(nextOwner.second, "Party voice"))
            assertEquals("On - click to turn off", voiceIndicator(nextOwner.second, "Voice hints"))
        }
    }

    @Test
    fun `a queued callback cannot show a menu after an exact connection is replaced`() {
        val old = TestPlayer()
        val replacement = TestPlayer(old.id)
        withMenu { menu, platform, _ ->
            platform.deferOwnerActions = true
            platform.connections[old.id] = old
            menu.open(old)
            platform.ownerActions.takeNext().invoke()
            val completedRead = platform.ownerActions.takeNext()

            platform.connections[old.id] = replacement
            menu.open(replacement)
            platform.ownerActions.takeNext().invoke()
            menu.forget(old)
            completedRead()
            assertTrue(platform.shown.isEmpty())
            platform.ownerActions.takeNext().invoke()
            assertEquals(replacement, platform.shown.takeNext().first)
        }
    }

    @Test
    fun `disconnect discards a load before any owner callback is scheduled`() {
        val player = TestPlayer()
        val release = CompletableFuture<Unit>()
        val heldRead = CompletableFuture<Unit>()
        withMenu { menu, platform, backend ->
            backend.beforeLocaleResponse = {
                if (heldRead.complete(Unit)) release.get(5, TimeUnit.SECONDS)
            }
            menu.open(player)
            heldRead.get(5, TimeUnit.SECONDS)
            // Forgetting alone must invalidate the request, even if the engine still exposes the
            // old player in its connection list while it dispatches the disconnect event.
            menu.forget(player)
            val replacement = TestPlayer(player.id)
            platform.connections[player.id] = replacement
            menu.open(replacement)
            release.complete(Unit)
            assertEquals(replacement, platform.shown.takeNext().first)
        }
    }

    @Test
    fun `failed initial reads dismiss a loading shortcut on the owner scheduler`() {
        val player = TestPlayer()
        withMenu { menu, platform, backend ->
            backend.localeStatus = 503
            menu.open(player)
            assertEquals(player, platform.failedOpens.takeNext())
            assertTrue("cannot be loaded right now" in plain.serialize(player.errors.takeNext()))
            assertTrue(platform.shown.isEmpty())
        }
    }

    @Test
    fun `a player at capacity gets feedback without a ninth optimistic save`() {
        val player = TestPlayer()
        val firstPut = CompletableFuture<Unit>()
        val release = CompletableFuture<Unit>()
        withMenu { menu, platform, backend ->
            backend.allowVoiceWrite = { _, _ ->
                if (firstPut.complete(Unit)) release.get(5, TimeUnit.SECONDS)
                true
            }
            menu.open(player, SettingsMenu.Tab.CHAT)
            var dialog = platform.shown.takeNext().second
            try {
                repeat(8) { index ->
                    menu.onClick(player, voiceClick(dialog, "Party voice"))
                    dialog = platform.shown.takeNext().second
                    if (index == 0) firstPut.get(5, TimeUnit.SECONDS)
                }
                menu.onClick(player, voiceClick(dialog, "Party voice"))
                val rejected = platform.shown.takeNext().second
                assertEquals("On - click to turn off", voiceIndicator(rejected, "Party voice"))
                assertTrue(
                    "could not be saved right now" in plain.serialize(player.errors.takeNext())
                )
                menu.open(player, SettingsMenu.Tab.CHAT)
                assertTrue(
                    "cannot be loaded right now" in plain.serialize(player.errors.takeNext())
                )
            } finally {
                release.complete(Unit)
            }
            repeat(8) { index ->
                assertEquals(
                    player.id to VoicePreferences(index % 2 == 1, true),
                    backend.voiceWrites.takeNext(),
                )
            }
            menu.open(player, SettingsMenu.Tab.CHAT)
            val stored = platform.shown.takeNext().second
            assertEquals("On - click to turn off", voiceIndicator(stored, "Party voice"))
            assertTrue(backend.voiceWrites.isEmpty())
        }
    }

    @Test
    fun `voice integration runs outside the game scheduler`() {
        val player = TestPlayer()
        val onOwner = LinkedBlockingQueue<Boolean>()
        withMenu(
            voice = { platform ->
                object : ConnectionVoiceSettings {
                    override fun status(player: UUID): VoiceStatus {
                        onOwner.add(platform.inOwner.get())
                        return VoiceStatus(true, null)
                    }

                    override fun preferencesChanged(
                        connection: Audience,
                        preferences: VoicePreferences,
                    ) {
                        onOwner.add(platform.inOwner.get() || connection !== player)
                    }
                }
            }
        ) { menu, platform, _ ->
            menu.open(player, SettingsMenu.Tab.CHAT)
            val dialog = platform.shown.takeNext().second
            menu.onClick(player, voiceClick(dialog, "Party voice"))
            assertEquals(listOf(false, false), List(2) { onOwner.takeNext() })
        }
    }

    @Test
    fun `a committed old connection write cannot invoke the voice hook for its replacement`() {
        val old = TestPlayer()
        val replacement = TestPlayer(old.id)
        val heldWrite = CompletableFuture<Unit>()
        val release = CompletableFuture<Unit>()
        val callbacks = LinkedBlockingQueue<VoicePreferences>()
        withMenu(
            voice = {
                object : ConnectionVoiceSettings {
                    override fun status(player: UUID) = VoiceStatus(true, null)

                    override fun preferencesChanged(
                        connection: Audience,
                        preferences: VoicePreferences,
                    ) {
                        callbacks.add(preferences)
                    }
                }
            }
        ) { menu, platform, backend ->
            backend.allowVoiceWrite = { _, _ ->
                heldWrite.complete(Unit)
                release.get(5, TimeUnit.SECONDS)
                true
            }
            platform.connections[old.id] = old
            menu.open(old, SettingsMenu.Tab.CHAT)
            menu.onClick(old, voiceClick(platform.shown.takeNext().second, "Party voice"))
            platform.shown.takeNext()
            heldWrite.get(5, TimeUnit.SECONDS)
            platform.connections[old.id] = replacement
            menu.forget(old)
            menu.open(replacement, SettingsMenu.Tab.CHAT)
            release.complete(Unit)
            val (owner, dialog) = platform.shown.takeNext()
            assertEquals(replacement, owner)
            assertEquals("Off - click to turn on", voiceIndicator(dialog, "Party voice"))
            assertTrue(callbacks.isEmpty())
        }
    }

    @Test
    fun `replacement after entering voice application cannot receive an old setting`() {
        val old = TestPlayer()
        val replacement = TestPlayer(old.id)
        val entered = CompletableFuture<Unit>()
        val release = CompletableFuture<Unit>()
        val applied = LinkedBlockingQueue<TestPlayer>()
        withMenu(
            voice = { platform ->
                object : ConnectionVoiceSettings {
                    override fun status(player: UUID) = VoiceStatus(true, null)

                    override fun preferencesChanged(player: UUID, preferences: VoicePreferences) =
                        applyVoice(player, null)

                    override fun preferencesChanged(
                        connection: Audience,
                        preferences: VoicePreferences,
                    ) = applyVoice((connection as TestPlayer).id, connection)

                    private fun applyVoice(player: UUID, owner: TestPlayer?) {
                        entered.complete(Unit)
                        release.get(5, TimeUnit.SECONDS)
                        platform.connections.computeIfPresent(player) { _, current ->
                            if (owner == null || owner === current) applied.add(current)
                            current
                        }
                    }
                }
            }
        ) { menu, platform, _ ->
            platform.connections[old.id] = old
            try {
                menu.open(old, SettingsMenu.Tab.CHAT)
                menu.onClick(old, voiceClick(platform.shown.takeNext().second, "Party voice"))
                platform.shown.takeNext()
                entered.get(5, TimeUnit.SECONDS)
                platform.connections[old.id] = replacement
                menu.forget(old)
                menu.open(replacement, SettingsMenu.Tab.CHAT)
            } finally {
                release.complete(Unit)
            }
            assertEquals(replacement, platform.shown.takeNext().first)
            assertTrue(applied.isEmpty(), "The old Voice save reached the replacement connection")
        }
    }

    @Test
    fun `legacy voice settings retain storage and status without a UUID only live update`() {
        val player = TestPlayer()
        val statuses = LinkedBlockingQueue<UUID>()
        val legacyCalls = LinkedBlockingQueue<VoicePreferences>()
        withMenu(
            voice = {
                object : VoiceSettings {
                    override fun status(player: UUID): VoiceStatus {
                        statuses.add(player)
                        return VoiceStatus(true, null)
                    }

                    override fun preferencesChanged(player: UUID, preferences: VoicePreferences) {
                        legacyCalls.add(preferences)
                    }
                }
            }
        ) { menu, platform, _ ->
            menu.open(player, SettingsMenu.Tab.CHAT)
            val original = platform.shown.takeNext().second
            assertEquals(player.id, statuses.takeNext())
            menu.onClick(player, voiceClick(original, "Party voice"))
            platform.shown.takeNext()
            menu.open(player, SettingsMenu.Tab.CHAT)
            val stored = platform.shown.takeNext().second
            assertEquals(player.id, statuses.takeNext())
            assertEquals("Off - click to turn on", voiceIndicator(stored, "Party voice"))
            assertTrue(legacyCalls.isEmpty())
        }
    }

    @Test
    fun `requested region and a later requested tab survive snapshot completion without extra reads`() {
        val player = TestPlayer()
        val release = CompletableFuture<Unit>()
        val reads = LinkedBlockingQueue<String>()
        withMenu { menu, platform, backend ->
            backend.beforeResponse = { path ->
                reads.add(path)
                release.get(5, TimeUnit.SECONDS)
            }
            try {
                menu.open(player, SettingsMenu.Tab.REGION)
                repeat(2) { reads.takeNext() }
                menu.open(player, SettingsMenu.Tab.SOCIAL)
                assertTrue(reads.isEmpty())
                release.complete(Unit)
                val social = platform.shown.takeNext().second
                assertTrue("Friend requests" in visibleText(social))
                assertFalse("Default region" in visibleText(social))
                menu.onClick(player, tabClick(social, "Chat & Voice"))
                val chat = platform.shown.takeNext().second
                assertTrue("Party voice" in visibleText(chat))
                assertTrue(reads.isEmpty(), "Tab changes must stay local")
            } finally {
                release.complete(Unit)
            }
        }
    }

    @Test
    fun `a region entry renders the requested map rather than the default ui tab`() {
        withMenu { menu, platform, _ ->
            menu.open(TestPlayer(), SettingsMenu.Tab.REGION)
            val region = platform.shown.takeNext().second
            assertTrue("Your region" in visibleText(region))
            val glyphs = ClientSim.lines(region.body).flatten().map { it.ch }.toSet()
            assertTrue(MenuArt.conceptMap.getValue("en/auto").all { it.glyph(0) in glyphs })
            assertFalse("The language you receive" in visibleText(region))
        }
    }

    @Test
    fun `the current red header X has a revision token and closes the actual platform view`() {
        val player = TestPlayer()
        withMenu { menu, platform, _ ->
            menu.open(player)
            val dialog = platform.shown.takeNext().second
            val close = checkNotNull(ClientSim.clickAt(dialog.body, 360, 18))
            assertFalse(
                close == dialog.close,
                "Drawn header must not share the raw native close key",
            )
            menu.onClick(player, close)
            assertEquals(player, platform.closed.takeNext())
            assertTrue(platform.shown.isEmpty())
        }
    }

    private fun tabClick(dialog: SettingsDialog, label: String): Key {
        val node =
            bodyNodes(dialog.body).first {
                it.clickEvent() != null &&
                    (it.hoverEvent()?.value() as? Component)?.let(plain::serialize) == label
            }
        return (node.clickEvent()!!.payload() as ClickEvent.Payload.Custom).key()
    }

    private fun visibleText(dialog: SettingsDialog): String =
        plain.serialize(dialog.body).filterNot { it.code in 0xE000..0xF8FF }

    private fun voiceClick(dialog: SettingsDialog, title: String): Key =
        (voiceRow(dialog, title).clickEvent()!!.payload() as ClickEvent.Payload.Custom).key()

    private fun voiceIndicator(dialog: SettingsDialog, title: String): String =
        plain
            .serialize(voiceRow(dialog, title).hoverEvent()!!.value() as Component)
            .lineSequence()
            .last()

    private fun voiceRow(dialog: SettingsDialog, title: String): Component {
        fun nodes(component: Component): Sequence<Component> = sequence {
            yield(component)
            component.children().forEach { yieldAll(nodes(it)) }
        }
        return nodes(dialog.body).first {
            val tooltip = it.hoverEvent()?.value() as? Component
            it.clickEvent() != null &&
                tooltip != null &&
                plain
                    .serialize(tooltip)
                    .startsWith(
                        if (title == "Party voice") "Automatically join"
                        else "Show your voice above"
                    )
        }
    }

    private class TestPlayer(val id: UUID = UUID.randomUUID()) : Audience {
        val errors = LinkedBlockingQueue<Component>()

        override fun sendMessage(message: Component) {
            errors.add(message)
        }
    }

    private class TestPlatform : SettingsPlatform<TestPlayer> {
        val shown = LinkedBlockingQueue<Pair<TestPlayer, SettingsDialog>>()
        var loadedLanguage: SettingsLanguage? = null

        override fun language(player: TestPlayer) = loadedLanguage

        override fun id(player: TestPlayer) = player.id

        val connections = ConcurrentHashMap<UUID, TestPlayer>()
        val ownerActions = LinkedBlockingQueue<() -> Unit>()
        @Volatile var deferOwnerActions = false
        val inOwner = ThreadLocal.withInitial { false }

        override fun isCurrent(player: TestPlayer) = (connections[player.id] ?: player) === player

        override fun dispatch(player: TestPlayer, action: () -> Unit) {
            val onOwner = {
                synchronized(this) {
                    inOwner.set(true)
                    try {
                        action()
                    } finally {
                        inOwner.remove()
                    }
                }
            }
            if (deferOwnerActions) ownerActions.add(onOwner) else onOwner()
        }

        override fun show(player: TestPlayer, dialog: SettingsDialog) {
            shown.add(player to dialog)
        }

        val openings = LinkedBlockingQueue<Pair<TestPlayer, SettingsDialog>>()
        val closed = LinkedBlockingQueue<TestPlayer>()
        var onOpening: (TestPlayer, SettingsDialog) -> Unit = { _, _ -> }

        override fun showOpening(player: TestPlayer, dialog: SettingsDialog) {
            assertTrue(inOwner.get(), "Loading must be presented on the player's scheduler")
            openings.add(player to dialog)
            onOpening(player, dialog)
        }

        override fun close(player: TestPlayer) {
            closed.add(player)
        }

        val failedOpens = LinkedBlockingQueue<TestPlayer>()

        override fun openFailed(player: TestPlayer) {
            assertTrue(inOwner.get(), "Loading UI must be dismissed on the player's scheduler")
            failedOpens.add(player)
        }

        override fun sendPluginMessage(player: TestPlayer, channel: String, message: ByteArray) {}
    }

    private class TestBackend : AutoCloseable {
        private val executor = Executors.newCachedThreadPool()
        @Volatile var beforeResponse: (String) -> Unit = {}
        @Volatile var beforeLocaleResponse: (UUID) -> Unit = {}
        @Volatile var localeFor: (UUID) -> String? = { "en" }
        @Volatile var localeStatus = 200
        @Volatile var allowVoiceWrite: (UUID, VoicePreferences) -> Boolean = { _, _ -> true }
        val voices = ConcurrentHashMap<UUID, VoicePreferences>()
        val voiceWrites = LinkedBlockingQueue<Pair<UUID, VoicePreferences>>()
        private val server =
            HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                executor = this@TestBackend.executor
                createContext("/") { exchange ->
                    val path = exchange.requestURI.path
                    beforeResponse(path)
                    val id = UUID.fromString(path.substringAfter("/players/").substringBefore('/'))
                    var status = 200
                    val body =
                        when {
                            path == "/v1/players/$id/settings" -> {
                                status = localeStatus
                                val locale = localeFor(id)
                                beforeLocaleResponse(id)
                                SettingsSnapshotFixtures.player(locale = locale)
                            }
                            path == "/v1/social/players/$id/settings" ->
                                SettingsSnapshotFixtures.social(
                                    voices[id] ?: VoicePreferences(true, true)
                                )
                            path.endsWith("/locale") -> {
                                status = localeStatus
                                val locale = localeFor(id)
                                beforeLocaleResponse(id)
                                """{"locale":"$locale"}"""
                            }
                            path.endsWith("/region") -> """{"region":null}"""
                            path.endsWith("/voice/settings") -> {
                                if (exchange.requestMethod == "PUT") {
                                    val json =
                                        JsonParser.parseReader(exchange.requestBody.reader())
                                            .asJsonObject
                                    val value =
                                        VoicePreferences(
                                            json.get("partyVoice").asBoolean,
                                            json.get("hints").asBoolean,
                                        )
                                    voiceWrites.add(id to value)
                                    if (allowVoiceWrite(id, value)) voices[id] = value
                                    else status = 500
                                }
                                val value = voices[id] ?: VoicePreferences(true, true)
                                """{"partyVoice":${value.partyVoice},"hints":${value.hints}}"""
                            }
                            else -> """{"enabled":true}"""
                        }.toByteArray()
                    exchange.sendResponseHeaders(status, body.size.toLong())
                    exchange.responseBody.use { it.write(body) }
                }
                start()
            }

        val url: String
            get() = "http://127.0.0.1:${server.address.port}"

        override fun close() {
            server.stop(0)
            executor.shutdownNow()
        }
    }

    private fun withMenu(
        voice: (TestPlatform) -> VoiceSettings? = { null },
        test: (SettingsMenu<TestPlayer>, TestPlatform, TestBackend) -> Unit,
    ) {
        val token = temporary.resolve("token")
        Files.writeString(token, "test-workload-token")
        val platform = TestPlatform()
        TestBackend().use { backend ->
            SettingsMenu(
                    platform,
                    PlayerSettingsClient(backend.url, backend.url, token),
                    messages,
                    voiceChat = { voice(platform) },
                )
                .also { it.feedbackScheduler = ControlledFeedbackScheduler() }
                .use { menu -> test(menu, platform, backend) }
        }
    }

    private fun <T : Any> LinkedBlockingQueue<T>.takeNext(): T =
        assertNotNull(poll(5, TimeUnit.SECONDS), "Expected settings event was not delivered")

    private companion object {
        val plain = PlainTextComponentSerializer.plainText()
        val VOICE_STATES =
            listOf(
                null,
                VoiceStatus(connected = false, group = null),
                VoiceStatus(connected = true, group = null),
                VoiceStatus(connected = true, group = "Team Red"),
            )
    }
}

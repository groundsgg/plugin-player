package gg.grounds.player.settings

import com.google.gson.JsonParser
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.test.*
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class SettingsModalFlowTest {
    @TempDir lateinit var temporary: Path
    private val plain = PlainTextComponentSerializer.plainText()

    @Test
    fun `old actual header X cannot close popup while popup X and native Done retain distinct effects`() {
        SettingsFlowFixture(temporary).use { f ->
            val main = f.open()
            val oldHeader = f.token(main, 330, 15)
            val popup = f.click(main, 230, SettingsRenderer.metrics.contentTop + 18)
            f.menu.onClick(f.current, oldHeader)
            assertTrue(f.closed.isEmpty(), "Old header X must not close the new popup")
            assertTrue(f.shown.isEmpty())
            val restored = f.click(popup, 245, 120)
            assertTrue(f.closed.isEmpty(), "Popup X closes only the popup")
            val next = f.click(restored, 230, SettingsRenderer.metrics.contentTop + 18)
            f.menu.onClick(f.current, next.close)
            assertEquals(
                f.current,
                f.closed.poll(5, TimeUnit.SECONDS),
                "Native Notice close still closes all",
            )
            assertTrue(f.shown.isEmpty())
        }
    }

    @Test
    fun `opening cancelling and reopening invalidates background and popup revisions`() {
        SettingsFlowFixture(temporary).use { f ->
            val main = f.open()
            val open = f.token(main, 230, SettingsRenderer.metrics.contentTop + 18)
            val backgroundTab = f.token(main, "Region")
            // Every tab is in the background; the original field itself is also stale.
            val popup = f.click(main, 230, SettingsRenderer.metrics.contentTop + 18)
            assertNull(ClientSim.clickAt(popup.body, 330, 15), "Main X must be blocked")
            val german = f.token(popup, 120, 185)
            f.menu.onClick(f.current, open)
            f.menu.onClick(f.current, backgroundTab)
            assertTrue(f.shown.isEmpty())
            val closed = f.click(popup, 245, 120)
            f.menu.onClick(f.current, german)
            assertTrue(f.shown.isEmpty())
            val again = f.click(closed, 230, SettingsRenderer.metrics.contentTop + 18)
            f.menu.onClick(f.current, german)
            assertTrue(f.shown.isEmpty())
            f.click(again, 120, 167) // same English preference
            assertEquals(2, f.requests.size)
            assertTrue(f.writes.isEmpty())
        }
    }

    @Test
    fun `double language click saves once and two rapid choices keep FIFO order`() {
        SettingsFlowFixture(temporary).use { f ->
            f.hold = true
            val popup = f.click(f.open(), 230, SettingsRenderer.metrics.contentTop + 18)
            val german = f.token(popup, 120, 185)
            f.menu.onClick(f.current, german)
            val pending = f.dialog()
            f.entered.get(5, TimeUnit.SECONDS)
            f.menu.onClick(f.current, german)
            assertTrue(f.shown.isEmpty())
            val secondPopup = f.click(pending, 230, SettingsRenderer.metrics.contentTop + 18)
            val french = f.click(secondPopup, 120, 203)
            assertEquals(1, f.writes.size, "Second write must wait behind the first")
            f.menu.onClick(f.current, french.close)
            f.release.complete(Unit)
            assertEquals(
                "de",
                JsonParser.parseString(f.nextWrite().second).asJsonObject["locale"].asString,
            )
            assertEquals(
                "fr",
                JsonParser.parseString(f.nextWrite().second).asJsonObject["locale"].asString,
            )
            val reopened = f.open()
            assertEquals("fr", f.language)
            assertTrue(plain.serialize(reopened.body).contains("français"))
            assertEquals(2, f.notifications.size)
            assertTrue(f.shown.isEmpty(), "Accepted writes must not reopen a closed dialog")
        }
    }

    @Test
    fun `native close discards popup and its tokens while accepting the held save`() {
        SettingsFlowFixture(temporary).use { f ->
            f.hold = true
            val popup = f.click(f.open(), 230, SettingsRenderer.metrics.contentTop + 18)
            val selected = f.click(popup, 120, 185)
            f.entered.get(5, TimeUnit.SECONDS)
            val reopenedPopup = f.click(selected, 230, SettingsRenderer.metrics.contentTop + 18)
            val oldChoice = f.token(reopenedPopup, 120, 203)
            f.menu.onClick(f.current, reopenedPopup.close)
            assertEquals(f.current, f.closed.poll(5, TimeUnit.SECONDS))
            f.menu.onClick(f.current, oldChoice)
            assertTrue(f.shown.isEmpty())
            f.release.complete(Unit)
            f.open()
            assertEquals("de", f.language)
            assertEquals(1, f.writes.size)
            assertTrue(f.shown.isEmpty())
        }
    }

    @Test
    fun `late language response cannot notify or redraw a replacement connection`() {
        SettingsFlowFixture(temporary).use { f ->
            f.hold = true
            val popup = f.click(f.open(), 230, SettingsRenderer.metrics.contentTop + 18)
            val oldChoice = f.token(popup, 120, 203)
            f.click(popup, 120, 185)
            f.entered.get(5, TimeUnit.SECONDS)
            val previous = f.current
            f.menu.forget(previous)
            f.current = SettingsFlowFixture.Player(previous.id)
            f.menu.open(f.current)
            f.release.complete(Unit)
            val replacement = f.dialog()
            assertTrue(plain.serialize(replacement.body).contains("Deutsch"))
            f.menu.onClick(f.current, oldChoice)
            f.menu.onClick(previous, oldChoice)
            assertTrue(f.notifications.isEmpty())
            assertTrue(f.shown.isEmpty())
            assertEquals(1, f.writes.size)
        }
    }

    @Test
    fun `older language completion cannot replace a newer pending selection`() {
        SettingsFlowFixture(temporary).use { f ->
            val secondEntered = java.util.concurrent.CompletableFuture<Unit>()
            val secondRelease = java.util.concurrent.CompletableFuture<Unit>()
            f.hold = true
            f.beforeWrite = { _, body ->
                if (JsonParser.parseString(body).asJsonObject["locale"].asString == "fr") {
                    secondEntered.complete(Unit)
                    secondRelease.get(5, TimeUnit.SECONDS)
                }
            }
            try {
                val popup = f.click(f.open(), 230, SettingsRenderer.metrics.contentTop + 18)
                val pendingGerman = f.click(popup, 120, 185)
                f.entered.get(5, TimeUnit.SECONDS)
                val secondPopup =
                    f.click(pendingGerman, 230, SettingsRenderer.metrics.contentTop + 18)
                f.click(secondPopup, 120, 203)
                f.release.complete(Unit)
                secondEntered.get(5, TimeUnit.SECONDS)
                val olderCompletion = f.dialog()
                assertEquals("de", f.language, "Second write is still blocked")
                assertTrue(plain.serialize(olderCompletion.body).contains("français"))
                assertFalse(plain.serialize(olderCompletion.body).contains("Deutsch"))
                assertTrue(plain.serialize(olderCompletion.body).contains("Enregistrement"))
                assertFalse(plain.serialize(olderCompletion.body).contains("Enregistré"))
                secondRelease.complete(Unit)
                val final = f.dialog()
                assertTrue(plain.serialize(final.body).contains("français"))
                assertEquals("fr", f.language)
                assertEquals(2, f.writes.size)
            } finally {
                secondRelease.complete(Unit)
            }
        }
    }
}

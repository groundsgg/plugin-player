package gg.grounds.player.settings

import java.nio.file.Path
import kotlin.test.*
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class SavedFeedbackExpiryTest {
    @TempDir lateinit var temporary: Path
    private val plain = PlainTextComponentSerializer.plainText()

    internal class Clock : ControlledFeedbackScheduler()

    @Test
    fun `confirmed saved feedback returns to the normal hint after exactly two seconds without REST`() {
        val clock = Clock()
        SettingsFlowFixture(temporary).use { f ->
            f.menu.feedbackScheduler = clock
            val pending = f.click(f.open(SettingsMenu.Tab.SOCIAL), 330, 126)
            assertTrue("Saving" in plain.serialize(pending.body))
            val saved = f.dialog()
            assertTrue("Saved" in plain.serialize(saved.body))
            val requests = f.requests.size
            clock.advance(1999)
            assertTrue(f.shown.isEmpty())
            clock.advance(1)
            val expired =
                assertNotNull(
                    f.shown.poll(),
                    "A confirmed SAVED hint must expire locally after two seconds",
                )
            assertFalse("Saved" in plain.serialize(expired.body))
            assertEquals(requests, f.requests.size, "Expiry must not read or write REST")
        }
        assertTrue(clock.closed)
    }

    private fun saved(f: SettingsFlowFixture, clock: Clock): SettingsDialog {
        f.menu.feedbackScheduler = clock
        f.click(f.open(SettingsMenu.Tab.SOCIAL), 330, 126)
        return f.dialog().also { assertTrue("Saved" in plain.serialize(it.body)) }
    }

    @Test
    fun `tab revisions do not strand saved feedback and expiry redraws only the current tab`() {
        val clock = Clock()
        SettingsFlowFixture(temporary).use { f ->
            val confirmed = saved(f, clock)
            val general = f.click(confirmed, "General")
            val requests = f.requests.size
            clock.advance(2000)
            val refreshed = assertNotNull(f.shown.poll())
            assertTrue("Language" in plain.serialize(refreshed.body))
            val social = f.click(refreshed, "Social")
            assertFalse("Saved" in plain.serialize(social.body))
            assertEquals(requests, f.requests.size)
            assertTrue(f.closed.isEmpty())
        }
    }

    @Test
    fun `language popup stays open through expiry and cancelling restores the normal description`() {
        val clock = Clock()
        SettingsFlowFixture(temporary).use { f ->
            f.menu.feedbackScheduler = clock
            val popup = f.click(f.open(), 320, 126)
            f.click(popup, 120, 162)
            val confirmed = f.dialog()
            assertTrue("Gespeichert" in plain.serialize(confirmed.body))
            f.click(confirmed, 320, 126)
            val requests = f.requests.size
            clock.advance(2000)
            val refreshed = assertNotNull(f.shown.poll())
            assertEquals(
                null,
                ClientSim.clickAt(refreshed.body, 360, 18),
                "Main close remains blocked by modal",
            )
            val restored = f.click(refreshed, 290, 54)
            assertFalse("Gespeichert" in plain.serialize(restored.body))
            assertTrue("Die Sprache" in plain.serialize(restored.body))
            assertEquals(requests, f.requests.size)
            assertTrue(f.closed.isEmpty())
        }
    }

    @Test
    fun `an older cancelled expiry cannot erase a newer pending save or shorten its confirmation`() {
        val clock = Clock()
        SettingsFlowFixture(temporary).use { f ->
            val confirmed = saved(f, clock)
            val old = clock.latestAction()
            f.hold = true
            val pending = f.click(confirmed, 330, 126)
            old()
            clock.advance(2000)
            assertTrue(f.shown.isEmpty())
            assertTrue("Saving" in plain.serialize(pending.body))
            f.release.complete(Unit)
            val newer = f.dialog()
            assertTrue("Saved" in plain.serialize(newer.body))
            old()
            assertTrue(f.shown.isEmpty())
            clock.advance(1999)
            assertTrue(f.shown.isEmpty())
            clock.advance(1)
            assertFalse("Saved" in plain.serialize(assertNotNull(f.shown.poll()).body))
        }
    }

    @Test
    fun `older expiry cannot hide unconfirmed or checking feedback`() {
        val clock = Clock()
        SettingsFlowFixture(temporary).use { f ->
            val confirmed = saved(f, clock)
            val old = clock.latestAction()
            f.loseResponse = true
            f.click(confirmed, 330, 126)
            val uncertain = f.dialog()
            assertTrue("Check value" in plain.serialize(uncertain.body))
            old()
            clock.advance(5000)
            assertTrue(f.shown.isEmpty())
            val entered = java.util.concurrent.CompletableFuture<Unit>()
            val release = java.util.concurrent.CompletableFuture<Unit>()
            f.beforeRead = {
                entered.complete(Unit)
                release.get(5, java.util.concurrent.TimeUnit.SECONDS)
            }
            try {
                val checking = f.click(uncertain, 80, 126)
                entered.get(5, java.util.concurrent.TimeUnit.SECONDS)
                assertTrue("Checking" in plain.serialize(checking.body))
                old()
                clock.advance(5000)
                assertTrue(f.shown.isEmpty())
            } finally {
                release.complete(Unit)
            }
            f.dialog()
        }
    }

    @Test
    fun `native close and reopening invalidate old feedback callbacks`() {
        val clock = Clock()
        SettingsFlowFixture(temporary).use { f ->
            val confirmed = saved(f, clock)
            val old = clock.latestAction()
            f.menu.onClick(f.current, confirmed.close)
            old()
            clock.advance(2000)
            assertTrue(f.shown.isEmpty())
            val reopened = f.open(SettingsMenu.Tab.SOCIAL)
            assertFalse("Saved" in plain.serialize(reopened.body))
            old()
            assertTrue(f.shown.isEmpty())
        }
    }

    @Test
    fun `reconnect and plugin close reject old connection and scheduler callbacks`() {
        val clock = Clock()
        SettingsFlowFixture(temporary).use { f ->
            saved(f, clock)
            val old = clock.latestAction()
            f.current = SettingsFlowFixture.Player(f.current.id)
            old()
            assertTrue(f.shown.isEmpty())
            f.open(SettingsMenu.Tab.SOCIAL)
            old()
            assertTrue(f.shown.isEmpty())
            f.menu.close()
            assertTrue(clock.closed)
            old()
            assertTrue(f.shown.isEmpty())
        }
    }

    @Test
    fun `timer callback must dispatch before touching the owner view`() {
        val clock = Clock()
        SettingsFlowFixture(temporary).use { f ->
            saved(f, clock)
            val owner = ArrayDeque<() -> Unit>()
            f.dispatchHandler = { owner.addLast(it) }
            clock.advance(2000)
            assertTrue(
                f.shown.isEmpty(),
                "Timer thread must not mutate/render before owner dispatch",
            )
            assertEquals(1, owner.size)
            owner.removeFirst().invoke()
            assertFalse("Saved" in plain.serialize(assertNotNull(f.shown.poll()).body))
            f.dispatchHandler = null
        }
    }

    @Test
    fun `production scheduler dispatches zero delay and closes its owned worker without sleeping`() {
        val scheduler = ExecutorSettingsFeedbackScheduler()
        val latch = java.util.concurrent.CountDownLatch(1)
        val worker = java.util.concurrent.atomic.AtomicReference<Thread>()
        scheduler.schedule(0) {
            worker.set(Thread.currentThread())
            latch.countDown()
        }
        assertTrue(latch.await(5, java.util.concurrent.TimeUnit.SECONDS))
        scheduler.close()
        val thread = assertNotNull(worker.get())
        thread.join(5000)
        assertFalse(thread.isAlive, "Menu-owned scheduler worker must terminate on close")
        assertTrue(thread.isDaemon)
        val late = java.util.concurrent.atomic.AtomicBoolean(false)
        scheduler.schedule(0) { late.set(true) }
        assertFalse(late.get())
    }
}

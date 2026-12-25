package gg.grounds.player.settings.minestom

import com.sun.net.httpserver.HttpServer
import gg.grounds.modules.core.DefaultServiceRegistry
import gg.grounds.player.settings.PlayerSettingsClient
import gg.grounds.player.settings.SettingsDialog
import gg.grounds.runtime.GroundsServerContext
import gg.grounds.runtime.RuntimeEnvironment
import gg.grounds.runtime.ServerType
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import net.minestom.server.MinecraftServer
import net.minestom.server.advancements.AdvancementAction
import net.minestom.server.codec.Transcoder
import net.minestom.server.dialog.Dialog
import net.minestom.server.dialog.DialogBody
import net.minestom.server.entity.Player
import net.minestom.server.event.EventDispatcher
import net.minestom.server.event.EventNode
import net.minestom.server.event.player.PlayerCustomClickEvent
import net.minestom.server.event.player.PlayerPacketEvent
import net.minestom.server.network.ConnectionManager
import net.minestom.server.network.packet.client.common.ClientPongPacket
import net.minestom.server.network.packet.client.play.ClientAdvancementTabPacket
import net.minestom.server.network.packet.server.SendablePacket
import net.minestom.server.network.packet.server.common.ClearDialogPacket
import net.minestom.server.network.packet.server.common.PingPacket
import net.minestom.server.network.packet.server.common.ShowDialogPacket
import net.minestom.server.network.packet.server.play.BundlePacket
import net.minestom.server.network.packet.server.play.CloseWindowPacket
import net.minestom.server.network.player.GameProfile
import net.minestom.server.network.player.PlayerConnection
import net.minestom.server.registry.RegistryTranscoder
import net.minestom.server.thread.TickThread
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class SettingsOpeningTest {
    @TempDir lateinit var temporary: Path
    private val dialog =
        SettingsDialog(
            Component.text("Settings"),
            Component.empty(),
            300,
            Component.text("Done"),
            Key.key("grounds", "menu/close"),
        )

    @Test
    fun `hub navigation uses one native footer with Done as the escape action`() {
        val back = Key.key("grounds", "hub/back")
        val view =
            MinestomSettings.dialog(
                SettingsDialog(
                    dialog.title,
                    dialog.body,
                    dialog.width,
                    dialog.done,
                    dialog.close,
                    Component.text("Back") to back,
                )
            ) as Dialog.Confirmation
        assertEquals(100, view.yesButton().width())
        assertEquals(100, view.noButton().width())
        assertEquals(
            back,
            (view.yesButton().action() as net.minestom.server.dialog.DialogAction.Custom).key(),
        )
        assertEquals(
            dialog.close,
            (view.noButton().action() as net.minestom.server.dialog.DialogAction.Custom).key(),
        )
    }

    @Test
    fun `settings dialog keeps native Notice close behavior and NONE after body clicks`() {
        MinecraftServer.init()
        val encoded =
            Dialog.REGISTRY_CODEC.encode(
                    RegistryTranscoder(Transcoder.JSON, MinecraftServer.process()),
                    MinestomSettings.dialog(dialog),
                )
                .orElseThrow()
                .toString()

        assertTrue("\"type\":\"minecraft:notice\"" in encoded, encoded)
        assertTrue("\"after_action\":\"none\"" in encoded, encoded)
        assertTrue("grounds:menu/close" in encoded, encoded)
        assertTrue("\"label\":\"Done\"" in encoded, encoded)
    }

    @Test
    fun `owner dispatch is inline and a worker hands off to the player scheduler`() {
        MinecraftServer.init()
        val player = player(RecordingConnection())
        val calls = mutableListOf<Thread>()
        val owner = Thread.currentThread()
        assertTrue(player.acquirable().isLocal)
        MinestomSettings.dispatch(player) { calls.add(Thread.currentThread()) }
        assertEquals(
            listOf(owner),
            calls,
            "The packet's owner tick must present without another tick",
        )
        CompletableFuture.runAsync {
                MinestomSettings.dispatch(player) { calls.add(Thread.currentThread()) }
            }
            .get(5, TimeUnit.SECONDS)
        assertEquals(listOf(owner), calls, "A worker must not mutate the dialog")
        player.scheduler().processTick()
        assertEquals(listOf(owner, owner), calls)
    }

    @Test
    fun `owning another tick thread lock still queues dispatch`() {
        MinecraftServer.init()
        val player = player(RecordingConnection())
        val acquirable = player.acquirable()
        val owner = TickThread("settings-owner-test")
        acquirable.javaClass
            .getDeclaredMethod("assign", TickThread::class.java)
            .apply { isAccessible = true }
            .invoke(acquirable, owner)
        owner.lock().lock()
        try {
            assertTrue(acquirable.isOwned)
            assertFalse(acquirable.isLocal)
            var called = false
            MinestomSettings.dispatch(player) { called = true }
            assertFalse(called, "A foreign lock must not be mistaken for the owning tick thread")
        } finally {
            owner.lock().unlock()
        }
    }

    @Test
    fun `instant hub uses one bridge and accepts the next open after its synthetic close`() {
        MinecraftServer.init()
        val connection = RecordingConnection()
        val player = player(connection)
        assertTrue(MinestomSettings.beginShortcut(player))
        MinestomSettings.showHubShortcut(player, dialog)
        assertFalse(MinestomSettings.beginShortcut(player))
        assertTrue(
            MinestomSettings.acceptPong(
                player,
                connection.packets.filterIsInstance<PingPacket>().single().id(),
            )
        )
        assertFalse(MinestomSettings.cancelShortcut(player))
        assertEquals(1, connection.packets.filterIsInstance<ShowDialogPacket>().size)
        assertTrue(MinestomSettings.beginShortcut(player))
    }

    @Test
    fun `initial duplicate opens are idempotent and only opening bundles close plus show`() {
        MinecraftServer.init()
        val connection = RecordingConnection()
        val player = player(connection)
        assertTrue(MinestomSettings.beginShortcut(player))
        assertFalse(MinestomSettings.beginShortcut(player))
        MinestomSettings.showOpening(player, dialog)
        assertEquals<List<Class<*>>>(
            listOf(
                BundlePacket::class.java,
                PingPacket::class.java,
                CloseWindowPacket::class.java,
                ShowDialogPacket::class.java,
                BundlePacket::class.java,
            ),
            connection.packets.map { it.javaClass },
        )
        assertFalse(MinestomSettings.beginShortcut(player))
        MinestomSettings.showOpening(player, dialog)
        assertEquals(
            5,
            connection.packets.size,
            "Duplicate loading presentation must not reset the cursor",
        )
        MinestomSettings.show(player, dialog)
        MinestomSettings.show(player, dialog)
        assertEquals(1, connection.packets.filterIsInstance<CloseWindowPacket>().size)
        assertEquals(2, connection.packets.filterIsInstance<BundlePacket>().size)
        assertEquals(3, connection.packets.filterIsInstance<ShowDialogPacket>().size)
        assertFalse(connection.packets.any { it is ClearDialogPacket })
        assertFalse(
            MinestomSettings.beginShortcut(player),
            "Initial duplicates remain guarded until the opening Pong",
        )
        assertTrue(
            MinestomSettings.acceptPong(
                player,
                connection.packets.filterIsInstance<PingPacket>().single().id(),
            )
        )
        assertFalse(
            MinestomSettings.cancelShortcut(player),
            "The bridge ACK must not cancel the dialog",
        )
        player.closeDialog() // Another module may replace or close Settings without our close hook.
        assertTrue(
            MinestomSettings.beginShortcut(player),
            "A completed shortcut must not permanently consume later L presses",
        )
        MinestomSettings.close(player)
        assertTrue(
            MinestomSettings.beginShortcut(player),
            "Closing must clear every shortcut phase",
        )
    }

    @Test
    fun `early Closed before receiving the bridge bundle cancels and closes sent loading`() {
        MinecraftServer.init()
        val connection = RecordingConnection()
        val player = player(connection)
        MinestomSettings.beginShortcut(player)
        MinestomSettings.showOpening(player, dialog)
        assertTrue(
            MinestomSettings.cancelShortcut(player),
            "A real Escape sent before the bridge bundle must cancel",
        )
        assertEquals(1, connection.packets.filterIsInstance<ClearDialogPacket>().size)
        val closed = connection.packets.size
        MinestomSettings.show(player, dialog)
        assertEquals(
            closed,
            connection.packets.size,
            "Cancelled loading must not show a late ready dialog",
        )
        assertTrue(
            MinestomSettings.beginShortcut(player),
            "Cancellation must release the shortcut phase",
        )
    }

    @Test
    fun `failure closes only its real loading dialog and allows a fresh shortcut`() {
        MinecraftServer.init()
        val connection = RecordingConnection()
        val player = player(connection)
        MinestomSettings.beginShortcut(player)
        MinestomSettings.showOpening(player, dialog)
        MinestomSettings.openFailed(player)
        assertEquals(1, connection.packets.filterIsInstance<ClearDialogPacket>().size)
        val closed = connection.packets.size
        MinestomSettings.openFailed(player)
        assertEquals(closed, connection.packets.size)
        assertTrue(MinestomSettings.beginShortcut(player))
        MinestomSettings.showOpening(player, dialog)
        MinestomSettings.show(player, dialog)
        val ready = connection.packets.size
        MinestomSettings.openFailed(player)
        assertEquals(
            ready,
            connection.packets.size,
            "A failed refresh must not close a ready dialog",
        )
    }

    @Test
    fun `cancellation before owner presentation suppresses late loading and ready dialogs`() {
        MinecraftServer.init()
        val connection = RecordingConnection()
        val player = player(connection)
        MinestomSettings.beginShortcut(player)
        assertTrue(MinestomSettings.cancelShortcut(player))
        MinestomSettings.showOpening(player, dialog)
        MinestomSettings.show(player, dialog)
        assertTrue(connection.packets.isEmpty())
        assertTrue(MinestomSettings.beginShortcut(player))
        MinestomSettings.showOpening(player, dialog)
        assertEquals(5, connection.packets.size)
    }

    @Test
    fun `L presents loading immediately and bridge ACK plus duplicate open cannot discard held snapshots`() {
        withModule { module, player, connection, backend ->
            val opened = press(player)
            assertTrue(opened.isCancelled)
            assertEquals(
                1,
                connection.packets.filterIsInstance<ShowDialogPacket>().size,
                "A real dialog must exist in the current owner tick",
            )
            press(player)
            repeat(2) { assertNotNull(backend.requests.poll(5, TimeUnit.SECONDS)) }
            assertTrue(backend.requests.isEmpty())
            assertEquals(1, connection.packets.filterIsInstance<ShowDialogPacket>().size)
            val pingId = connection.packets.filterIsInstance<PingPacket>().single().id()
            assertFalse(
                pong(player, pingId + 1).isCancelled,
                "Unrelated Pongs belong to their original handler",
            )
            assertTrue(pong(player, pingId).isCancelled)
            bridgeClosed(player)
            backend.release.complete(Unit)
            await(player) { connection.packets.filterIsInstance<ShowDialogPacket>().size == 2 }
            assertEquals(1, connection.packets.filterIsInstance<CloseWindowPacket>().size)
            assertEquals(2, connection.packets.filterIsInstance<BundlePacket>().size)
            assertFalse(connection.packets.any { it is ClearDialogPacket })
        }
    }

    @Test
    fun `actual header revision closes through ClearDialog while stale header and popup close preserve Notice`() {
        withModule { _, player, connection, backend ->
            fun nodes(component: Component): Sequence<Component> =
                sequenceOf(component) + component.children().asSequence().flatMap { nodes(it) }
            fun notice() =
                connection.packets.filterIsInstance<ShowDialogPacket>().last().dialog()
                    as Dialog.Notice
            fun action(view: Dialog.Notice, hover: String): Key {
                val body = (view.metadata().body().single() as DialogBody.PlainMessage).contents()
                val plain = PlainTextComponentSerializer.plainText()
                val node =
                    nodes(body).first {
                        it.clickEvent() != null &&
                            // Skip the non-printing outline glyphs and their negative advance.
                            (it.hoverEvent()?.value() as? Component)
                                ?.let(plain::serialize)
                                ?.dropWhile { ch -> ch in '\ue000'..'\uf8ff' } == hover
                    }
                return (node.clickEvent()!!.payload() as ClickEvent.Payload.Custom).key()
            }
            press(player)
            repeat(2) { assertNotNull(backend.requests.poll(5, TimeUnit.SECONDS)) }
            backend.release.complete(Unit)
            await(player) { connection.packets.filterIsInstance<ShowDialogPacket>().size == 2 }
            val main = notice()
            val oldHeader = action(main, "Close")
            assertFalse(oldHeader == dialog.close, "Header must use a body revision token")
            EventDispatcher.call(PlayerCustomClickEvent(player, action(main, "Language"), null))
            await(player) { connection.packets.filterIsInstance<ShowDialogPacket>().size == 3 }
            val popup = notice()
            EventDispatcher.call(PlayerCustomClickEvent(player, oldHeader, null))
            assertTrue(connection.packets.none { it is ClearDialogPacket })
            EventDispatcher.call(PlayerCustomClickEvent(player, action(popup, "Close"), null))
            await(player) { connection.packets.filterIsInstance<ShowDialogPacket>().size == 4 }
            assertTrue(
                connection.packets.none { it is ClearDialogPacket },
                "Popup X must keep the actual Notice open",
            )
            EventDispatcher.call(PlayerCustomClickEvent(player, action(notice(), "Close"), null))
            assertEquals(
                1,
                connection.packets.filterIsInstance<ClearDialogPacket>().size,
                "Current body X must physically close the client despite afterAction NONE",
            )
            press(player)
            await(player) { connection.packets.filterIsInstance<ShowDialogPacket>().size == 6 }
            EventDispatcher.call(PlayerCustomClickEvent(player, dialog.close, null))
            assertEquals(
                2,
                connection.packets.filterIsInstance<ClearDialogPacket>().size,
                "Raw native Done/Escape keeps its close binding",
            )
            assertEquals(
                4,
                backend.totalRequests.get(),
                "Body modal actions must not add REST reads",
            )
        }
    }

    @Test
    fun `actual opening header sends ClearDialog before held snapshots and a later L still opens`() {
        withModule { _, player, connection, backend ->
            fun nodes(component: Component): Sequence<Component> =
                sequenceOf(component) + component.children().asSequence().flatMap { nodes(it) }
            press(player)
            repeat(2) { assertNotNull(backend.requests.poll(5, TimeUnit.SECONDS)) }
            val opening =
                connection.packets.filterIsInstance<ShowDialogPacket>().single().dialog()
                    as Dialog.Notice
            assertEquals(Component.empty(), opening.metadata().title())
            val body = (opening.metadata().body().single() as DialogBody.PlainMessage).contents()
            val header = nodes(body).first { it.clickEvent() != null }
            val token = (header.clickEvent()!!.payload() as ClickEvent.Payload.Custom).key()
            assertFalse(token == dialog.close, "Opening header has its own revision")
            EventDispatcher.call(PlayerCustomClickEvent(player, token, null))
            assertEquals(
                1,
                connection.packets.filterIsInstance<ClearDialogPacket>().size,
                "Body close must physically close the opening Notice despite null ready state",
            )
            press(player)
            backend.release.complete(Unit)
            await(player) { connection.packets.filterIsInstance<ShowDialogPacket>().size == 3 }
            assertEquals(4, backend.totalRequests.get())
            assertEquals(1, connection.packets.filterIsInstance<ClearDialogPacket>().size)
        }
    }

    @Test
    fun `Escape custom close discards loading and reopening still completes`() {
        withModule { _, player, connection, backend ->
            press(player)
            repeat(2) { assertNotNull(backend.requests.poll(5, TimeUnit.SECONDS)) }
            assertTrue(
                pong(player, connection.packets.filterIsInstance<PingPacket>().single().id())
                    .isCancelled
            )
            bridgeClosed(player)
            EventDispatcher.call(PlayerCustomClickEvent(player, dialog.close, null))
            assertEquals(1, connection.packets.filterIsInstance<ClearDialogPacket>().size)
            press(player)
            assertEquals(2, connection.packets.filterIsInstance<ShowDialogPacket>().size)
            backend.release.complete(Unit)
            await(player) { connection.packets.filterIsInstance<ShowDialogPacket>().size == 3 }
            assertEquals(4, backend.totalRequests.get())
            assertEquals(2, connection.packets.filterIsInstance<CloseWindowPacket>().size)
        }
    }

    @Test
    fun `a failed snapshot closes loading and the next L opens successfully`() {
        withModule { _, player, connection, backend ->
            backend.status = 503
            press(player)
            repeat(2) { assertNotNull(backend.requests.poll(5, TimeUnit.SECONDS)) }
            backend.release.complete(Unit)
            await(player) { connection.packets.filterIsInstance<ClearDialogPacket>().size == 1 }
            backend.status = 200
            press(player)
            await(player) { connection.packets.filterIsInstance<ShowDialogPacket>().size == 3 }
            assertEquals(1, connection.packets.filterIsInstance<ClearDialogPacket>().size)
            assertEquals(2, connection.packets.filterIsInstance<CloseWindowPacket>().size)
            assertEquals(4, backend.totalRequests.get())
        }
    }

    @Test
    fun `old Pong and synthetic Closed after a fast retry cannot cancel the new read`() {
        withModule { _, player, connection, backend ->
            press(player)
            repeat(2) { assertNotNull(backend.requests.poll(5, TimeUnit.SECONDS)) }
            val first = connection.packets.filterIsInstance<PingPacket>().single().id()
            bridgeClosed(player) // L1 + Escape before bundle 1 arrives.
            assertEquals(1, connection.packets.filterIsInstance<ClearDialogPacket>().size)
            press(player) // L2 is already in flight before the client processes bundle 1.
            val second = connection.packets.filterIsInstance<PingPacket>().last().id()
            assertTrue(first != second)
            assertTrue(
                pong(player, first).isCancelled,
                "Own old probes must retain their stream position",
            )
            bridgeClosed(player)
            assertEquals(
                1,
                connection.packets.filterIsInstance<ClearDialogPacket>().size,
                "The old synthetic close must not cancel L2",
            )
            assertTrue(pong(player, second).isCancelled)
            // Bundle 1 already closed advancements; bundle 2 need not produce another Closed.
            backend.release.complete(Unit)
            await(player) { connection.packets.filterIsInstance<ShowDialogPacket>().size == 3 }
            assertEquals(4, backend.totalRequests.get())
            assertEquals(1, connection.packets.filterIsInstance<ClearDialogPacket>().size)
        }
    }

    @Test
    fun `Pong without Closed cannot swallow the real Escape after another Open`() {
        MinecraftServer.init()
        val connection = RecordingConnection()
        val player = player(connection)
        MinestomSettings.beginShortcut(player)
        MinestomSettings.showOpening(player, dialog)
        MinestomSettings.show(player, dialog)
        assertTrue(
            MinestomSettings.acceptPong(
                player,
                connection.packets.filterIsInstance<PingPacket>().last().id(),
            )
        )
        assertTrue(
            MinestomSettings.beginShortcut(player),
            "Pong must release current probe admission without waiting for a Closed",
        )
        MinestomSettings.showOpening(player, dialog)
        assertTrue(
            MinestomSettings.cancelShortcut(player),
            "The new Open must discard the previous stale ignore marker",
        )
        assertEquals(1, connection.packets.filterIsInstance<ClearDialogPacket>().size)
    }

    @Test
    fun `ready before Pong still cancels when a real early Escape arrives`() {
        MinecraftServer.init()
        val connection = RecordingConnection()
        val player = player(connection)
        MinestomSettings.beginShortcut(player)
        MinestomSettings.showOpening(player, dialog)
        MinestomSettings.show(player, dialog)
        assertTrue(
            MinestomSettings.cancelShortcut(player),
            "A completed read does not prove the client received the opening bundle",
        )
        assertEquals(1, connection.packets.filterIsInstance<ClearDialogPacket>().size)
        val closed = connection.packets.size
        MinestomSettings.show(player, dialog)
        assertEquals(closed, connection.packets.size)
    }

    @Test
    fun `UI close retains outstanding own probes and disconnect forgets them`() {
        MinecraftServer.init()
        val connection = RecordingConnection()
        val player = player(connection)
        MinestomSettings.beginShortcut(player)
        MinestomSettings.showOpening(player, dialog)
        val first = connection.packets.filterIsInstance<PingPacket>().last().id()
        MinestomSettings.close(player)
        assertTrue(MinestomSettings.acceptPong(player, first))
        assertTrue(MinestomSettings.beginShortcut(player))
        MinestomSettings.showOpening(player, dialog)
        val second = connection.packets.filterIsInstance<PingPacket>().last().id()
        MinestomSettings.forgetShortcut(player)
        assertFalse(MinestomSettings.acceptPong(player, second))
        assertTrue(MinestomSettings.beginShortcut(player))
    }

    private fun await(player: Player, complete: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!complete() && System.nanoTime() < deadline) {
            player.scheduler().processTick()
            Thread.sleep(2)
        }
        assertTrue(complete(), "The settings dialog did not complete")
    }

    private fun press(player: Player) =
        PlayerPacketEvent(
                player,
                ClientAdvancementTabPacket(AdvancementAction.OPENED_TAB, "grounds:settings"),
            )
            .also(EventDispatcher::call)

    private fun pong(player: Player, id: Int) =
        PlayerPacketEvent(player, ClientPongPacket(id)).also(EventDispatcher::call)

    private fun bridgeClosed(player: Player) =
        EventDispatcher.call(
            PlayerPacketEvent(
                player,
                ClientAdvancementTabPacket(AdvancementAction.CLOSED_SCREEN, null),
            )
        )

    private fun player(connection: RecordingConnection) =
        Player(connection, GameProfile(UUID.randomUUID(), "SettingsOpening"))

    @Suppress("UNCHECKED_CAST")
    private fun onlinePlayers(): MutableSet<Player> =
        ConnectionManager::class
            .java
            .getDeclaredField("playPlayers")
            .apply { isAccessible = true }
            .get(MinecraftServer.getConnectionManager()) as MutableSet<Player>

    private fun withModule(
        test: (GroundsSettingsModule, Player, RecordingConnection, Backend) -> Unit
    ) {
        MinecraftServer.init()
        val token = temporary.resolve("token")
        Files.writeString(token, "test-workload-token")
        Backend().use { backend ->
            val module = GroundsSettingsModule {
                PlayerSettingsClient(backend.url, backend.url, token)
            }
            val connection = RecordingConnection()
            val player = player(connection)
            onlinePlayers().add(player)
            try {
                module.install(
                    object : GroundsServerContext {
                        override val serverType = ServerType.MINIGAME
                        override val environment = RuntimeEnvironment.TEST
                        override val services = DefaultServiceRegistry()

                        override fun eventNode(name: String) = EventNode.all(name)

                        override fun onShutdown(action: () -> Unit) {}
                    }
                )
                test(module, player, connection, backend)
            } finally {
                backend.release.complete(Unit)
                module.stop()
                onlinePlayers().remove(player)
            }
        }
    }

    private class Backend : AutoCloseable {
        val release = CompletableFuture<Unit>()
        val requests = LinkedBlockingQueue<String>()
        val totalRequests = java.util.concurrent.atomic.AtomicInteger()
        @Volatile var status = 200
        private val executor = Executors.newCachedThreadPool()
        private val server =
            HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                executor = this@Backend.executor
                createContext("/") { exchange ->
                    val path = exchange.requestURI.path
                    requests.add(path)
                    totalRequests.incrementAndGet()
                    release.get(5, TimeUnit.SECONDS)
                    val body =
                        if (path.startsWith("/v1/players/"))
                            """{"locale":"en","region":null,"sidebar":true}"""
                        else
                            """{"friendRequests":true,"privateMessages":true,"globalChat":true,"mentionSounds":true,"friendAlerts":true,"partyInvites":true,"matchSounds":true,"voice":{"partyVoice":true,"hints":true}}"""
                    val bytes = body.toByteArray()
                    exchange.sendResponseHeaders(status, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                }
                start()
            }
        val url
            get() = "http://127.0.0.1:${server.address.port}"

        override fun close() {
            release.complete(Unit)
            server.stop(0)
            executor.shutdownNow()
        }
    }

    private class RecordingConnection : PlayerConnection() {
        val packets = CopyOnWriteArrayList<SendablePacket>()

        override fun sendPacket(packet: SendablePacket) {
            packets.add(packet)
        }

        override fun getRemoteAddress() = InetSocketAddress("127.0.0.1", 0)
    }
}

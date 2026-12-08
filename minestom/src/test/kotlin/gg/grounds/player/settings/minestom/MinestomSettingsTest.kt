package gg.grounds.player.settings.minestom

import com.sun.net.httpserver.HttpServer
import gg.grounds.minigame.minestom.SidebarLocale
import gg.grounds.minigame.minestom.SidebarVisibility
import gg.grounds.modules.core.DefaultServiceRegistry
import gg.grounds.player.settings.PlayerSettingsClient
import gg.grounds.player.settings.SettingsDialog
import gg.grounds.runtime.GroundsServerContext
import gg.grounds.runtime.RuntimeEnvironment
import gg.grounds.runtime.ServerType
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.kyori.adventure.key.Key
import net.kyori.adventure.nbt.api.BinaryTagHolder
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.minestom.server.MinecraftServer
import net.minestom.server.advancements.AdvancementAction
import net.minestom.server.codec.Transcoder
import net.minestom.server.dialog.Dialog
import net.minestom.server.entity.Player
import net.minestom.server.event.EventDispatcher
import net.minestom.server.event.EventNode
import net.minestom.server.event.player.AsyncPlayerConfigurationEvent
import net.minestom.server.event.player.PlayerDisconnectEvent
import net.minestom.server.event.player.PlayerPacketEvent
import net.minestom.server.event.player.PlayerSpawnEvent
import net.minestom.server.instance.Instance
import net.minestom.server.network.packet.client.common.ClientPongPacket
import net.minestom.server.network.packet.client.play.ClientAdvancementTabPacket
import net.minestom.server.network.packet.server.SendablePacket
import net.minestom.server.network.packet.server.common.PingPacket
import net.minestom.server.network.packet.server.common.ShowDialogPacket
import net.minestom.server.network.packet.server.play.AdvancementsPacket
import net.minestom.server.network.packet.server.play.BundlePacket
import net.minestom.server.network.packet.server.play.CloseWindowPacket
import net.minestom.server.network.player.GameProfile
import net.minestom.server.network.player.PlayerConnection
import net.minestom.server.registry.RegistryTranscoder
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.Mockito.mock

class MinestomSettingsTest {
    @TempDir lateinit var temporary: Path

    @Test
    fun `loaded language belongs to the exact connection and follows client fallback`() {
        MinecraftServer.init()
        val id = UUID.randomUUID()
        val player = Player(mock(PlayerConnection::class.java), GameProfile(id, "SettingsTest"))
        val replacement =
            Player(mock(PlayerConnection::class.java), GameProfile(id, "SettingsTest"))
        assertNull(MinestomSettings.language(player))
        MinestomSettings.languageLoaded(player, "de")
        assertEquals("de", MinestomSettings.language(player)?.stored)
        assertEquals(Locale.GERMAN, MinestomSettings.language(player)?.effective)
        assertNull(MinestomSettings.language(replacement))
        MinestomSettings.languageLoaded(player, null)
        assertNull(MinestomSettings.language(player)?.stored)
        assertEquals(player.locale ?: Locale.ENGLISH, MinestomSettings.language(player)?.effective)
        MinestomSettings.clearShortcut(player)
        assertNotNull(MinestomSettings.language(player))
        MinestomSettings.forgetShortcut(player)
        assertNull(MinestomSettings.language(player))
    }

    @Test
    fun `the dialog encodes with the body's clicks and Done's close key`() {
        MinecraftServer.init()
        val token = Key.key("grounds", "menu/t/0")
        val dialog =
            SettingsDialog(
                title = Component.text("Settings"),
                body =
                    Component.text("x")
                        .clickEvent(
                            ClickEvent.custom(token, BinaryTagHolder.binaryTagHolder("{}"))
                        ),
                width = 300,
                done = Component.text("Done"),
                close = Key.key("grounds", "menu/close"),
            )
        val json =
            Dialog.REGISTRY_CODEC.encode(
                    RegistryTranscoder(Transcoder.JSON, MinecraftServer.process()),
                    MinestomSettings.dialog(dialog),
                )
                .orElseThrow()
                .toString()
        assertTrue("grounds:menu/t/0" in json, json)
        assertTrue("grounds:menu/close" in json, json)
        assertTrue("\"after_action\":\"none\"" in json, json)
    }

    @Test
    fun `sidebar and locale apply on the player's scheduler and notify renderers there`() {
        MinecraftServer.init()
        val backend = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        backend.createContext("/") { exchange ->
            val body =
                when (exchange.requestURI.path.substringAfterLast('/')) {
                    "locale" -> """{"locale":"fr"}"""
                    "sidebar" -> """{"enabled":true}"""
                    else -> error("Unexpected route ${exchange.requestURI.path}")
                }.toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        backend.start()
        val url = "http://127.0.0.1:${backend.address.port}"
        val token = temporary.resolve("token")
        Files.writeString(token, "test-workload-token")
        val module = GroundsSettingsModule { PlayerSettingsClient(url, url, token) }
        val player =
            Player(
                mock(PlayerConnection::class.java),
                GameProfile(UUID.randomUUID(), "SettingsTest"),
            )
        val initialLocale = SidebarLocale.localeOf(player)
        val notifications = mutableListOf<Locale>()
        try {
            module.install(context())
            SidebarLocale.observe(
                    player,
                    Runnable { notifications += SidebarLocale.localeOf(player) },
                )
                .use {
                    CompletableFuture.runAsync(
                            { EventDispatcher.call(AsyncPlayerConfigurationEvent(player, true)) },
                            { Thread.startVirtualThread(it) },
                        )
                        .get(5, TimeUnit.SECONDS)
                    assertFalse(
                        SidebarVisibility.isVisible(player),
                        "The initial configure guard must hide the sidebar",
                    )
                    MinecraftServer.getSchedulerManager().processTick()
                    assertEquals(
                        initialLocale,
                        SidebarLocale.localeOf(player),
                        "Global ticks must not change the player's locale",
                    )
                    assertFalse(
                        SidebarVisibility.isVisible(player),
                        "Global ticks must not change the player's sidebar",
                    )
                    assertTrue(notifications.isEmpty())
                    player.scheduler().processTick()
                    assertEquals(Locale.FRENCH, SidebarLocale.localeOf(player))
                    assertEquals("fr", MinestomSettings.language(player)?.stored)
                    assertEquals(Locale.FRENCH, MinestomSettings.language(player)?.effective)
                    assertTrue(SidebarVisibility.isVisible(player))
                    assertEquals(listOf(Locale.FRENCH), notifications)
                }
        } finally {
            module.stop()
            backend.stop(0)
        }
    }

    /** A node the runtime only creates; clicks never reached a module that did not hang it. */
    @Test
    fun `the module's listeners hang off the global handler, and come off on stop`() {
        MinecraftServer.init()
        val module = GroundsSettingsModule()
        module.install(context())
        val attached = {
            MinecraftServer.getGlobalEventHandler().children.any { it.name == "grounds-settings" }
        }
        assertTrue(attached())
        module.stop()
        assertFalse(attached())
    }

    @Test
    fun `spawn publishes a silent settings tab and disconnect removes its viewer`() {
        MinecraftServer.init()
        val module = GroundsSettingsModule()
        val connection = RecordingConnection()
        val packets = connection.packets
        val player = Player(connection, GameProfile(UUID.randomUUID(), "ShortcutTest"))
        try {
            module.install(context())
            val instance = mock(Instance::class.java)
            EventDispatcher.call(PlayerSpawnEvent(player, instance, true))
            val tab =
                assertNotNull(MinecraftServer.getAdvancementManager().getTab("grounds:settings"))
            assertTrue(tab.isViewer(player))
            assertFalse(tab.root.hasToast())
            assertTrue(tab.root.isHidden, "The shortcut must not draw an advancement widget")
            assertFalse(
                tab.root.isAchieved,
                "Completing a hidden advancement makes its widget visible",
            )
            assertEquals(Component.empty(), tab.root.title)
            val display =
                assertNotNull(
                    packets
                        .filterIsInstance<AdvancementsPacket>()
                        .single()
                        .advancementMappings()
                        .single()
                        .value()
                        .displayData()
                )
            // Minecraft only creates an advancement tab when its root has a background.
            assertEquals("grounds:gui/settings_shortcut", display.backgroundTexture())
            assertTrue(display.flags() and 1 != 0)

            // Instance changes must not register another tab or lose the shortcut.
            EventDispatcher.call(PlayerSpawnEvent(player, instance, false))
            assertEquals(1, tab.viewers.size)
            EventDispatcher.call(PlayerDisconnectEvent(player))
            assertTrue(tab.viewers.isEmpty())
        } finally {
            module.stop()
        }
        assertEquals(null, MinecraftServer.getAdvancementManager().getTab("grounds:settings"))
    }

    @Test
    fun `advancement open packets are consumed and bridge close packets preserve the real dialog`() {
        MinecraftServer.init()
        val module = GroundsSettingsModule()
        val connection = RecordingConnection()
        val packets = connection.packets
        val player = Player(connection, GameProfile(UUID.randomUUID(), "ShortcutTest"))
        try {
            module.install(context())
            repeat(2) {
                val opened =
                    PlayerPacketEvent(
                        player,
                        ClientAdvancementTabPacket(AdvancementAction.OPENED_TAB, "grounds:settings"),
                    )
                EventDispatcher.call(opened)
                assertTrue(
                    opened.isCancelled,
                    "Settings must consume each advancement screen opening",
                )
                assertEquals(
                    it,
                    packets.filterIsInstance<CloseWindowPacket>().size,
                    "A non-current connection must not present a dialog",
                )
                val dialog =
                    SettingsDialog(
                        Component.text("Settings"),
                        Component.empty(),
                        300,
                        Component.text("Done"),
                        Key.key("grounds", "menu/close"),
                    )
                MinestomSettings.showOpening(player, dialog)
                assertEquals(it + 1, packets.filterIsInstance<CloseWindowPacket>().size)
                assertEquals<List<Class<*>>>(
                    listOf(
                        BundlePacket::class.java,
                        PingPacket::class.java,
                        CloseWindowPacket::class.java,
                        ShowDialogPacket::class.java,
                        BundlePacket::class.java,
                    ),
                    packets.takeLast(5).map { it.javaClass },
                    "Close and ShowDialog must be processed as one client bundle",
                )
                EventDispatcher.call(
                    PlayerPacketEvent(
                        player,
                        ClientPongPacket(packets.filterIsInstance<PingPacket>().last().id()),
                    )
                )
                val closed =
                    PlayerPacketEvent(
                        player,
                        ClientAdvancementTabPacket(AdvancementAction.CLOSED_SCREEN, null),
                    )
                EventDispatcher.call(closed)
                assertFalse(closed.isCancelled, "Closing the screen must not reopen Settings")
                val beforeUpdate = packets.filterIsInstance<CloseWindowPacket>().size
                MinestomSettings.show(player, dialog)
                assertEquals(
                    beforeUpdate,
                    packets.filterIsInstance<CloseWindowPacket>().size,
                    "Updating an existing dialog must keep its screen and cursor",
                )
            }
        } finally {
            module.stop()
        }
    }

    @Test
    fun `Escape while loading prevents a late dialog and a fresh shortcut can open again`() {
        MinecraftServer.init()
        val module = GroundsSettingsModule()
        val connection = RecordingConnection()
        val packets = connection.packets
        val player = Player(connection, GameProfile(UUID.randomUUID(), "ShortcutCancel"))
        val dialog =
            SettingsDialog(
                Component.text("Settings"),
                Component.empty(),
                300,
                Component.text("Done"),
                Key.key("grounds", "menu/close"),
            )
        try {
            module.install(context())
            fun press() =
                EventDispatcher.call(
                    PlayerPacketEvent(
                        player,
                        ClientAdvancementTabPacket(AdvancementAction.OPENED_TAB, "grounds:settings"),
                    )
                )
            press()
            EventDispatcher.call(
                PlayerPacketEvent(
                    player,
                    ClientAdvancementTabPacket(AdvancementAction.CLOSED_SCREEN, null),
                )
            )
            MinestomSettings.show(player, dialog)
            assertTrue(packets.isEmpty(), "A cancelled read must not show a late dialog")
            // Explicit commands must work after cancelling the keyboard shortcut too.
            MinecraftServer.getCommandManager().execute(player, "settings")
            MinestomSettings.show(player, dialog)
            assertEquals(1, packets.size)
            packets.clear()
            press()
            MinestomSettings.showOpening(player, dialog)
            assertEquals(5, packets.size)
            assertTrue(packets[1] is PingPacket)
            assertTrue(packets[2] is CloseWindowPacket)
        } finally {
            module.stop()
        }
    }

    @Test
    fun `a failed shortcut dismisses only its loading screen`() {
        MinecraftServer.init()
        val connection = RecordingConnection()
        val packets = connection.packets
        val player = Player(connection, GameProfile(UUID.randomUUID(), "ShortcutFailure"))
        MinestomSettings.beginShortcut(player)
        MinestomSettings.openFailed(player)
        assertEquals(1, packets.size)
        assertTrue(packets.single() is CloseWindowPacket)
        MinestomSettings.openFailed(player)
        assertEquals(1, packets.size, "An existing dialog must not close when another load fails")
    }

    private class RecordingConnection : PlayerConnection() {
        val packets = mutableListOf<SendablePacket>()

        override fun sendPacket(packet: SendablePacket) {
            packets += packet
        }

        override fun getRemoteAddress() = InetSocketAddress("127.0.0.1", 0)
    }

    private fun context(): GroundsServerContext =
        object : GroundsServerContext {
            override val serverType = ServerType.MINIGAME
            override val environment = RuntimeEnvironment.TEST
            override val services = DefaultServiceRegistry()

            override fun eventNode(name: String) = EventNode.all(name)

            override fun onShutdown(action: () -> Unit) {}
        }
}

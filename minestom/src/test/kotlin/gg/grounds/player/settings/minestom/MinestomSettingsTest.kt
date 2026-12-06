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
import kotlin.test.assertTrue
import net.kyori.adventure.key.Key
import net.kyori.adventure.nbt.api.BinaryTagHolder
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.minestom.server.MinecraftServer
import net.minestom.server.codec.Transcoder
import net.minestom.server.dialog.Dialog
import net.minestom.server.entity.Player
import net.minestom.server.event.EventDispatcher
import net.minestom.server.event.EventNode
import net.minestom.server.event.player.AsyncPlayerConfigurationEvent
import net.minestom.server.network.player.GameProfile
import net.minestom.server.network.player.PlayerConnection
import net.minestom.server.registry.RegistryTranscoder
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.Mockito.mock

class MinestomSettingsTest {
    @TempDir lateinit var temporary: Path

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

    private fun context(): GroundsServerContext =
        object : GroundsServerContext {
            override val serverType = ServerType.MINIGAME
            override val environment = RuntimeEnvironment.TEST
            override val services = DefaultServiceRegistry()

            override fun eventNode(name: String) = EventNode.all(name)

            override fun onShutdown(action: () -> Unit) {}
        }
}

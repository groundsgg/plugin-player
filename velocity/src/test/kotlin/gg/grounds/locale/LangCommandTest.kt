package gg.grounds.locale

import com.mojang.brigadier.CommandDispatcher
import com.sun.net.httpserver.HttpServer
import com.velocitypowered.api.command.CommandSource
import com.velocitypowered.api.event.Continuation
import com.velocitypowered.api.event.connection.DisconnectEvent
import com.velocitypowered.api.event.connection.PluginMessageEvent
import com.velocitypowered.api.proxy.Player
import com.velocitypowered.api.proxy.ServerConnection
import gg.grounds.i18n.LocaleResolver
import gg.grounds.i18n.Translations
import gg.grounds.locale.commands.LangCommand
import gg.grounds.locale.listener.LocaleConnectionListener
import gg.grounds.presence.PlayerPresenceService
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.slf4j.helpers.NOPLogger

class LangCommandTest {
    private val id = UUID.randomUUID()
    private var locale: Locale? = Locale.ENGLISH
    private var active = true
    private val received = mutableListOf<String>()
    private val cache = PlayerLocaleCache()
    private val presence = PlayerPresenceService()
    private val player =
        Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) {
            _,
            method,
            args ->
            when (method.name) {
                "getUniqueId" -> id
                "isActive" -> active
                "setEffectiveLocale" -> {
                    locale = args[0] as Locale?
                    null
                }
                "getEffectiveLocale" -> locale
                "sendMessage" -> {
                    received +=
                        PlainTextComponentSerializer.plainText()
                            .serialize(args.filterIsInstance<Component>().last())
                    null
                }
                else -> throw UnsupportedOperationException(method.name)
            }
        } as Player
    private val dispatcher = dispatcher()

    private fun dispatcher(
        executor: Executor = Executor { it.run() },
        reconcileLocale: (Player) -> Unit = {},
    ): CommandDispatcher<CommandSource> =
        CommandDispatcher<CommandSource>().apply {
            val messages =
                Translations.forBundle(
                    "gg.grounds.player.messages",
                    javaClass.classLoader,
                    localeResolver = LocaleResolver { locale ?: Locale.ENGLISH },
                )
            val command =
                LangCommand.create(
                    cache,
                    presence,
                    NOPLogger.NOP_LOGGER,
                    messages,
                    executor,
                    reconcileLocale,
                )
            root.addChild(command.node)
        }

    @Test
    fun `switching languages confirms the full name in the newly selected language`() {
        dispatcher.execute("lang DE", player)
        assertEquals(Locale.GERMAN, cache.get(id))
        assertTrue(received.last().contains("Du erhältst deine Nachrichten jetzt auf Deutsch."))
        dispatcher.execute("lang en", player)
        assertTrue(received.last().contains("You’ll now receive your messages in English."))
    }

    @Test
    fun `help and rejected input show native language names with usable commands`() {
        dispatcher.execute("lang", player)
        assertTrue(received.last().contains("Deutsch (/lang de)"))
        dispatcher.execute("lang xx", player)
        assertTrue(received.last().contains("English (/lang en)"))
        assertEquals(null, cache.get(id))
    }

    @Test
    fun aSingleCommittedBackendRefreshDuringTheManualPutIsReconciled() {
        reconcileDeferredBackendRefresh(
            expected = Locale.ENGLISH,
            status = 200,
            body = """{"locale":"en"}""",
        )
    }

    @Test
    fun unavailableReconciliationAfterSuccessfulPutKeepsTheManualChoice() {
        reconcileDeferredBackendRefresh(expected = Locale.FRENCH, status = 503, body = "")
    }

    private fun reconcileDeferredBackendRefresh(expected: Locale, status: Int, body: String) {
        val putStarted = CountDownLatch(1)
        val completePut = CountDownLatch(1)
        val stored = AtomicReference(200 to """{"locale":"de"}""")
        val reads = AtomicInteger()
        val reconciliation = AtomicReference<CompletableFuture<Unit>?>()
        Executors.newVirtualThreadPerTaskExecutor().use { workers ->
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.executor = workers
            server.createContext("/v1/players/$id/locale") { exchange ->
                exchange.use {
                    if (exchange.requestMethod == "PUT") {
                        stored.set(200 to """{"locale":"fr"}""")
                        putStarted.countDown()
                        check(completePut.await(5, TimeUnit.SECONDS))
                        exchange.sendResponseHeaders(204, -1)
                    } else {
                        reads.incrementAndGet()
                        val (readStatus, readBody) = stored.get()
                        val response = readBody.toByteArray()
                        if (response.isEmpty()) {
                            exchange.sendResponseHeaders(readStatus, -1)
                        } else {
                            exchange.sendResponseHeaders(readStatus, response.size.toLong())
                            exchange.responseBody.use { it.write(response) }
                        }
                    }
                }
            }
            server.start()
            try {
                presence.configure("http://127.0.0.1:${server.address.port}")
                Executors.newSingleThreadExecutor().use { writer ->
                    LocaleConnectionListener(cache, presence).use { listener ->
                        cache.completeWrite(checkNotNull(cache.choose(player, Locale.GERMAN)))
                        dispatcher(writer) { reconciliation.set(listener.refreshAfterWrite(it)) }
                            .execute("lang fr", player)
                        try {
                            assertTrue(putStarted.await(5, TimeUnit.SECONDS))
                            assertEquals(Locale.FRENCH, locale)
                            stored.set(status to body)
                            refreshFromBackend(listener)
                            assertEquals(0, reads.get())
                            assertEquals(Locale.FRENCH, cache.get(id))
                            assertEquals(Locale.FRENCH, locale)
                        } finally {
                            completePut.countDown()
                        }

                        writer.submit {}.get(5, TimeUnit.SECONDS)
                        checkNotNull(reconciliation.get()).get(5, TimeUnit.SECONDS)
                        assertEquals(expected, cache.get(id))
                        assertEquals(expected, locale)
                        assertEquals(1, reads.get())
                    }
                }
            } finally {
                completePut.countDown()
                presence.close()
                server.stop(0)
            }
        }
    }

    @Test
    fun acceptedQueuedWritePersistsAfterAnOrdinaryDisconnect() {
        val queuedWrite = AtomicReference<Runnable>()
        val putBody = AtomicReference<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/players/$id/locale") { exchange ->
            exchange.use {
                check(exchange.requestMethod == "PUT")
                putBody.set(exchange.requestBody.readAllBytes().decodeToString())
                exchange.sendResponseHeaders(204, -1)
            }
        }
        server.start()
        try {
            presence.configure("http://127.0.0.1:${server.address.port}")
            LocaleConnectionListener(cache, presence).use { listener ->
                dispatcher(Executor(queuedWrite::set)).execute("lang fr", player)
                assertEquals(Locale.FRENCH, cache.get(id))

                active = false
                listener.onDisconnect(
                    DisconnectEvent(player, DisconnectEvent.LoginStatus.SUCCESSFUL_LOGIN)
                )
                assertNull(cache.get(id))
                checkNotNull(queuedWrite.get()).run()

                assertEquals("""{"locale":"fr"}""", putBody.get())
                assertNull(cache.get(id))
            }
        } finally {
            presence.close()
            server.stop(0)
        }
    }

    @Test
    fun rejectedPersistenceKeepsTheSessionChoiceAndAllowsLaterRefresh() {
        dispatcher(Executor { throw RejectedExecutionException() }).execute("lang fr", player)

        assertEquals(Locale.FRENCH, cache.get(id))
        assertEquals(Locale.FRENCH, locale)
        checkNotNull(cache.beginRefresh(player))
    }

    private fun refreshFromBackend(listener: LocaleConnectionListener) {
        val backend =
            Proxy.newProxyInstance(
                ServerConnection::class.java.classLoader,
                arrayOf(ServerConnection::class.java),
            ) { _, method, _ ->
                check(method.name == "getPlayer")
                player
            } as ServerConnection
        val message =
            PluginMessageEvent(backend, player, LocaleConnectionListener.CHANNEL, byteArrayOf())
        val task = listener.onPluginMessage(message) ?: return
        val refreshed = CompletableFuture<Unit>()
        task.execute(
            object : Continuation {
                override fun resume() {
                    refreshed.complete(Unit)
                }

                override fun resumeWithException(exception: Throwable) {
                    refreshed.completeExceptionally(exception)
                }
            }
        )
        refreshed.get(5, TimeUnit.SECONDS)
    }
}

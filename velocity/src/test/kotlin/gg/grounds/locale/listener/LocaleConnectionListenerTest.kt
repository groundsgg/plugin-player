package gg.grounds.locale.listener

import com.sun.net.httpserver.HttpServer
import com.velocitypowered.api.event.Continuation
import com.velocitypowered.api.event.EventTask
import com.velocitypowered.api.event.connection.DisconnectEvent
import com.velocitypowered.api.event.connection.PluginMessageEvent
import com.velocitypowered.api.event.connection.PostLoginEvent
import com.velocitypowered.api.proxy.Player
import com.velocitypowered.api.proxy.ServerConnection
import gg.grounds.locale.PlayerLocaleCache
import gg.grounds.player.presence.HttpPlayerPresenceClient
import gg.grounds.presence.PlayerPresenceService
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LocaleConnectionListenerTest {
    @Test
    fun lateLocaleReadAfterDisconnectIsIgnored() {
        val playerId = UUID.randomUUID()
        val disconnected = TestPlayer(playerId)
        withHeldLocaleRead { cache, listener ->
            val read = listener.onPostLogin(PostLoginEvent(disconnected.player))
            runWhileReading(read) {
                disconnected.active = false
                listener.onDisconnect(disconnectEvent(disconnected.player))
            }
            assertNull(cache.get(playerId))
            assertNull(disconnected.effectiveLocale)
        }
    }

    @Test
    fun oldDisconnectCannotRemoveReconnectedLocale() {
        val playerId = UUID.randomUUID()
        val old = TestPlayer(playerId)
        val current = TestPlayer(playerId)
        val reads = AtomicInteger()
        withLocaleListener({ if (reads.getAndIncrement() == 0) "de" else "fr" }) { cache, listener
            ->
            runEventTask(listener.onPostLogin(PostLoginEvent(old.player)))
            old.active = false
            runEventTask(listener.onPostLogin(PostLoginEvent(current.player)))
            listener.onDisconnect(disconnectEvent(old.player))
            assertEquals(Locale.FRENCH, cache.get(playerId))
            assertEquals(Locale.FRENCH, current.effectiveLocale)
        }
    }

    @Test
    fun manualChoiceTakesPrecedenceOverAnInFlightRead() {
        val playerId = UUID.randomUUID()
        val connection = TestPlayer(playerId)
        withHeldLocaleRead { cache, listener ->
            val read = listener.onPostLogin(PostLoginEvent(connection.player))
            runWhileReading(read) { cache.choose(connection.player, Locale.FRENCH) }
            assertEquals(Locale.FRENCH, cache.get(playerId))
            assertEquals(Locale.FRENCH, connection.effectiveLocale)
        }
    }

    @Test
    fun backendRefreshClearsAnUnsupportedStoredLocale() {
        val connection = TestPlayer(UUID.randomUUID())
        val reads = AtomicInteger()
        withLocaleListener({ if (reads.getAndIncrement() == 0) "de" else "xx" }) { cache, listener
            ->
            runEventTask(listener.onPostLogin(PostLoginEvent(connection.player)))
            assertEquals(Locale.GERMAN, connection.effectiveLocale)

            runEventTask(listener.onPluginMessage(backendRefresh(connection.player)))

            assertNull(cache.get(connection.player.uniqueId))
            assertNull(connection.effectiveLocale)
        }
    }

    @Test
    fun localeReadAdmissionBoundsActiveAndQueuedWork() {
        val active = 1
        val pending = 1
        val ready = CountDownLatch(active)
        val release = CountDownLatch(1)
        val connections = List(active + pending + 1) { TestPlayer(UUID.randomUUID()) }
        withLocaleListener(
            locale = {
                ready.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                "de"
            },
            activeReads = active,
            pendingReads = pending,
        ) { cache, listener ->
            connections.forEach {
                cache.completeWrite(checkNotNull(cache.choose(it.player, Locale.FRENCH)))
            }
            val tasks = connections.map { listener.onPluginMessage(backendRefresh(it.player)) }
            try {
                assertTrue(ready.await(5, TimeUnit.SECONDS))
                assertEquals(active + pending, tasks.count { it != null })
                assertNull(tasks.last())
                assertEquals(Locale.FRENCH, cache.get(connections.last().player.uniqueId))
                assertEquals(Locale.FRENCH, connections.last().effectiveLocale)
            } finally {
                release.countDown()
            }
            tasks.take(active + pending).forEach(::runEventTask)
            assertEquals(Locale.GERMAN, connections[0].effectiveLocale)
            assertEquals(Locale.GERMAN, connections[1].effectiveLocale)
        }
    }

    @Test
    fun admissionDeadlineDiscardsActiveAndQueuedReads() {
        val active = TestPlayer(UUID.randomUUID())
        val queued = TestPlayer(UUID.randomUUID())
        val later = TestPlayer(UUID.randomUUID())
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val gets = AtomicInteger()
        val deadlines = LinkedBlockingQueue<CompletableFuture<*>>()
        withLocaleListener(
            locale = {
                if (gets.incrementAndGet() == 1) {
                    started.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                }
                "de"
            },
            activeReads = 1,
            pendingReads = 1,
            armTimeout = { result, _ -> deadlines.add(result) },
        ) { cache, listener ->
            cache.completeWrite(checkNotNull(cache.choose(active.player, Locale.FRENCH)))
            val activeRead = checkNotNull(listener.onPluginMessage(backendRefresh(active.player)))
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS))
                val queuedRead = checkNotNull(listener.onPostLogin(PostLoginEvent(queued.player)))
                repeat(2) {
                    checkNotNull(deadlines.poll()).completeExceptionally(TimeoutException())
                }
                runEventTask(activeRead)
                runEventTask(queuedRead)
                assertEquals(1, gets.get())
                assertEquals(Locale.FRENCH, active.effectiveLocale)
                assertNull(queued.effectiveLocale)
            } finally {
                release.countDown()
            }

            val laterRead = checkNotNull(listener.onPostLogin(PostLoginEvent(later.player)))
            runEventTask(laterRead)

            assertEquals(2, gets.get(), "the expired queued read never reached service-player")
            assertEquals(Locale.GERMAN, later.effectiveLocale)
            assertEquals(Locale.FRENCH, cache.get(active.player.uniqueId))
            assertEquals(Locale.FRENCH, active.effectiveLocale)
            assertNull(cache.get(queued.player.uniqueId))
        }
    }

    @Test
    fun deferredBackendNotificationsCoalesceIntoOneRead() {
        val connection = TestPlayer(UUID.randomUUID())
        val reads = AtomicInteger()
        withLocaleListener({
            reads.incrementAndGet()
            "en"
        }) { cache, listener ->
            val write = checkNotNull(cache.choose(connection.player, Locale.FRENCH))
            repeat(3) { assertNull(listener.onPluginMessage(backendRefresh(connection.player))) }
            assertEquals(0, reads.get())

            val owner = checkNotNull(cache.completeWrite(write, persisted = true))
            checkNotNull(listener.refreshAfterWrite(owner)).get(5, TimeUnit.SECONDS)

            assertEquals(1, reads.get())
            assertEquals(Locale.ENGLISH, connection.effectiveLocale)
            assertNull(cache.completeWrite(write, persisted = true))
        }
    }

    @Test
    fun failedWriteKeepsTheManualChoiceWithoutReplayingDeferredRefresh() {
        val connection = TestPlayer(UUID.randomUUID())
        val reads = AtomicInteger()
        withLocaleListener({
            reads.incrementAndGet()
            "de"
        }) { cache, listener ->
            val write = checkNotNull(cache.choose(connection.player, Locale.FRENCH))
            assertNull(listener.onPluginMessage(backendRefresh(connection.player)))

            assertNull(cache.completeWrite(write, persisted = false))
            assertEquals(0, reads.get())
            assertEquals(Locale.FRENCH, cache.get(connection.player.uniqueId))
            assertEquals(Locale.FRENCH, connection.effectiveLocale)

            runEventTask(checkNotNull(listener.onPluginMessage(backendRefresh(connection.player))))
            assertEquals(1, reads.get())
            assertEquals(Locale.GERMAN, connection.effectiveLocale)
        }
    }

    @Test
    fun confirmedEmptyBackendPreferenceRestoresTheClientLocale() {
        val connection = TestPlayer(UUID.randomUUID())
        withLocaleListener({ null }) { cache, listener ->
            cache.completeWrite(checkNotNull(cache.choose(connection.player, Locale.FRENCH)))
            assertEquals(Locale.FRENCH, connection.effectiveLocale)

            runEventTask(checkNotNull(listener.onPluginMessage(backendRefresh(connection.player))))

            assertNull(cache.get(connection.player.uniqueId))
            assertNull(connection.effectiveLocale)
        }
    }

    @Test
    fun partialBodiesReachPeerEofAtDeadlineAndAllFourReadersRecover() {
        withPeer { peer, cache, listener ->
            repeat(2) { wave ->
                val start = System.nanoTime()
                val players = List(4) { TestPlayer(UUID.randomUUID()) }
                val tasks =
                    players.map {
                        peer.hold(it.player.uniqueId)
                        if (wave == 0) {
                            checkNotNull(listener.onPostLogin(PostLoginEvent(it.player)))
                        } else {
                            cache.completeWrite(
                                checkNotNull(cache.choose(it.player, Locale.FRENCH))
                            )
                            checkNotNull(listener.onPluginMessage(backendRefresh(it.player)))
                        }
                    }
                assertEquals(players.map { it.player.uniqueId }.toSet(), peer.started(4))
                tasks.forEach(::runEventTask)
                val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
                assertTrue(elapsed < 2_750, "public continuation took $elapsed ms")
                assertEquals(
                    players.map { it.player.uniqueId }.toSet(),
                    peer.closed(4),
                    "peer EOF after deadline",
                )
                val expected = if (wave == 0) null else Locale.FRENCH
                assertTrue(players.all { it.effectiveLocale == expected })
            }
            val healthy = List(4) { TestPlayer(UUID.randomUUID()) }
            healthy
                .map { checkNotNull(listener.onPostLogin(PostLoginEvent(it.player))) }
                .forEach(::runEventTask)
            assertTrue(healthy.all { it.effectiveLocale == Locale.GERMAN })
            assertEquals(4, peer.peakHeld.get())
        }
    }

    @Test
    fun disconnectClosesOnlyTheOldConnectionsBodyAndCloseDrainsRemainingReads() {
        withPeer(budget = 30_000, active = 2) { peer, cache, listener ->
            val old = TestPlayer(UUID.randomUUID())
            val replacement = TestPlayer(old.player.uniqueId)
            val other = TestPlayer(UUID.randomUUID())
            val queued = TestPlayer(UUID.randomUUID())
            peer.hold(old.player.uniqueId)
            peer.hold(other.player.uniqueId)
            val oldTask = checkNotNull(listener.onPostLogin(PostLoginEvent(old.player)))
            val otherTask = checkNotNull(listener.onPostLogin(PostLoginEvent(other.player)))
            assertEquals(setOf(old.player.uniqueId, other.player.uniqueId), peer.started(2))
            val replacementTask =
                checkNotNull(listener.onPostLogin(PostLoginEvent(replacement.player)))
            old.active = false
            listener.onDisconnect(disconnectEvent(old.player))
            assertEquals(
                setOf(old.player.uniqueId),
                peer.closed(1),
                "disconnect must close the original exchange",
            )
            runEventTask(oldTask)
            runEventTask(replacementTask)
            assertEquals(Locale.GERMAN, cache.get(old.player.uniqueId))
            assertNull(old.effectiveLocale)
            peer.hold(queued.player.uniqueId)
            val activeAtClose = checkNotNull(listener.onPostLogin(PostLoginEvent(queued.player)))
            assertEquals(setOf(queued.player.uniqueId), peer.started(1))
            val pending = TestPlayer(UUID.randomUUID())
            val queuedAtClose = checkNotNull(listener.onPostLogin(PostLoginEvent(pending.player)))
            listener.close()
            listOf(activeAtClose, queuedAtClose, otherTask).forEach(::runEventTask)
            assertEquals(
                setOf(other.player.uniqueId, queued.player.uniqueId),
                peer.closed(2),
                "shutdown must close both bodies",
            )
            assertTrue(pending.player.uniqueId !in peer.requests)
            assertNull(queued.effectiveLocale)
        }
    }

    @Test
    fun tokenReturningAfterDeadlineCannotSendOrFreeItsWorkerEarly() {
        val firstToken = CountDownLatch(1)
        val releaseToken = CountDownLatch(1)
        val calls = AtomicInteger()
        withPeer(
            active = 1,
            budget = 500,
            token = {
                if (calls.incrementAndGet() == 1) {
                    firstToken.countDown()
                    while (true) {
                        try {
                            releaseToken.await()
                            break
                        } catch (_: InterruptedException) {}
                    }
                }
                "fixture"
            },
        ) { peer, _, listener ->
            val old = TestPlayer(UUID.randomUUID())
            val queued = TestPlayer(UUID.randomUUID())
            val later = TestPlayer(UUID.randomUUID())
            try {
                val read = checkNotNull(listener.onPostLogin(PostLoginEvent(old.player)))
                assertTrue(firstToken.await(5, TimeUnit.SECONDS))
                val expiry = checkNotNull(listener.onPostLogin(PostLoginEvent(queued.player)))
                runEventTask(read)
                runEventTask(expiry)
                assertEquals(1, calls.get(), "the worker still owns the token read")
            } finally {
                releaseToken.countDown()
            }
            runEventTask(checkNotNull(listener.onPostLogin(PostLoginEvent(later.player))))
            assertEquals(Locale.GERMAN, later.effectiveLocale)
            assertEquals(
                listOf(later.player.uniqueId),
                peer.requests.toList(),
                "only the live read may issue a GET",
            )
        }
    }

    @Test
    fun queuedPartialBodyGetsOnlyTheRemainingAdmissionBudget() {
        val firstToken = CountDownLatch(1)
        val releaseToken = CountDownLatch(1)
        val calls = AtomicInteger()
        withPeer(
            active = 1,
            budget = 2_000,
            token = {
                if (calls.incrementAndGet() == 1) {
                    firstToken.countDown()
                    check(releaseToken.await(5, TimeUnit.SECONDS))
                }
                null
            },
            armTimeout = { _, _ -> },
        ) { peer, _, listener ->
            val first = TestPlayer(UUID.randomUUID())
            val queued = TestPlayer(UUID.randomUUID())
            peer.hold(queued.player.uniqueId)
            val firstTask = checkNotNull(listener.onPostLogin(PostLoginEvent(first.player)))
            try {
                assertTrue(firstToken.await(3, TimeUnit.SECONDS))
                val start = System.nanoTime()
                val queuedTask = checkNotNull(listener.onPostLogin(PostLoginEvent(queued.player)))
                // Spend most of the queued request's budget before the worker becomes available.
                CompletableFuture.delayedExecutor(1_300, TimeUnit.MILLISECONDS).execute {
                    releaseToken.countDown()
                }
                assertEquals(setOf(queued.player.uniqueId), peer.started(1))
                runEventTask(queuedTask)
                assertEquals(setOf(queued.player.uniqueId), peer.closed(1))
                val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
                assertTrue(elapsedMillis < 2_750, "queued body ended after $elapsedMillis ms")
                runEventTask(firstTask)
                assertEquals(Locale.GERMAN, first.effectiveLocale)
                assertNull(queued.effectiveLocale)
            } finally {
                releaseToken.countDown()
            }
        }
    }

    private fun withPeer(
        active: Int = 4,
        budget: Long = 2_000,
        token: () -> String? = { null },
        armTimeout: (CompletableFuture<*>, Long) -> Unit = { result, remaining ->
            result.orTimeout(remaining, TimeUnit.NANOSECONDS)
        },
        test: (HeldLocalePeer, PlayerLocaleCache, LocaleConnectionListener) -> Unit,
    ) {
        val peer = HeldLocalePeer()
        PlayerPresenceService().use { presence ->
            // Supply a controllable projected-token reader to the production service.
            PlayerPresenceService::class.java.getDeclaredField("client").apply {
                isAccessible = true
                set(presence, HttpPlayerPresenceClient(peer.url, token))
            }
            val cache = PlayerLocaleCache()
            LocaleConnectionListener(
                    cache,
                    presence,
                    activeReads = active,
                    readBudgetMillis = budget,
                    armTimeout = armTimeout,
                )
                .use { listener -> peer.use { test(it, cache, listener) } }
        }
    }

    private fun backendRefresh(player: Player): PluginMessageEvent {
        val backend =
            Proxy.newProxyInstance(
                ServerConnection::class.java.classLoader,
                arrayOf(ServerConnection::class.java),
            ) { _, method, _ ->
                check(method.name == "getPlayer")
                player
            } as ServerConnection
        return PluginMessageEvent(backend, player, LocaleConnectionListener.CHANNEL, byteArrayOf())
    }

    private class HeldLocaleRead(
        private val requestStarted: CountDownLatch,
        private val sendResponse: CountDownLatch,
    ) {
        fun runWhileReading(task: EventTask?, action: () -> Unit) {
            Executors.newVirtualThreadPerTaskExecutor().use { workers ->
                val read = workers.submit { runEventTask(task) }
                try {
                    assertTrue(requestStarted.await(5, TimeUnit.SECONDS))
                    action()
                } finally {
                    sendResponse.countDown()
                }
                read.get(5, TimeUnit.SECONDS)
            }
        }
    }

    private fun withHeldLocaleRead(
        test: HeldLocaleRead.(PlayerLocaleCache, LocaleConnectionListener) -> Unit
    ) {
        val requestStarted = CountDownLatch(1)
        val sendResponse = CountDownLatch(1)
        withLocaleListener({
            requestStarted.countDown()
            check(sendResponse.await(5, TimeUnit.SECONDS))
            "de"
        }) { cache, listener ->
            HeldLocaleRead(requestStarted, sendResponse).test(cache, listener)
        }
    }

    private fun withLocaleListener(
        locale: () -> String?,
        activeReads: Int = 4,
        pendingReads: Int = 128,
        armTimeout: (CompletableFuture<*>, Long) -> Unit = { result, remaining ->
            result.orTimeout(remaining, TimeUnit.NANOSECONDS)
        },
        test: (PlayerLocaleCache, LocaleConnectionListener) -> Unit,
    ) {
        Executors.newVirtualThreadPerTaskExecutor().use { workers ->
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.executor = workers
            server.createContext("/") { exchange ->
                exchange.use {
                    check(exchange.requestURI.path.endsWith("/locale"))
                    val tag = locale()
                    val response =
                        (if (tag == null) """{"locale":null}""" else """{"locale":"$tag"}""")
                            .toByteArray()
                    exchange.sendResponseHeaders(200, response.size.toLong())
                    exchange.responseBody.use { body -> body.write(response) }
                }
            }
            server.start()
            try {
                PlayerPresenceService().use { presence ->
                    presence.configure("http://127.0.0.1:${server.address.port}")
                    val cache = PlayerLocaleCache()
                    LocaleConnectionListener(
                            cache,
                            presence,
                            activeReads,
                            pendingReads,
                            armTimeout = armTimeout,
                        )
                        .use { test(cache, it) }
                }
            } finally {
                server.stop(0)
            }
        }
    }

    private class TestPlayer(id: UUID) {
        var active = true
        var effectiveLocale: Locale? = null

        val player =
            Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) {
                _,
                method,
                args ->
                when (method.name) {
                    "getUniqueId" -> id
                    "isActive" -> active
                    "setEffectiveLocale" -> {
                        effectiveLocale = args[0] as Locale?
                        null
                    }
                    else -> throw UnsupportedOperationException(method.name)
                }
            } as Player
    }

    companion object {
        private fun disconnectEvent(player: Player) =
            DisconnectEvent(player, DisconnectEvent.LoginStatus.SUCCESSFUL_LOGIN)

        private fun runEventTask(task: EventTask?) {
            if (task == null) return
            val finished = CompletableFuture<Unit>()
            task.execute(
                object : Continuation {
                    override fun resume() {
                        finished.complete(Unit)
                    }

                    override fun resumeWithException(exception: Throwable) {
                        finished.completeExceptionally(exception)
                    }
                }
            )
            finished.get(5, TimeUnit.SECONDS)
        }
    }
}

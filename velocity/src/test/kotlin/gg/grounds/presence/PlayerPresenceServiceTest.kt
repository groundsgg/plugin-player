package gg.grounds.presence

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.velocitypowered.api.proxy.Player
import gg.grounds.player.presence.ExactPlayerLoginResult
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper

class PlayerPresenceServiceTest {
    @Test
    fun `a source connection can send only one outstanding transfer`() {
        val profile = UUID.randomUUID()
        val issued = AtomicInteger()
        val transferred = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val mapper = JsonMapper.builder().build()
        server.createContext("/") { exchange ->
            val body = mapper.readTree(exchange.requestBody.readAllBytes())
            val response =
                if (exchange.requestURI.path.endsWith("/transfer")) {
                    issued.incrementAndGet()
                    """{"token":"${"v".repeat(43)}","expiresAt":"${Instant.now().plusSeconds(15)}"}"""
                } else {
                    """{"playerId":"$profile","sessionId":"${body.get("sessionId").asString()}","leaseExpiresAt":"${Instant.now().plusSeconds(90)}"}"""
                }
            val bytes = response.toByteArray()
            exchange.sendResponseHeaders(201, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val player =
            Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) {
                proxy,
                method,
                args ->
                when (method.name) {
                    "getUniqueId" -> profile
                    "getUsername" -> "TransferProbe"
                    "isActive" -> true
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args?.get(0)
                    "storeCookie" -> null
                    "transferToHost" -> {
                        transferred.incrementAndGet()
                        null
                    }
                    else -> throw UnsupportedOperationException(method.name)
                }
            } as Player
        val presence = PlayerPresenceService()
        try {
            presence.configure("http://127.0.0.1:${server.address.port}")
            presence.claim(player, "source", "eu")
            val query = PlayerSessionQueryImpl(presence) { player }
            assertNotNull(query.currentSessionId(player))
            assertTrue(presence.transferToHost(player, "target.invalid", 25565))
            assertNull(query.currentSessionId(player))
            assertFalse(presence.transferToHost(player, "other.invalid", 25565))
            assertEquals(1, issued.get())
            assertEquals(1, transferred.get())
        } finally {
            presence.close()
            server.stop(0)
        }
    }

    @Test
    fun inactiveHandoffCleanupDoesNotBlockOtherSessions() {
        val playerId = UUID.randomUUID()
        val disconnected = player(playerId, active = false)
        val reconnected = player(playerId)
        val oldSessionId = UUID.randomUUID()
        val logoutStarted = CountDownLatch(1)
        val finishLogout = CountDownLatch(1)
        val deletedSession = AtomicReference<String>()
        val mapper = JsonMapper.builder().build()
        withPresenceServer({ exchange ->
            if (exchange.requestMethod == "DELETE") {
                deletedSession.set(exchange.requestURI.toString())
                logoutStarted.countDown()
                check(finishLogout.await(5, TimeUnit.SECONDS))
                exchange.sendResponseHeaders(204, -1)
            } else {
                acceptSession(exchange, mapper)
            }
        }) { presence ->
            Executors.newVirtualThreadPerTaskExecutor().use { workers ->
                val handoff =
                    workers.submit<ExactPlayerLoginResult> {
                        presence.consumeHandoff(disconnected, "fake-handoff", oldSessionId)
                    }
                try {
                    assertTrue(logoutStarted.await(5, TimeUnit.SECONDS))
                    val claim =
                        workers.submit<ExactPlayerLoginResult> {
                            presence.claim(reconnected, "target", "eu")
                        }
                    val result =
                        assertInstanceOf(
                            ExactPlayerLoginResult.Accepted::class.java,
                            claim.get(1, TimeUnit.SECONDS),
                        )
                    assertFalse(handoff.isDone, "the old cleanup must still be pending")
                    assertNull(presence.lease(disconnected))
                    assertEquals(result.session.sessionId, presence.lease(reconnected)?.sessionId)
                    assertNotEquals(oldSessionId, result.session.sessionId)
                } finally {
                    finishLogout.countDown()
                }
                assertInstanceOf(
                    ExactPlayerLoginResult.Accepted::class.java,
                    handoff.get(5, TimeUnit.SECONDS),
                )
                assertEquals(
                    "/v2/players/$playerId/session?sessionId=$oldSessionId",
                    deletedSession.get(),
                )
                assertNull(presence.lease(disconnected))
                assertNotNull(presence.lease(reconnected))
            }
        }
    }

    @Test
    fun lateClaimBodyAndExactDeleteCannotChangeTheReplacementConnection() {
        val id = UUID.randomUUID()
        val old = player(id)
        val replacement = player(id)
        val oldSession = AtomicReference<String>()
        val remote = AtomicReference<String>()
        val firstByte = CountDownLatch(1)
        val releaseBody = CountDownLatch(1)
        val releaseDelete = CountDownLatch(1)
        val deleteDone = CountDownLatch(1)
        val deleted = AtomicReference<String>()
        val mapper = JsonMapper.builder().build()
        withPresenceServer({ exchange ->
            if (exchange.requestMethod == "DELETE") {
                val exact = exchange.requestURI.query.substringAfter("sessionId=")
                deleted.set(exact)
                check(releaseDelete.await(5, TimeUnit.SECONDS))
                remote.updateAndGet { if (it == exact) null else it }
                exchange.sendResponseHeaders(204, -1)
                deleteDone.countDown()
            } else {
                val session =
                    mapper.readTree(exchange.requestBody.readAllBytes()).get("sessionId").asString()
                val body =
                    """{"sessionId":"$session","leaseExpiresAt":"2026-12-06T10:01:00Z"}"""
                        .toByteArray()
                remote.set(session)
                exchange.sendResponseHeaders(201, body.size.toLong())
                exchange.responseBody.use { out ->
                    if (oldSession.compareAndSet(null, session)) {
                        out.write(body, 0, 1)
                        out.flush()
                        firstByte.countDown()
                        check(releaseBody.await(5, TimeUnit.SECONDS))
                        runCatching { out.write(body, 1, body.size - 1) }
                    } else out.write(body)
                }
            }
        }) { presence ->
            Executors.newVirtualThreadPerTaskExecutor().use { workers ->
                val claim =
                    workers.submit<ExactPlayerLoginResult> { presence.claim(old, "old", "eu") }
                try {
                    assertTrue(firstByte.await(1, TimeUnit.SECONDS))
                    assertInstanceOf(
                        ExactPlayerLoginResult.Unavailable::class.java,
                        claim.get(2250, TimeUnit.MILLISECONDS),
                    )
                    assertNull(presence.lease(old))
                    val admitted =
                        assertInstanceOf(
                            ExactPlayerLoginResult.Accepted::class.java,
                            presence.claim(replacement, "new", "eu"),
                        )
                    releaseBody.countDown()
                    releaseDelete.countDown()
                    assertTrue(deleteDone.await(1, TimeUnit.SECONDS))
                    assertEquals(oldSession.get(), deleted.get())
                    assertEquals(admitted.session.sessionId.toString(), remote.get())
                    assertNull(presence.lease(old))
                    assertEquals(admitted.session.sessionId, presence.lease(replacement)?.sessionId)
                } finally {
                    releaseBody.countDown()
                    releaseDelete.countDown()
                }
            }
        }
    }

    @Test
    fun heartbeatConfirmationUsesAcknowledgedSessionMembership() {
        val mapper = JsonMapper.builder().build()
        withPresenceServer({ exchange -> acceptSession(exchange, mapper) }) { presence ->
            val initial = List(48) { player(UUID.randomUUID()) }
            initial.forEach { presence.claim(it, "target", "eu") }
            val snapshot = presence.leasesFor(initial)
            assertEquals(initial.size, snapshot.size)
            val superseded = snapshot.first()
            presence.remove(initial.first())
            val reconnected = player(superseded.playerId)
            presence.claim(reconnected, "target", "eu")
            val replacement = checkNotNull(presence.lease(reconnected))

            val acknowledged =
                snapshot.take(24) +
                    listOf(
                        snapshot[24].copy(playerId = snapshot[25].playerId),
                        snapshot[24].copy(sessionId = snapshot[25].sessionId),
                        snapshot[1],
                    )
            var traversals = 0
            val batch =
                object : AbstractCollection<PlayerPresenceService.ConnectionLease>() {
                    override val size = acknowledged.size

                    override fun iterator(): Iterator<PlayerPresenceService.ConnectionLease> {
                        traversals++
                        return acknowledged.iterator()
                    }
                }

            presence.confirmHeartbeat(batch, 90_000)
            assertEquals(replacement, presence.lease(reconnected))
            assertNull(presence.lease(initial.first()))
            initial.drop(1).forEachIndexed { index, connection ->
                val oldLease = snapshot[index + 1]
                val newLease = checkNotNull(presence.lease(connection))
                if (index + 1 < 24) {
                    assertEquals(oldLease.sessionId, newLease.sessionId)
                    assertTrue(newLease.leaseExpiresAtMillis > oldLease.leaseExpiresAtMillis)
                } else {
                    assertEquals(oldLease, newLease)
                }
            }
            assertEquals(1, traversals, "the acknowledged batch is consumed once")
        }
    }

    @Test
    fun currentSessionRequiresTheSelectedActiveConnectionAndItsUnexpiredOwnLease() {
        val profile = UUID.randomUUID()
        val old = player(profile)
        val next = player(profile)
        val current = AtomicReference(old)
        val requests = AtomicInteger()
        val mapper = JsonMapper.builder().build()
        withPresenceServer({ ex ->
            val expiresAt =
                if (requests.incrementAndGet() == 1) Instant.EPOCH
                else Instant.now().plusSeconds(90)
            acceptSession(ex, mapper, expiresAt)
        }) { presence ->
            val query = PlayerSessionQueryImpl(presence) { current.get() }
            presence.claim(old, "proxy-1", "eu")
            assertNull(query.currentSessionId(old), "fixture lease expired")
            presence.confirmHeartbeat(listOf(checkNotNull(presence.lease(old))), 90000)
            assertNull(
                query.currentSessionId(old),
                "unanchored legacy confirmation cannot extend exact authority",
            )
            presence.claim(old, "proxy-1", "eu")
            val first = checkNotNull(presence.lease(old))
            assertEquals(first.sessionId, query.currentSessionId(old))
            assertNull(query.currentSessionId(next))
            presence.claim(next, "proxy-1", "eu")
            val second = checkNotNull(presence.lease(next))
            current.set(next)
            assertNull(query.currentSessionId(old))
            assertEquals(second.sessionId, query.currentSessionId(next))
            presence.remove(old)
            assertEquals(second.sessionId, query.currentSessionId(next))
            assertNull(query.currentSessionId(net.kyori.adventure.audience.Audience.empty()))
            assertEquals(3, requests.get())
        }
    }

    private fun player(id: UUID, active: Boolean = true): Player =
        Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) {
            _,
            method,
            _ ->
            when (method.name) {
                "getUniqueId" -> id
                "getUsername" -> "SessionProbe"
                "isActive" -> active
                else -> throw UnsupportedOperationException(method.name)
            }
        } as Player

    private fun acceptSession(
        exchange: HttpExchange,
        mapper: JsonMapper,
        expiresAt: Instant = Instant.EPOCH,
    ) {
        val body = mapper.readTree(exchange.requestBody.readAllBytes())
        val response =
            mapper.writeValueAsBytes(
                mapOf(
                    "playerId" to body.get("playerId").asString(),
                    "sessionId" to body.get("sessionId").asString(),
                    "leaseExpiresAt" to expiresAt.toString(),
                )
            )
        exchange.responseHeaders.add("Connection", "close")
        exchange.sendResponseHeaders(201, response.size.toLong())
        exchange.responseBody.use { it.write(response) }
    }

    private fun withPresenceServer(
        handle: (HttpExchange) -> Unit,
        test: (PlayerPresenceService) -> Unit,
    ) {
        Executors.newVirtualThreadPerTaskExecutor().use { workers ->
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.executor = workers
            server.createContext("/") { exchange -> exchange.use(handle) }
            server.start()
            try {
                PlayerPresenceService().use { presence ->
                    presence.configure("http://127.0.0.1:${server.address.port}")
                    test(presence)
                }
            } finally {
                server.stop(0)
            }
        }
    }
}

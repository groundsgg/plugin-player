package gg.grounds.presence

import com.sun.net.httpserver.HttpServer
import com.velocitypowered.api.proxy.Player
import com.velocitypowered.api.proxy.ProxyServer
import com.velocitypowered.api.scheduler.ScheduledTask
import com.velocitypowered.api.scheduler.Scheduler
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import tools.jackson.databind.json.JsonMapper

class PlayerHeartbeatSchedulerTest {
    @Test
    fun slowHeartbeatAcknowledgementCannotExtendTheServerGrantedLeaseAfterAnOutage() {
        val id = UUID.randomUUID()
        val mapper = JsonMapper.builder().build()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val expiry = AtomicLong()
        val beats = AtomicInteger()
        server.createContext("/") { exchange ->
            exchange.use { ex ->
                val body = mapper.readTree(ex.requestBody.readAllBytes())
                val heartbeat = ex.requestURI.path.endsWith("/heartbeats")
                expiry.set(System.currentTimeMillis() + 450)
                val response =
                    if (heartbeat) {
                            if (beats.incrementAndGet() == 2) Thread.sleep(600)
                            """{"updated":1,"missing":0}"""
                        } else {
                            """{"playerId":"$id","sessionId":"${body.get("sessionId").asString()}","leaseExpiresAt":"${Instant.ofEpochMilli(expiry.get())}"}"""
                        }
                        .toByteArray()
                ex.sendResponseHeaders(if (heartbeat) 200 else 201, response.size.toLong())
                ex.responseBody.write(response)
            }
        }
        server.start()
        try {
            PlayerPresenceService().use { presence ->
                presence.configure("127.0.0.1:${server.address.port}")
                val player =
                    stub(Player::class.java) { _, method, _ ->
                        when (method.name) {
                            "getUniqueId" -> id
                            "getUsername" -> "Probe"
                            "isActive" -> true
                            else -> error(method.name)
                        }
                    }
                presence.claim(player, "west", "eu")
                val query = PlayerSessionQueryImpl(presence) { player }
                assertTrue(query.currentSessionId(player) != null)
                lateinit var tick: Runnable
                val builder =
                    stub(Scheduler.TaskBuilder::class.java) { self, method, _ ->
                        when (method.name) {
                            "repeat" -> self
                            "schedule" -> stub(ScheduledTask::class.java) { _, _, _ -> null }
                            else -> error(method.name)
                        }
                    }
                val scheduler =
                    stub(Scheduler::class.java) { _, _, args ->
                        tick = args!![1] as Runnable
                        builder
                    }
                val proxy =
                    stub(ProxyServer::class.java) { _, method, _ ->
                        when (method.name) {
                            "getScheduler" -> scheduler
                            "getAllPlayers" -> listOf(player)
                            else -> error(method.name)
                        }
                    }
                PlayerHeartbeatScheduler(this, proxy, LoggerFactory.getLogger(javaClass), presence)
                    .start()
                val initialExpiry = expiry.get()
                Thread.sleep(100)
                tick.run()
                val renewedExpiry = checkNotNull(presence.lease(player)).leaseExpiresAtMillis
                assertTrue(renewedExpiry > initialExpiry)
                assertTrue(renewedExpiry <= expiry.get())
                assertTrue(query.currentSessionId(player) != null)
                tick.run()
                assertTrue(System.currentTimeMillis() >= expiry.get())
                assertNull(query.currentSessionId(player))
                assertTrue(
                    checkNotNull(presence.lease(player)).leaseExpiresAtMillis <= expiry.get()
                )
            }
        } finally {
            server.stop(0)
        }
    }

    private fun <T> stub(type: Class<T>, handle: InvocationHandler): T =
        type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type), handle))

    @Test
    fun resolveHeartbeatIntervalUsesDefaultsWhenUnset() {
        val result = PlayerHeartbeatScheduler.resolveHeartbeatIntervalSeconds(null, null)

        assertEquals(30, result.configuredIntervalSeconds)
        assertEquals(30, result.effectiveIntervalSeconds)
        assertEquals(90, result.sessionTtlSeconds)
        assertEquals(30, result.maxIntervalSeconds)
        assertFalse(result.wasClamped)
    }

    @Test
    fun resolveHeartbeatIntervalClampsWhenAboveSafeMaximum() {
        val result = PlayerHeartbeatScheduler.resolveHeartbeatIntervalSeconds("60", "90s")

        assertEquals(60, result.configuredIntervalSeconds)
        assertEquals(30, result.effectiveIntervalSeconds)
        assertEquals(90, result.sessionTtlSeconds)
        assertEquals(30, result.maxIntervalSeconds)
        assertTrue(result.wasClamped)
    }

    @Test
    fun resolveHeartbeatIntervalDoesNotClampWhenWithinSafeMaximum() {
        val result = PlayerHeartbeatScheduler.resolveHeartbeatIntervalSeconds("20", "90s")

        assertEquals(20, result.configuredIntervalSeconds)
        assertEquals(20, result.effectiveIntervalSeconds)
        assertEquals(90, result.sessionTtlSeconds)
        assertEquals(30, result.maxIntervalSeconds)
        assertFalse(result.wasClamped)
    }

    @Test
    fun resolveHeartbeatIntervalParsesMinuteTtl() {
        val result = PlayerHeartbeatScheduler.resolveHeartbeatIntervalSeconds("90", "6m")

        assertEquals(90, result.configuredIntervalSeconds)
        assertEquals(90, result.effectiveIntervalSeconds)
        assertEquals(360, result.sessionTtlSeconds)
        assertEquals(120, result.maxIntervalSeconds)
        assertFalse(result.wasClamped)
    }

    @Test
    fun resolveHeartbeatIntervalFallsBackForInvalidValues() {
        val result = PlayerHeartbeatScheduler.resolveHeartbeatIntervalSeconds("-5", "oops")

        assertEquals(30, result.configuredIntervalSeconds)
        assertEquals(30, result.effectiveIntervalSeconds)
        assertEquals(90, result.sessionTtlSeconds)
        assertEquals(30, result.maxIntervalSeconds)
        assertFalse(result.wasClamped)
    }
}

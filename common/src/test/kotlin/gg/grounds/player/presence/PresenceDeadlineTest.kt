package gg.grounds.player.presence

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class PresenceDeadlineTest {
    private val player = UUID.randomUUID()

    @Test
    fun partialClaimExpiresAndExactCleanupCannotRemoveItsReplacement() {
        Peer().use { peer ->
            HttpPlayerPresenceClient(peer.url, { null }, HttpClient.newHttpClient()).use { client ->
                try {
                    val old = UUID.randomUUID()
                    val next = UUID.randomUUID()
                    val claim =
                        CompletableFuture.supplyAsync {
                            client.claimExactSession(player, old, "name", "proxy", "eu")
                        }
                    val held = peer.next()
                    assertTrue(held.body.contains("\"sessionId\":\"$old\""))
                    val oldBody = """{"sessionId":"$old","leaseExpiresAt":"2026-12-06T10:01:00Z"}"""
                    held.partial(201, oldBody.length)
                    assertInstanceOf(
                        ExactPlayerLoginResult.Unavailable::class.java,
                        claim.get(2250, TimeUnit.MILLISECONDS),
                    )
                    held.awaitEof()

                    val replacement =
                        CompletableFuture.supplyAsync {
                            client.claimExactSession(player, next, "name", "other", "eu")
                        }
                    val first = peer.next()
                    val cleanup = if (first.path.contains("sessionId=")) first else null
                    cleanup?.reply(204, "")
                    val newClaim = if (cleanup != null) peer.next() else first
                    assertTrue(newClaim.body.contains("\"sessionId\":\"$next\""))
                    val lease = """{"sessionId":"$next","leaseExpiresAt":"2026-12-06T10:01:00Z"}"""
                    newClaim.reply(201, lease)
                    assertEquals(
                        next,
                        (replacement.get(1, TimeUnit.SECONDS) as ExactPlayerLoginResult.Accepted)
                            .session
                            .sessionId,
                    )
                    val exactDelete = cleanup ?: peer.next()
                    assertEquals("/v2/players/$player/session?sessionId=$old", exactDelete.path)
                    if (cleanup == null) exactDelete.reply(204, "")
                    runCatching {
                        held.socket.getOutputStream().write(oldBody.drop(1).toByteArray())
                    }
                    assertInstanceOf(ExactPlayerLoginResult.Unavailable::class.java, claim.get())
                } finally {
                    peer.close()
                }
            }
        }
    }

    @Test
    fun interruptedHeartbeatCancelsOnlyItsBodyAndSharedClientCanRecoverAcrossWaves() {
        Peer().use { peer ->
            HttpPlayerPresenceClient(peer.url, { null }).use { client ->
                try {
                    repeat(3) {
                        val result = CompletableFuture<PlayerHeartbeatResult>()
                        val caller =
                            Thread.startVirtualThread {
                                result.complete(
                                    client.heartbeatExactSessions(
                                        listOf(player to UUID.randomUUID())
                                    )
                                )
                            }
                        val held = peer.next()
                        held.partial(200)
                        val healthy = CompletableFuture.supplyAsync { client.getRegion(player) }
                        val region = peer.next()
                        caller.interrupt()
                        assertFalse(result.get(1, TimeUnit.SECONDS).success)
                        held.awaitEof()
                        region.reply(200, """{"region":"eu"}""")
                        assertEquals("eu", healthy.get(1, TimeUnit.SECONDS))
                    }
                } finally {
                    peer.close()
                }
            }
        }
    }

    @Test
    fun closeEndsAnOpenBodyAndRejectsFutureWork() {
        Peer().use { peer ->
            val client = HttpPlayerPresenceClient(peer.url, { null })
            val result =
                CompletableFuture.supplyAsync { client.issueHandoff(player, UUID.randomUUID()) }
            val handoff = peer.next()
            handoff.partial(201)
            val closing = CompletableFuture.runAsync(client::close)
            try {
                assertNull(result.get(1, TimeUnit.SECONDS))
                handoff.awaitEof()
                closing.get(1, TimeUnit.SECONDS)
                assertFalse(client.setLocale(player, "de"))
            } finally {
                handoff.socket.close()
            }
        }
    }

    @Test
    fun expiredQueueAndUninterruptibleTokenKeepPhysicalSlotsAndNeverSendOldRequests() {
        Peer().use { peer ->
            val slots = 16
            val entered = CountDownLatch(slots)
            val gate = CountDownLatch(1)
            val tokens = AtomicInteger()
            val workers = ConcurrentHashMap.newKeySet<Thread>()
            val client =
                HttpPlayerPresenceClient(
                    peer.url,
                    {
                        workers.add(Thread.currentThread())
                        tokens.incrementAndGet()
                        entered.countDown()
                        while (gate.count > 0) {
                            try {
                                gate.await()
                            } catch (_: InterruptedException) {}
                        }
                        null
                    },
                )
            try {
                Executors.newVirtualThreadPerTaskExecutor().use { callers ->
                    try {
                        val wave =
                            List(slots) {
                                callers.submit<Boolean> {
                                    client.setLocale(UUID.randomUUID(), "de")
                                }
                            }
                        assertTrue(entered.await(1, TimeUnit.SECONDS))
                        val queued = callers.submit<Boolean> { client.setRegion(player, "eu") }
                        (wave + queued).forEach { assertFalse(it.get(2250, TimeUnit.MILLISECONDS)) }
                        assertEquals(slots, tokens.get())
                        val next = callers.submit<Boolean> { client.setRegion(player, "us") }
                        gate.countDown()
                        val write = peer.next()
                        assertEquals("/v1/players/$player/region", write.path)
                        assertTrue(write.body.contains("us"))
                        write.reply(204, "")
                        assertTrue(next.get(1, TimeUnit.SECONDS))
                        assertEquals(slots, workers.size)
                        assertEquals(slots + 1, tokens.get())
                    } finally {
                        gate.countDown()
                        peer.close()
                    }
                }
            } finally {
                client.close()
            }
        }
    }

    @Test
    fun completeMalformedHeartbeatCannotConfirmRenewal() {
        Peer().use { peer ->
            HttpPlayerPresenceClient(peer.url, { null }).use { client ->
                val result =
                    CompletableFuture.supplyAsync {
                        client.heartbeatExactSessions(listOf(player to UUID.randomUUID()))
                    }
                peer.next().reply(200, "{")
                assertFalse(result.get(1, TimeUnit.SECONDS).success)
            }
        }
    }

    @Test
    fun partialNotFoundCannotConfirmAnExactLogout() {
        Peer().use { peer ->
            HttpPlayerPresenceClient(peer.url, { null }).use { client ->
                val session = UUID.randomUUID()
                val unknown =
                    CompletableFuture.supplyAsync { client.logoutExactSession(player, session) }
                val held = peer.next()
                held.partial(404)
                assertInstanceOf(
                    PlayerLogoutResult.Failed::class.java,
                    unknown.get(2250, TimeUnit.MILLISECONDS),
                )
                held.awaitEof()
                val confirmed =
                    CompletableFuture.supplyAsync { client.logoutExactSession(player, session) }
                peer.next().reply(404, """{"code":"not_found"}""")
                assertEquals(PlayerLogoutResult.NotFound, confirmed.get(1, TimeUnit.SECONDS))
            }
        }
    }

    @Test
    fun repeatedHeaderAndBodyStallsCloseAllSocketsBeforeHealthyRecovery() {
        Peer().use { peer ->
            PresenceHttpTransport(HttpClient.newHttpClient(), 4, 4).use { transport ->
                Executors.newVirtualThreadPerTaskExecutor().use { callers ->
                    val physical = ConcurrentHashMap.newKeySet<Thread>()
                    fun wave() =
                        List(4) {
                            callers.submit<HttpResponse<String>?> {
                                transport.send(PresenceDeadline(Duration.ofMillis(750))) {
                                    physical.add(Thread.currentThread())
                                    HttpRequest.newBuilder(URI.create(peer.url))
                                }
                            }
                        }
                    repeat(2) {
                        val pending = wave()
                        val sockets = List(4) { peer.next() }
                        sockets.take(2).forEach { it.partial(200) }
                        pending.forEach { assertNull(it.get(1250, TimeUnit.MILLISECONDS)) }
                        sockets.forEach { it.awaitEof() }
                    }
                    val healthy = wave()
                    repeat(4) { peer.next().reply(200, "healthy") }
                    healthy.forEach { assertEquals("healthy", it.get(1, TimeUnit.SECONDS)?.body()) }
                    assertEquals(4, physical.size)
                }
            }
        }
    }

    @Test
    fun injectedDriverThatDeclinesCancellationKeepsItsWorkerUntilCompletion() {
        val entered = CountDownLatch(1)
        val starts = AtomicInteger()
        val stuck =
            object : CompletableFuture<HttpResponse<String>>() {
                override fun cancel(mayInterruptIfRunning: Boolean) = false
            }
        val driver =
            object : HttpClient() {
                @Suppress("UNCHECKED_CAST")
                override fun <T> sendAsync(
                    request: HttpRequest,
                    handler: HttpResponse.BodyHandler<T>,
                ): CompletableFuture<HttpResponse<T>> {
                    starts.incrementAndGet()
                    entered.countDown()
                    return stuck as CompletableFuture<HttpResponse<T>>
                }

                override fun <T> sendAsync(
                    request: HttpRequest,
                    handler: HttpResponse.BodyHandler<T>,
                    pushes: HttpResponse.PushPromiseHandler<T>,
                ) = sendAsync(request, handler)

                override fun <T> send(
                    request: HttpRequest,
                    handler: HttpResponse.BodyHandler<T>,
                ): HttpResponse<T> = error("synchronous send")

                override fun cookieHandler() = error("unused")

                override fun connectTimeout() = error("unused")

                override fun followRedirects() = error("unused")

                override fun proxy() = error("unused")

                override fun sslContext() = error("unused")

                override fun sslParameters() = error("unused")

                override fun authenticator() = error("unused")

                override fun version() = error("unused")

                override fun executor() = error("unused")
            }
        PresenceHttpTransport(driver, 1, 1).use { transport ->
            fun send() =
                transport.send(PresenceDeadline(Duration.ofMillis(200))) {
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1/"))
                }
            try {
                val first = CompletableFuture.supplyAsync { send() }
                assertTrue(entered.await(1, TimeUnit.SECONDS))
                assertNull(first.get(500, TimeUnit.MILLISECONDS))
                assertNull(send())
                assertEquals(1, starts.get())
            } finally {
                stuck.completeExceptionally(IllegalStateException("driver stopped"))
            }
            assertNull(send())
            assertEquals(2, starts.get())
        }
    }

    private class Peer : AutoCloseable {
        private val server = ServerSocket(0, 64, InetAddress.getLoopbackAddress())
        val url = "http://127.0.0.1:${server.localPort}"
        private val requests = LinkedBlockingQueue<Request>()
        private val sockets = ConcurrentHashMap.newKeySet<Socket>()
        private val acceptor =
            Thread.startVirtualThread {
                try {
                    while (!server.isClosed) {
                        val socket = server.accept()
                        sockets.add(socket)
                        Thread.startVirtualThread {
                            val input = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                            val path = input.readLine().split(" ")[1]
                            var length = 0
                            while (true) {
                                val line = input.readLine()
                                if (line.isNullOrEmpty()) break
                                if (line.startsWith("Content-Length:", true))
                                    length = line.substringAfter(':').trim().toInt()
                            }
                            val body = buildString {
                                repeat(length) { append(input.read().toChar()) }
                            }
                            requests.put(Request(path, body, socket))
                        }
                    }
                } catch (e: SocketException) {
                    if (!server.isClosed) throw e
                }
            }

        fun next(): Request =
            requireNotNull(requests.poll(3, TimeUnit.SECONDS)) { "missing HTTP request" }

        class Request(val path: String, val body: String, val socket: Socket) {
            fun partial(status: Int, length: Int = 256) = write(status, length, "{")

            fun reply(status: Int, json: String) = write(status, json.length, json)

            private fun write(status: Int, length: Int, body: String) {
                val output = socket.getOutputStream()
                output.write(
                    "HTTP/1.1 $status Response\r\nContent-Type: application/json\r\nContent-Length: $length\r\nConnection: close\r\n\r\n$body"
                        .toByteArray()
                )
                output.flush()
            }

            fun awaitEof() {
                socket.soTimeout = 1000
                try {
                    assertEquals(-1, socket.getInputStream().read())
                } catch (_: SocketException) {}
            }
        }

        override fun close() {
            server.close()
            acceptor.join()
            sockets.forEach(Socket::close)
        }
    }
}

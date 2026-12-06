package gg.grounds.presence

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import gg.grounds.proxy.api.*
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.ValueLayout
import java.net.InetSocketAddress
import java.time.Duration
import java.util.UUID
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import tools.jackson.databind.json.JsonMapper

class ResolvedSessionClientTest {
    private val id = UUID.randomUUID()
    private val lease = UUID.randomUUID()
    private val mapper = JsonMapper.builder().build()

    private fun row(
        profile: UUID = id,
        proxy: String = "proxy-west",
        session: UUID? = lease,
    ): String =
        mapper.writeValueAsString(
            mapOf(
                "playerId" to profile,
                "playerName" to "Robin",
                "proxyId" to proxy,
                "sessionId" to session,
                "connectedAt" to "2026-01-02T03:04:05Z",
                "serverName" to null,
                "region" to null,
            )
        )

    @Test
    fun failedCompletionStartRejectsWithoutLosingPermitsOrOtherAcceptedReads() {
        val failStart = AtomicBoolean(true)
        val firstFailure = CountDownLatch(1)
        val starts = AtomicInteger()
        val completionThreads = ThreadFactory { task ->
            if (failStart.get()) {
                starts.incrementAndGet()
                firstFailure.countDown()
                throw OutOfMemoryError("injected native thread provisioning failure")
            }
            Thread.ofPlatform().daemon().unstarted(task)
        }
        val requests = AtomicInteger()
        val release = CountDownLatch(1)
        val active = CountDownLatch(1)
        val block = AtomicBoolean()
        serve({ ex -> respond(ex, 200, row()) }) { base ->
            SessionReadTransport(
                    {
                        requests.incrementAndGet()
                        if (block.get()) {
                            active.countDown()
                            release.await()
                        }
                        null
                    },
                    Duration.ofSeconds(10),
                    Duration.ofSeconds(2),
                    completionThreads = completionThreads,
                )
                .use { client ->
                    fun get() =
                        client
                            .submit({
                                java.net.http.HttpRequest.newBuilder(java.net.URI.create(base))
                                    .GET()
                            }) {
                                SessionRead.Success(it.statusCode())
                            }
                            .toCompletableFuture()
                    try {
                        val first = get()
                        assertTrue(firstFailure.await(2, TimeUnit.SECONDS))
                        assertEquals(SessionRead.Unavailable, first.getNow(null))
                        repeat(131) { assertEquals(SessionRead.Unavailable, get().getNow(null)) }
                        assertEquals(132, starts.get())
                        assertEquals(0, requests.get())
                        failStart.set(false)
                        assertEquals(SessionRead.Success(200), get().get(2, TimeUnit.SECONDS))
                        block.set(true)
                        val held = get()
                        assertTrue(active.await(2, TimeUnit.SECONDS))
                        val another = get()
                        failStart.set(true)
                        val attempts = starts.get()
                        val extra = List(2) { get() }
                        assertTrue(
                            starts.get() > attempts,
                            "a new reservation failed with other reads already active",
                        )
                        assertTrue(extra.any { it.getNow(null) == SessionRead.Unavailable })
                        client.close()
                        (listOf(held, another) + extra).forEach {
                            assertEquals(SessionRead.Unavailable, it.get(1, TimeUnit.SECONDS))
                        }
                    } finally {
                        release.countDown()
                    }
                }
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "GROUNDS_TEST_PINNED_CALLBACKS", matches = "true")
    fun acceptedResultsCompleteWhileBothJvmCarriersAreInNativeCalls() {
        assertEquals(2, Runtime.getRuntime().availableProcessors())
        val linker = Linker.nativeLinker()
        val sleep =
            linker.downcallHandle(
                linker.defaultLookup().find("sleep").orElseThrow(),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
            )
        val pinned = CountDownLatch(2)
        val blockers =
            List(2) {
                Thread.startVirtualThread {
                    pinned.countDown()
                    check((sleep.invokeExact(5) as Int) == 0)
                }
            }
        try {
            assertTrue(pinned.await(2, TimeUnit.SECONDS))
            val release = CountDownLatch(1)
            ResolvedSessionClient(
                    "localhost:0",
                    {
                        release.await()
                        null
                    },
                    Duration.ofMillis(250),
                )
                .use { client ->
                    try {
                        assertEquals(
                            SessionRead.Unavailable,
                            client.resolveSession(id).toCompletableFuture().get(1, TimeUnit.SECONDS),
                        )
                        val accepted = client.resolveSession(id).toCompletableFuture()
                        client.close()
                        assertEquals(SessionRead.Unavailable, accepted.get(1, TimeUnit.SECONDS))
                    } finally {
                        release.countDown()
                    }
                }
            assertTrue(blockers.all { it.isAlive })
        } finally {
            blockers.forEach { it.join() }
        }
    }

    @Test
    fun remoteReadsCarryCanonicalTargetAndUseOnePostForTheEntireBatch() {
        val requests = CopyOnWriteArrayList<String>()
        val ids = List(512) { UUID.randomUUID() }
        val payload = AtomicReference("")
        serve({ ex ->
            assertEquals("Bearer test-token", ex.requestHeaders.getFirst("Authorization"))
            requests.add(ex.requestMethod + " " + ex.requestURI)
            if (ex.requestMethod == "POST") {
                payload.set(ex.requestBody.readAllBytes().decodeToString())
                respond(
                    ex,
                    200,
                    """{"sessions":[${row(ids[0])},${row(ids[1], "proxy-east")},${row(ids[2], session = null)}]}""",
                )
            } else respond(ex, 200, row())
        }) { base ->
            ResolvedSessionClient(base, { "test-token" }).use { client ->
                val expected = ResolvedPlayerTarget(id, "Robin", "proxy-west", lease)
                val byName = client.resolveSessionByName("robin").await()
                val byId = client.resolveSession(id).await()
                assertEquals(expected, (byName as SessionRead.Success).value?.targetOrNull())
                assertEquals(byName, byId)
                assertEquals(SessionRead.Invalid, client.lookupSessions(List(513) { id }).await())
                assertEquals(
                    SessionRead.Success(emptyMap<UUID, NetworkPlayerSession>()),
                    client.lookupSessions(emptyList()).await(),
                )
                val result =
                    client.lookupSessions(listOf(ids[0]) + ids.take(511)).await()
                        as SessionRead.Success
                assertEquals(ids.take(3), result.value.keys.toList())
                assertEquals("proxy-east", result.value[ids[1]]?.targetOrNull()?.proxyId)
                assertNull(result.value.getValue(ids[2]).targetOrNull())
                assertFalse(result.value.containsKey(ids[3]))
                assertEquals(
                    ids.take(511).map(UUID::toString),
                    mapper.readTree(payload.get()).get("playerIds").toList().map { it.asString() },
                )
                assertEquals(
                    listOf(
                        "GET /v2/players/sessions?name=robin",
                        "GET /v2/players/$id/session",
                        "POST /v2/players/sessions/lookup",
                    ),
                    requests,
                )
            }
        }
    }

    @Test
    fun onlyACompleteCorrelatedDocumentCanConfirmPresenceOrAbsence() {
        val reply = AtomicReference(200 to row())
        serve({ ex ->
            val (status, body) = reply.get()
            respond(ex, status, body)
        }) { base ->
            ResolvedSessionClient(base).use { client ->
                fun problem(status: Int, code: String) =
                    status to """{"status":$status,"code":"$code","title":"lookup","detail":null}"""
                reply.set(problem(404, "not_found"))
                assertEquals(SessionRead.Success(null), client.resolveSession(id).await())
                reply.set(problem(409, "ambiguous_name"))
                assertEquals(SessionRead.Ambiguous, client.resolveSessionByName("robin").await())
                assertEquals(SessionRead.Unavailable, client.resolveSession(id).await())
                reply.set(problem(400, "invalid_request"))
                assertEquals(SessionRead.Invalid, client.resolveSession(id).await())
                for (error in
                    listOf(
                        404 to "<html>missing route</html>",
                        503 to "",
                        404 to """{"status":404,"code":"other"}""",
                    )) {
                    reply.set(error)
                    assertEquals(SessionRead.Unavailable, client.resolveSession(id).await())
                }
                for (bad in
                    listOf(
                        row(UUID.randomUUID()),
                        row().dropLast(2),
                        row() + "{}",
                        row().replace("\"$lease\"", "123"),
                        row().replace("\"sessionId\":", "\"other\":"),
                        "".padEnd(512 * 1024, ' ') + row(),
                    )) {
                    reply.set(200 to bad)
                    assertEquals(SessionRead.Unavailable, client.resolveSession(id).await())
                }
                reply.set(200 to row())
                assertEquals(SessionRead.Unavailable, client.resolveSessionByName("other").await())
                for (bad in
                    listOf(
                        """{"sessions":[${row()},${row()}]}""",
                        """{"sessions":[${row(UUID.randomUUID())}]}""",
                        """{"sessions":null}""",
                        """{"sessions":[]}{}""",
                    )) {
                    reply.set(200 to bad)
                    assertEquals(SessionRead.Unavailable, client.lookupSessions(listOf(id)).await())
                }
                reply.set(
                    200 to
                        """{"playerId":"$id","connectedAt":"2026-01-02T03:04:05Z","sessionId":"$lease"}"""
                )
                val sparse = (client.resolveSession(id).await() as SessionRead.Success).value
                assertEquals(lease, sparse?.sessionId)
                assertNull(sparse?.targetOrNull())
                reply.set(200 to row(session = null))
                val legacy = (client.resolveSession(id).await() as SessionRead.Success).value
                assertNotNull(legacy)
                assertNull(legacy?.targetOrNull())
            }
        }
    }

    @Test
    fun fourStuckTokenReadsRetainPhysicalSlotsAfterQueueAndCallerDeadlines() {
        val entered = CountDownLatch(4)
        val release = CountDownLatch(1)
        val tokens = AtomicInteger()
        val requests = AtomicInteger()
        serve({ ex ->
            requests.incrementAndGet()
            respond(ex, 200, row())
        }) { base ->
            ResolvedSessionClient(
                    base,
                    {
                        tokens.incrementAndGet()
                        entered.countDown()
                        release.await()
                        null
                    },
                    Duration.ofMillis(900),
                )
                .use { client ->
                    try {
                        val active = List(4) { client.resolveSession(id) }
                        assertTrue(entered.await(2, TimeUnit.SECONDS))
                        val waiting = List(128) { client.resolveSession(id) }
                        assertEquals(
                            SessionRead.Unavailable,
                            client.resolveSession(id).toCompletableFuture().getNow(null),
                        )
                        (active + waiting).forEach {
                            assertEquals(SessionRead.Unavailable, it.await())
                        }
                        val next = client.resolveSession(id)
                        assertEquals(4, tokens.get())
                        release.countDown()
                        assertInstanceOf(SessionRead.Success::class.java, next.await())
                        assertEquals(5, tokens.get())
                        assertEquals(1, requests.get())
                    } finally {
                        release.countDown()
                    }
                }
        }
    }

    @Test
    fun aPartialBodyExpiresAndCloseTerminalizesActiveAndQueuedReaders() {
        val entered = CountDownLatch(4)
        val release = CountDownLatch(1)
        val requests = AtomicInteger()
        serve({ ex ->
            requests.incrementAndGet()
            ex.sendResponseHeaders(200, 0)
            ex.responseBody.write('{'.code)
            ex.responseBody.flush()
            entered.countDown()
            release.await()
        }) { base ->
            ResolvedSessionClient(base, { null }, Duration.ofSeconds(4), Duration.ofMillis(500))
                .use { client ->
                    try {
                        assertEquals(SessionRead.Unavailable, client.resolveSession(id).await())
                        val active = List(4) { client.resolveSession(id) }
                        assertTrue(entered.await(2, TimeUnit.SECONDS))
                        val queued = List(4) { client.resolveSession(id) }
                        client.close()
                        (active + queued).forEach {
                            assertEquals(SessionRead.Unavailable, it.await())
                        }
                        assertEquals(SessionRead.Unavailable, client.resolveSession(id).await())
                        assertTrue(requests.get() <= 5)
                    } finally {
                        release.countDown()
                    }
                }
        }
    }

    @Test
    fun closedClientRejectsEvenAnEmptyLookup() {
        val client = ResolvedSessionClient("localhost:0")
        client.close()
        assertEquals(SessionRead.Unavailable, client.lookupSessions(emptyList()).await())
    }

    @Test
    fun fourPartialHttpBodiesArePhysicallyDisconnectedOnCancellationBeforeReuse() {
        val started = CountDownLatch(4)
        val disconnected = CountDownLatch(4)
        val count = AtomicInteger()
        java.net.ServerSocket(0, 8, java.net.InetAddress.getByName("127.0.0.1")).use { listener ->
            Executors.newVirtualThreadPerTaskExecutor().use { handlers ->
                val acceptor =
                    handlers.submit {
                        repeat(5) {
                            val socket = listener.accept()
                            handlers.submit {
                                socket.use {
                                    it.soTimeout = 5000
                                    val reader = it.getInputStream().bufferedReader()
                                    while (!reader.readLine().isNullOrEmpty()) {}
                                    val out = it.getOutputStream()
                                    if (count.incrementAndGet() <= 4) {
                                        out.write(
                                            "HTTP/1.1 200 OK\r\nContent-Length: 10000\r\n\r\n{"
                                                .toByteArray()
                                        )
                                        out.flush()
                                        started.countDown()
                                        if (reader.read() == -1) disconnected.countDown()
                                    } else {
                                        val bytes = row().toByteArray()
                                        out.write(
                                            "HTTP/1.1 200 OK\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                                                .toByteArray()
                                        )
                                        out.write(bytes)
                                        out.flush()
                                    }
                                }
                            }
                        }
                    }
                ResolvedSessionClient(
                        "127.0.0.1:${listener.localPort}",
                        { null },
                        Duration.ofSeconds(4),
                        Duration.ofSeconds(3),
                    )
                    .use { client ->
                        try {
                            val held = List(4) { client.resolveSession(id).toCompletableFuture() }
                            assertTrue(started.await(2, TimeUnit.SECONDS))
                            val waiting = client.resolveSession(id)
                            held.forEach { assertTrue(it.cancel(true)) }
                            assertInstanceOf(SessionRead.Success::class.java, waiting.await())
                            assertTrue(disconnected.await(2, TimeUnit.SECONDS))
                            assertEquals(5, count.get())
                        } finally {
                            listener.close()
                        }
                    }
                acceptor.get(5, TimeUnit.SECONDS)
            }
        }
    }

    @Test
    fun queuedReadsExpireWhileFourCancelledHttpClientsHaveNotFinishedRetiring() {
        val arrivals = CountDownLatch(4)
        val retirements = CountDownLatch(4)
        val releaseCleanup = CountDownLatch(1)
        val calls = AtomicInteger()
        serve({ ex ->
            if (calls.incrementAndGet() <= 4) {
                ex.sendResponseHeaders(200, 0)
                ex.responseBody.write('{'.code)
                ex.responseBody.flush()
                arrivals.countDown()
                releaseCleanup.await()
            } else respond(ex, 200, row())
        }) { base ->
            SessionReadTransport(
                    { null },
                    Duration.ofMillis(1200),
                    Duration.ofMillis(650),
                    retireClient = { client ->
                        client.shutdownNow()
                        retirements.countDown()
                        releaseCleanup.await()
                        client.close()
                    },
                )
                .use { transport ->
                    fun get() =
                        transport.submit({
                            java.net.http.HttpRequest.newBuilder(java.net.URI.create(base)).GET()
                        }) {
                            SessionRead.Success(it.statusCode())
                        }
                    try {
                        val active = List(4) { get() }
                        assertTrue(arrivals.await(2, TimeUnit.SECONDS))
                        val waiting = List(128) { get() }
                        assertEquals(
                            SessionRead.Unavailable,
                            get().toCompletableFuture().getNow(null),
                        )
                        assertTrue(retirements.await(2, TimeUnit.SECONDS))
                        (active + waiting).forEach {
                            assertEquals(SessionRead.Unavailable, it.await())
                        }
                        assertEquals(
                            4,
                            calls.get(),
                            "expiry cannot recycle a slot during client termination",
                        )
                        val next = get()
                        releaseCleanup.countDown()
                        assertEquals(SessionRead.Success(200), next.await())
                        assertEquals(5, calls.get())
                    } finally {
                        releaseCleanup.countDown()
                    }
                }
        }
    }

    @Test
    fun blockedResultContinuationsCannotHoldOtherDeadlinesOrClose() {
        for (closeEarly in listOf(false, true)) {
            val tokens = CountDownLatch(4)
            val releaseTokens = CountDownLatch(1)
            val releaseCallbacks = CountDownLatch(1)
            val inCallback = CountDownLatch(132)
            val client =
                ResolvedSessionClient(
                    "localhost:0",
                    {
                        tokens.countDown()
                        releaseTokens.await()
                        null
                    },
                    if (closeEarly) Duration.ofSeconds(60) else Duration.ofMillis(400),
                )
            try {
                val answers =
                    List(132) {
                        client.resolveSession(id).toCompletableFuture().also {
                            it.thenRun {
                                inCallback.countDown()
                                releaseCallbacks.await()
                            }
                        }
                    }
                assertTrue(tokens.await(2, TimeUnit.SECONDS))
                val close = if (closeEarly) Thread.startVirtualThread { client.close() } else null
                assertTrue(inCallback.await(2, TimeUnit.SECONDS))
                answers.forEach { assertEquals(SessionRead.Unavailable, it.getNow(null)) }
                if (close != null) assertTrue(close.join(Duration.ofSeconds(1)))
                else
                    assertEquals(
                        SessionRead.Unavailable,
                        client.resolveSession(id).toCompletableFuture().getNow(null),
                        "all 132 handoffs still belong to blocked continuations",
                    )
            } finally {
                releaseCallbacks.countDown()
                releaseTokens.countDown()
                client.close()
            }
        }
    }

    private fun <T> CompletionStage<T>.await(): T = toCompletableFuture().get(6, TimeUnit.SECONDS)

    private fun respond(ex: HttpExchange, status: Int, value: String) {
        val bytes = value.toByteArray()
        ex.sendResponseHeaders(status, bytes.size.toLong())
        ex.responseBody.write(bytes)
    }

    private fun serve(handle: (HttpExchange) -> Unit, test: (String) -> Unit) {
        Executors.newVirtualThreadPerTaskExecutor().use { workers ->
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.executor = workers
            server.createContext("/") { exchange -> exchange.use(handle) }
            server.start()
            try {
                test("http://127.0.0.1:${server.address.port}")
            } finally {
                server.stop(0)
            }
        }
    }
}

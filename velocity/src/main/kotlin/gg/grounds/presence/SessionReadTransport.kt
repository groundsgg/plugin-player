package gg.grounds.presence

import gg.grounds.proxy.api.SessionRead
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Each worker exclusively owns one reusable HTTP client. A cancelled exchange retires that client
 * and waits for its selector and exchanges to terminate before the worker takes more work.
 */
internal class SessionReadTransport
@JvmOverloads
constructor(
    private val tokenProvider: () -> String?,
    private val totalBudget: Duration,
    private val transportBudget: Duration,
    private val retireClient: (HttpClient) -> Unit = {
        it.shutdownNow()
        it.close()
    },
    completionThreads: ThreadFactory =
        Thread.ofPlatform()
            .daemon()
            .inheritInheritableThreadLocals(false)
            .name("grounds-session-result")
            .factory(),
) : AutoCloseable {
    private val admission = Any()
    // A direct handoff reserves an idle or successfully started platform worker before admission.
    // The worker stays occupied through synchronous consumer callbacks, even when they pin a
    // thread.
    private val completions =
        ThreadPoolExecutor(
            0,
            MAX_ACTIVE + MAX_WAITING,
            30,
            TimeUnit.SECONDS,
            SynchronousQueue(),
            completionThreads,
        )

    private val pending = mutableSetOf<Read<*>>()
    @Volatile
    var closed = false
        private set

    private val deadlines =
        ScheduledThreadPoolExecutor(1, threads("deadline")).apply { removeOnCancelPolicy = true }
    private val lane = ThreadLocal<Lane>()
    private val workerThreads = threads("read")
    private val workers =
        ThreadPoolExecutor(
            MAX_ACTIVE,
            MAX_ACTIVE,
            0,
            TimeUnit.SECONDS,
            ArrayBlockingQueue(MAX_WAITING),
            { work ->
                workerThreads.newThread {
                    Lane().use { owned ->
                        lane.set(owned)
                        try {
                            work.run()
                        } finally {
                            lane.remove()
                        }
                    }
                }
            },
        )

    fun <T> submit(
        request: () -> HttpRequest.Builder,
        decode: (HttpResponse<ByteArray>) -> SessionRead<T>,
    ): CompletionStage<SessionRead<T>> {
        val read = Read(request, decode, System.nanoTime() + totalBudget.toNanos())
        synchronized(admission) {
            if (closed || !tryStart { completions.execute(read::publishResult) })
                return CompletableFuture.completedFuture(SessionRead.Unavailable)
            pending.add(read)
            val dispatched = tryStart {
                // Starting the timer before enqueuing avoids an orphaned timeout on native start
                // failure.
                deadlines.prestartCoreThread()
                read.timer =
                    deadlines.schedule(read::expire, read.remaining(), TimeUnit.NANOSECONDS)
                workers.execute(read)
            }
            if (!dispatched) {
                read.timer?.cancel(false)
                pending.remove(read)
                read.expire()
                return CompletableFuture.completedFuture(SessionRead.Unavailable)
            }
        }
        read.answer.whenComplete { _, _ -> if (read.answer.isCancelled) read.expire() }
        return read.answer
    }

    // Thread.start can fail at the native process limit while the JVM remains healthy.
    private inline fun tryStart(action: () -> Unit): Boolean =
        try {
            action()
            true
        } catch (_: OutOfMemoryError) {
            false
        } catch (_: RuntimeException) {
            false
        }

    private inner class Read<T>(
        private val request: () -> HttpRequest.Builder,
        private val decode: (HttpResponse<ByteArray>) -> SessionRead<T>,
        private val deadline: Long,
    ) : Runnable {
        val answer = CompletableFuture<SessionRead<T>>()
        @Volatile var timer: ScheduledFuture<*>? = null
        private val expired = AtomicBoolean()
        private val decision = CompletableFuture<SessionRead<T>>()

        fun publishResult() {
            answer.complete(decision.join())
        }

        @Volatile private var exchange: CompletableFuture<HttpResponse<ByteArray>>? = null

        fun remaining() = deadline - System.nanoTime()

        private fun live() = !closed && !expired.get() && remaining() > 0

        fun expire() {
            if (!expired.compareAndSet(false, true)) return
            exchange?.cancel(true)
            if (workers.remove(this)) forget()
            decision.complete(SessionRead.Unavailable)
        }

        override fun run() {
            val owned = lane.get()
            var received = false
            try {
                if (!synchronized(admission) { live() }) return
                val builder = request()
                tokenProvider()?.let { builder.header("Authorization", "Bearer $it") }
                if (!live()) return
                val client = owned.client()
                val budget = minOf(remaining(), transportBudget.toNanos())
                if (budget <= 0 || !live()) return
                val transportDeadline = System.nanoTime() + budget
                val original =
                    client.sendAsync(builder.timeout(Duration.ofNanos(budget)).build(), BODY)
                exchange = original
                if (!live()) return
                val response =
                    original.get(transportDeadline - System.nanoTime(), TimeUnit.NANOSECONDS)
                received = true
                if (live()) {
                    val result = decode(response)
                    if (live()) decision.complete(result)
                }
            } catch (_: Exception) {
                // All unconfirmed reads, including malformed wire data, have one public outcome.
            } finally {
                if (!received) exchange?.cancel(true)
                decision.complete(SessionRead.Unavailable)
                if (exchange != null && !received) owned.retire()
                forget()
            }
        }

        private fun forget() {
            synchronized(admission) {
                timer?.cancel(false)
                pending.remove(this)
            }
        }
    }

    private inner class Lane : AutoCloseable {
        private val io =
            ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS, ArrayBlockingQueue(64), threads("http"))
        private var http: HttpClient? = null

        fun client(): HttpClient =
            http
                ?: HttpClient.newBuilder()
                    .executor(io)
                    .connectTimeout(transportBudget)
                    .build()
                    .also { http = it }

        fun retire() {
            http?.let(retireClient)
            http = null
        }

        override fun close() {
            try {
                retire()
            } finally {
                io.shutdown()
            }
        }
    }

    override fun close() {
        val accepted =
            synchronized(admission) {
                if (closed) return
                closed = true
                workers.shutdown()
                completions.shutdown()
                deadlines.shutdown()
                pending.toList()
            }
        accepted.forEach { it.expire() }
    }

    companion object {
        private const val MAX_ACTIVE = 4
        private const val MAX_WAITING = 128

        private fun threads(role: String) =
            Thread.ofPlatform().daemon().name("grounds-session-$role-", 0).factory()

        private val BODY =
            HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), 512L * 1024)
    }
}

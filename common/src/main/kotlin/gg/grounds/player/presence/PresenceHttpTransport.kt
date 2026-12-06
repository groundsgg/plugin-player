package gg.grounds.player.presence

import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Flow
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal typealias PresenceRequest = () -> HttpRequest.Builder

/** One deadline across queueing, token preparation, retries and completion of the HTTP body. */
internal class PresenceDeadline(timeout: Duration = Duration.ofSeconds(2)) {
    private val end = System.nanoTime() + timeout.toNanos()
    @Volatile private var stopped = false
    @Volatile
    var sent = false
        private set

    fun remaining() = if (stopped) 0L else (end - System.nanoTime()).coerceAtLeast(0L)

    @Synchronized
    fun beginExchange(): Boolean {
        if (remaining() == 0L) return false
        sent = true
        return true
    }

    @Synchronized
    fun stop() {
        stopped = true
    }
}

/** A shared connection pool. Each worker owns cancellation of just its current exchange. */
internal class PresenceHttpTransport(
    private val client: HttpClient,
    workersCount: Int = 16,
    queueCapacity: Int = 512,
) : AutoCloseable {
    private val closed = AtomicBoolean()
    private val workers =
        ThreadPoolExecutor(
            workersCount,
            workersCount,
            0,
            TimeUnit.SECONDS,
            ArrayBlockingQueue<Runnable>(queueCapacity),
            Thread.ofPlatform().daemon().name("grounds-presence-http-", 0).factory(),
        )

    fun send(
        deadline: PresenceDeadline = PresenceDeadline(),
        request: PresenceRequest,
    ): HttpResponse<String>? {
        if (deadline.remaining() == 0L || Thread.currentThread().isInterrupted) return null
        val task = FutureTask { exchange(deadline, request) }
        return try {
            workers.execute(task)
            val response = task.get(deadline.remaining(), TimeUnit.NANOSECONDS)
            response.takeIf { !closed.get() && deadline.remaining() > 0 }
        } catch (failure: Exception) {
            deadline.stop()
            task.cancel(true)
            workers.remove(task)
            if (failure is InterruptedException) Thread.currentThread().interrupt()
            null
        }
    }

    /**
     * Cleanup uses the original budget while possible. An expired caller never waits for a new one.
     */
    fun cleanup(deadline: PresenceDeadline, requests: List<PresenceRequest>) {
        if (!deadline.sent || closed.get()) return
        for ((index, request) in requests.withIndex()) {
            if (deadline.remaining() > 0 && !Thread.currentThread().isInterrupted) {
                send(deadline, request)
            } else {
                val cleanupDeadline = PresenceDeadline()
                try {
                    workers.execute {
                        for (remaining in requests.drop(index)) exchange(cleanupDeadline, remaining)
                    }
                } catch (_: RejectedExecutionException) {
                    // Cleanup is best effort. The service expires an unconfirmed lease by TTL.
                }
                return
            }
        }
    }

    private fun exchange(
        deadline: PresenceDeadline,
        request: PresenceRequest,
    ): HttpResponse<String>? {
        if (closed.get() || deadline.remaining() == 0L || Thread.currentThread().isInterrupted)
            return null
        val body = CancellableBody()
        return try {
            val builder = request()
            val remaining = deadline.remaining()
            if (remaining == 0L || closed.get() || Thread.currentThread().isInterrupted) return null
            val prepared = builder.timeout(Duration.ofNanos(remaining)).build()
            if (!deadline.beginExchange()) return null
            val exchange = client.sendAsync(prepared, body)
            try {
                exchange.get(deadline.remaining(), TimeUnit.NANOSECONDS)
            } catch (failure: Exception) {
                // A response future alone can lose ownership of a body once headers arrive.
                // Cancel its subscription before releasing this physical worker slot.
                try {
                    body.cancel()
                } finally {
                    try {
                        exchange.cancel(true)
                    } finally {
                        // An injected driver may decline cancellation. Keep this slot until it
                        // exits.
                        if (!exchange.isDone) exchange.handle { _, _ -> Unit }.join()
                    }
                }
                if (failure is InterruptedException) Thread.currentThread().interrupt()
                null
            }
        } catch (failure: Exception) {
            if (failure is InterruptedException) Thread.currentThread().interrupt()
            null
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        workers.shutdownNow().forEach { (it as? FutureTask<*>)?.cancel(false) }
        // The owner closes its shared driver once, off the shutdown event thread.
        Thread.startVirtualThread {
            try {
                client.shutdownNow()
            } finally {
                client.close()
            }
        }
    }

    private class CancellableBody : HttpResponse.BodyHandler<String> {
        private val cancelled = AtomicBoolean()
        private val subscription = AtomicReference<Flow.Subscription?>()

        override fun apply(info: HttpResponse.ResponseInfo): HttpResponse.BodySubscriber<String> {
            val delegate = HttpResponse.BodyHandlers.ofString().apply(info)
            return object : HttpResponse.BodySubscriber<String> by delegate {
                override fun onSubscribe(upstream: Flow.Subscription) {
                    subscription.set(upstream)
                    if (cancelled.get()) upstream.cancel()
                    delegate.onSubscribe(upstream)
                }
            }
        }

        fun cancel() {
            cancelled.set(true)
            subscription.get()?.cancel()
        }
    }
}

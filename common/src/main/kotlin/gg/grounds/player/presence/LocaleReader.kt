package gg.grounds.player.presence

import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.TimeUnit

/** An exclusive, reusable HTTP client for one Locale worker. All methods run on its owner. */
class LocaleReader : AutoCloseable {
    private var client: HttpClient? = null

    internal fun send(
        builder: HttpRequest.Builder,
        remainingNanos: () -> Long,
    ): HttpResponse<String>? {
        if (remainingNanos() <= 0) return null
        val http =
            client
                ?: HttpClient.newBuilder().executor(ForkJoinPool.commonPool()).build().also {
                    client = it
                }
        val remaining = remainingNanos()
        if (remaining <= 0) return null
        val request = builder.timeout(Duration.ofNanos(remaining)).build()
        if (remainingNanos() <= 0) return null
        val exchange = http.sendAsync(request, HttpResponse.BodyHandlers.ofString())
        return try {
            exchange.get(remainingNanos().coerceAtLeast(0), TimeUnit.NANOSECONDS)
        } catch (failure: Exception) {
            if (failure is InterruptedException) Thread.currentThread().interrupt()
            // The future can finish cancellation before the driver releases the socket.
            // Wait here while this worker still owns its slot and exclusive client.
            exchange.cancel(true)
            http.shutdownNow()
            close()
            null
        }
    }

    override fun close() {
        client?.close()
        client = null
    }
}

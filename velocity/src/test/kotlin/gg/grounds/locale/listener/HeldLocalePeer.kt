package gg.grounds.locale.listener

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Each held response sends one body byte. Only the client can end it during a test. */
internal class HeldLocalePeer : AutoCloseable {
    private val server = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
    val url = "http://127.0.0.1:${server.localPort}"
    val requests = ConcurrentLinkedQueue<UUID>()
    private val held = ConcurrentHashMap.newKeySet<UUID>()
    private val opened = LinkedBlockingQueue<UUID>()
    private val ended = LinkedBlockingQueue<UUID>()
    private val active = AtomicInteger()
    val peakHeld = AtomicInteger()
    private val handlers = Executors.newVirtualThreadPerTaskExecutor()
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val acceptor =
        Thread.startVirtualThread {
            try {
                while (!server.isClosed) {
                    val socket = server.accept()
                    sockets.add(socket)
                    handlers.submit { socket.use { respond(it) } }
                }
            } catch (e: SocketException) {
                if (!server.isClosed) throw e
            }
        }

    fun hold(id: UUID) {
        held.add(id)
    }

    fun started(count: Int) = collect(opened, count)

    fun closed(count: Int) = collect(ended, count)

    private fun collect(events: LinkedBlockingQueue<UUID>, count: Int): Set<UUID> = buildSet {
        repeat(count) { add(events.poll(3, TimeUnit.SECONDS) ?: return@buildSet) }
    }

    private fun respond(socket: Socket) {
        val input = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
        val path = input.readLine().split(' ')[1]
        while (!input.readLine().isNullOrEmpty()) {}
        val id = UUID.fromString(path.split('/')[3])
        requests.add(id)
        val hold = held.remove(id)
        val body = if (hold) "{" else """{"locale":"de"}"""
        val size = if (hold) 256 else body.length
        val output = socket.getOutputStream()
        output.write(
            "HTTP/1.1 200 OK\r\nContent-Length: $size\r\nConnection: close\r\n\r\n$body"
                .toByteArray()
        )
        output.flush()
        if (hold) {
            peakHeld.accumulateAndGet(active.incrementAndGet(), ::maxOf)
            opened.add(id)
            try {
                check(input.read() == -1)
            } catch (_: SocketException) {}
            active.decrementAndGet()
            ended.add(id)
        }
    }

    override fun close() {
        server.close()
        acceptor.join()
        sockets.forEach(Socket::close)
        handlers.close()
    }
}

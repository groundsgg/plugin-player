package gg.grounds.player.settings

import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** Finite admission for menu reads and writes, with one active operation per player. */
internal class PlayerSettingsWorkQueue(
    private val maxActive: Int = 4,
    private val maxOutstanding: Int = 128,
    private val maxPerPlayer: Int = 8,
) : AutoCloseable {
    private class Lane {
        val pending = ArrayDeque<Runnable>()
        var active = false
    }

    private val lock = Any()
    private val lanes = HashMap<UUID, Lane>()
    private val ready = ArrayDeque<UUID>()
    // Only admitted operations can submit preparation work. Each schedules a fixed snapshot of at
    // most two HTTP reads or one save and returns its future without waiting for a response.
    private val workers =
        Executors.newFixedThreadPool(maxActive) {
            Thread(it, "player-settings").apply { isDaemon = true }
        }
    private var active = 0
    private var outstanding = 0
    private var closed = false

    fun <T> submit(player: UUID, start: (Executor) -> CompletableFuture<T>): CompletableFuture<T>? {
        val result = CompletableFuture<T>()
        synchronized(lock) {
            if (closed || outstanding >= maxOutstanding) return null
            val lane = lanes.getOrPut(player, ::Lane)
            if (lane.pending.size + (if (lane.active) 1 else 0) >= maxPerPlayer) return null
            if (!lane.active && lane.pending.isEmpty()) ready.addLast(player)
            lane.pending.addLast(
                Runnable {
                    val operation =
                        runCatching { start(workers) }
                            .getOrElse { CompletableFuture.failedFuture(it) }
                    operation.whenComplete { value, failure ->
                        if (failure == null) result.complete(value)
                        else result.completeExceptionally(failure)
                        finished(player)
                    }
                }
            )
            outstanding++
            dispatchReady()
        }
        return result
    }

    private fun finished(player: UUID) =
        synchronized(lock) {
            val lane = lanes.getValue(player)
            lane.active = false
            active--
            outstanding--
            if (lane.pending.isEmpty()) lanes.remove(player) else ready.addLast(player)
            dispatchReady()
            if (closed && outstanding == 0) workers.shutdown()
        }

    // The lock protects admission and handoff only. Workers never run a job inside this lock.
    private fun dispatchReady() {
        while (active < maxActive && ready.isNotEmpty()) {
            val lane = lanes.getValue(ready.removeFirst())
            active++
            lane.active = true
            workers.execute(lane.pending.removeFirst())
        }
    }

    override fun close() {
        synchronized(lock) {
            closed = true
            // Accepted saves still get their turn. Closed menus discard all in-flight reads.
            if (outstanding == 0) workers.shutdown()
        }
    }
}

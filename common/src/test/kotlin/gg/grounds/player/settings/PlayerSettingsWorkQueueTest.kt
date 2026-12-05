package gg.grounds.player.settings

import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class PlayerSettingsWorkQueueTest {
    @Test
    fun `four unfinished jobs hold the active budget and 128 jobs fill admission`() {
        PlayerSettingsWorkQueue().use { queue ->
            val unfinished = CompletableFuture<Unit>()
            val started = LinkedBlockingQueue<Int>()
            val active = AtomicInteger()
            val maximum = AtomicInteger()
            val jobs =
                (0 until 128).map { index ->
                    assertNotNull(
                        queue.submit(UUID.randomUUID()) {
                            maximum.accumulateAndGet(active.incrementAndGet(), ::maxOf)
                            started.add(index)
                            unfinished.thenApply { active.decrementAndGet() }
                        }
                    )
                }
            try {
                assertEquals((0..3).toSet(), (0..3).map { started.takeNext() }.toSet())
                assertTrue(jobs.none { it.isDone })
                assertNull(
                    queue.submit(UUID.randomUUID()) { CompletableFuture.completedFuture(Unit) }
                )
            } finally {
                unfinished.complete(Unit)
            }
            CompletableFuture.allOf(*jobs.toTypedArray()).get(5, TimeUnit.SECONDS)
            assertEquals(4, maximum.get())
            assertEquals(124, started.size)
        }
    }

    @Test
    fun `one player can have eight outstanding jobs and repeated updates run FIFO`() {
        PlayerSettingsWorkQueue().use { queue ->
            val player = UUID.randomUUID()
            val started = LinkedBlockingQueue<Pair<Int, Boolean>>()
            val holds = List(8) { CompletableFuture<Unit>() }
            val writes = listOf(true, false, true, true, false, false, true, false)
            val jobs =
                writes.mapIndexed { index, value ->
                    assertNotNull(
                        queue.submit(player) {
                            started.add(index to value)
                            holds[index]
                        }
                    )
                }
            try {
                assertEquals(0 to true, started.takeNext())
                assertNull(queue.submit(player) { CompletableFuture.completedFuture(Unit) })
                val other =
                    assertNotNull(
                        queue.submit(UUID.randomUUID()) {
                            CompletableFuture.completedFuture("ready")
                        }
                    )
                assertEquals("ready", other.get(5, TimeUnit.SECONDS))
                for (i in 1 until writes.size) {
                    holds[i - 1].complete(Unit)
                    assertEquals(i to writes[i], started.takeNext())
                    assertTrue(jobs[i - 1].isDone)
                }
            } finally {
                holds.forEach { it.complete(Unit) }
            }
            CompletableFuture.allOf(*jobs.toTypedArray()).get(5, TimeUnit.SECONDS)
        }
    }

    @Test
    fun `closing rejects new submissions and drains accepted writes after a failed job`() {
        PlayerSettingsWorkQueue(maxActive = 1).use { queue ->
            val player = UUID.randomUUID()
            val failed = CompletableFuture<Unit>()
            val read = assertNotNull(queue.submit(player) { failed })
            val write =
                assertNotNull(queue.submit(player) { CompletableFuture.completedFuture("stored") })
            queue.close()
            assertNull(queue.submit(player) { CompletableFuture.completedFuture(Unit) })
            failed.completeExceptionally(IllegalStateException("read failed"))
            assertEquals("stored", write.get(5, TimeUnit.SECONDS))
            assertTrue(read.isCompletedExceptionally)
        }
    }

    private fun <T : Any> LinkedBlockingQueue<T>.takeNext(): T =
        assertNotNull(poll(5, TimeUnit.SECONDS), "Expected settings job did not start")
}

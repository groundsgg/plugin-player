package gg.grounds.locale.listener

import com.velocitypowered.api.event.EventTask
import com.velocitypowered.api.event.Subscribe
import com.velocitypowered.api.event.connection.DisconnectEvent
import com.velocitypowered.api.event.connection.PluginMessageEvent
import com.velocitypowered.api.event.connection.PostLoginEvent
import com.velocitypowered.api.proxy.Player
import com.velocitypowered.api.proxy.ServerConnection
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier
import gg.grounds.locale.PlayerLocaleCache
import gg.grounds.locale.SupportedLanguages
import gg.grounds.player.presence.LocaleReader
import gg.grounds.player.presence.StoredPlayerLocale
import gg.grounds.presence.PlayerPresenceService
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CompletableFuture
import java.util.concurrent.FutureTask
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Seeds the [PlayerLocaleCache] from the player's stored preference on join, and clears it on
 * disconnect. Reads from service-player run asynchronously and belong to the connection that
 * started them.
 *
 * A backend that changed the preference itself (the lobby's `/settings`) says so with an empty
 * plugin message on [CHANNEL]. The proxy reads the current value from service-player. The client
 * cannot initiate a refresh.
 */
class LocaleConnectionListener(
    private val cache: PlayerLocaleCache,
    private val presence: PlayerPresenceService,
    activeReads: Int = 4,
    pendingReads: Int = 128,
    readBudgetMillis: Long = 2_000,
    private val armTimeout: (CompletableFuture<*>, Long) -> Unit = { result, remaining ->
        result.orTimeout(remaining, TimeUnit.NANOSECONDS)
    },
) : AutoCloseable {
    private val readBudgetNanos = TimeUnit.MILLISECONDS.toNanos(readBudgetMillis)
    private val reads = mutableSetOf<ReadJob>()
    private val localReader = ThreadLocal.withInitial(::LocaleReader)
    private val readerThreads =
        Thread.ofPlatform().daemon().name("grounds-player-locale-read-", 0).factory()
    private val workers =
        ThreadPoolExecutor(
            activeReads,
            activeReads,
            0,
            TimeUnit.SECONDS,
            ArrayBlockingQueue(pendingReads),
            { worker ->
                readerThreads.newThread {
                    try {
                        worker.run()
                    } finally {
                        localReader.get().close()
                    }
                }
            },
        )

    @Subscribe
    fun onPostLogin(event: PostLoginEvent): EventTask? {
        val player = event.player
        if (!cache.register(player)) return null
        return readStored(player, backendRefresh = false)?.let(EventTask::resumeWhenComplete)
    }

    @Subscribe
    fun onPluginMessage(event: PluginMessageEvent): EventTask? {
        if (event.identifier != CHANNEL) return null
        event.result = PluginMessageEvent.ForwardResult.handled()
        val player = (event.source as? ServerConnection)?.player ?: return null
        return readStored(player, backendRefresh = true)?.let(EventTask::resumeWhenComplete)
    }

    @Subscribe
    fun onDisconnect(event: DisconnectEvent) {
        val disconnected =
            synchronized(workers) {
                cache.remove(event.player)
                reads.filter { it.read.player === event.player }
            }
        disconnected.forEach { it.result.cancel(false) }
    }

    internal fun refreshAfterWrite(player: Player): CompletableFuture<Unit>? =
        readStored(player, backendRefresh = true)

    private fun readStored(player: Player, backendRefresh: Boolean): CompletableFuture<Unit>? {
        val deadline = System.nanoTime() + readBudgetNanos
        val job =
            synchronized(workers) {
                if (workers.isShutdown) return null
                val read =
                    cache.beginRefresh(
                        player,
                        readerAvailable = workers.queue.remainingCapacity() > 0,
                        deferWhileWriting = backendRefresh,
                    ) ?: return null
                ReadJob(read, backendRefresh, deadline).also {
                    reads.add(it)
                    workers.execute(it.work)
                }
            }
        armTimeout(job.result, (deadline - System.nanoTime()).coerceAtLeast(0))
        return job.completed
    }

    private inner class ReadJob(
        val read: PlayerLocaleCache.Read,
        backendRefresh: Boolean,
        val deadline: Long,
    ) {
        val result = CompletableFuture<StoredPlayerLocale?>()
        val work = FutureTask {
            val locale =
                if (remainingNanos() > 0) {
                    presence.readLocale(read.player.uniqueId, localReader.get(), ::remainingNanos)
                } else null
            result.complete(locale)
        }
        val completed =
            result.handle { locale, failure ->
                if (failure != null) {
                    work.cancel(true)
                    workers.remove(work)
                }
                synchronized(workers) {
                    reads.remove(this)
                    if (
                        failure == null &&
                            locale != null &&
                            !workers.isShutdown &&
                            deadline - System.nanoTime() > 0 &&
                            (locale.tag != null || backendRefresh)
                    ) {
                        cache.applyRead(read, locale.tag?.let(SupportedLanguages::parse))
                    } else {
                        cache.discardRead(read)
                    }
                }
                Unit
            }

        private fun remainingNanos(): Long =
            if (result.isDone || workers.isShutdown || !cache.isPending(read)) 0
            else deadline - System.nanoTime()
    }

    override fun close() {
        val pending =
            synchronized(workers) {
                workers.shutdown()
                reads.toList()
            }
        pending.forEach { it.result.cancel(false) }
    }

    companion object {
        val CHANNEL: MinecraftChannelIdentifier =
            MinecraftChannelIdentifier.create("grounds", "locale")
    }
}

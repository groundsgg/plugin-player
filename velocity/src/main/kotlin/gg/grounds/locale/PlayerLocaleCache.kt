package gg.grounds.locale

import com.velocitypowered.api.proxy.Player
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Each online player's chosen language, held in memory so the render path never makes a network
 * call. The entry belongs to one connection. If it has no preference, callers use the client's
 * announced locale.
 */
class PlayerLocaleCache {
    private val cache = ConcurrentHashMap<UUID, Entry>()

    private data class Entry(
        val player: Player? = null,
        val locale: Locale? = null,
        val pendingRead: Read? = null,
        val pendingWrite: Write? = null,
        val refreshAfterWrite: Boolean = false,
    )

    internal class Read(val player: Player)

    internal class Write(val playerId: UUID)

    fun get(playerId: UUID): Locale? = cache[playerId]?.locale

    internal fun register(player: Player): Boolean {
        val connection = Entry(player)
        val entry =
            cache.compute(player.uniqueId) { _, current ->
                if (player.isActive && current?.player !== player) connection else current
            }
        return entry === connection
    }

    internal fun beginRefresh(
        player: Player,
        readerAvailable: Boolean = true,
        deferWhileWriting: Boolean = false,
    ): Read? {
        val read = Read(player)
        val entry =
            cache.computeIfPresent(player.uniqueId) { _, current ->
                when {
                    current.player !== player || !player.isActive -> current
                    current.pendingWrite != null ->
                        if (deferWhileWriting) current.copy(refreshAfterWrite = true) else current
                    readerAvailable -> current.copy(pendingRead = read)
                    else -> current
                }
            }
        return read.takeIf { entry?.pendingRead === it }
    }

    internal fun isPending(read: Read): Boolean =
        read.player.isActive && cache[read.player.uniqueId]?.pendingRead === read

    internal fun applyRead(read: Read, locale: Locale?) {
        val player = read.player
        cache.computeIfPresent(player.uniqueId) { _, current ->
            if (current.pendingRead === read && player.isActive) {
                player.effectiveLocale = locale
                current.copy(locale = locale, pendingRead = null)
            } else {
                current
            }
        }
    }

    internal fun discardRead(read: Read) {
        cache.computeIfPresent(read.player.uniqueId) { _, current ->
            if (current.pendingRead === read) current.copy(pendingRead = null) else current
        }
    }

    /**
     * Records the chosen language and makes it the connection's effective locale. Velocity uses it
     * for translatable messages and the player's `Identity.LOCALE` pointer, including messages
     * relayed from another proxy. The choice supersedes earlier reads and fences refreshes while
     * the preference write is pending.
     */
    internal fun choose(player: Player, locale: Locale): Write? {
        val write = Write(player.uniqueId)
        val entry =
            cache.compute(player.uniqueId) { _, current ->
                if (player.isActive && (current?.player == null || current.player === player)) {
                    player.effectiveLocale = locale
                    Entry(
                        player,
                        locale,
                        pendingWrite = write,
                        refreshAfterWrite = current?.refreshAfterWrite == true,
                    )
                } else {
                    current
                }
            }
        return write.takeIf { entry?.pendingWrite === it }
    }

    internal fun isPending(write: Write): Boolean = cache[write.playerId]?.pendingWrite === write

    internal fun completeWrite(write: Write, persisted: Boolean = false): Player? {
        var refresh: Player? = null
        cache.computeIfPresent(write.playerId) { _, current ->
            when {
                current.pendingWrite !== write -> current
                current.player == null -> null
                else -> {
                    if (persisted && current.refreshAfterWrite) refresh = current.player
                    current.copy(pendingWrite = null, refreshAfterWrite = false)
                }
            }
        }
        return refresh
    }

    internal fun remove(player: Player) {
        cache.computeIfPresent(player.uniqueId) { _, current ->
            if (current.player !== player) current
            else current.pendingWrite?.let { Entry(pendingWrite = it) }
        }
    }

    fun clear() {
        cache.clear()
    }
}

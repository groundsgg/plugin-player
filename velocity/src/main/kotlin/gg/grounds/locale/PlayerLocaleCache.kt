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
        val player: Player,
        val locale: Locale? = null,
        val pendingRead: Read? = null,
        val pendingWrite: Write? = null,
    )

    internal class Read(val player: Player)

    internal class Write(val player: Player)

    fun get(playerId: UUID): Locale? = cache[playerId]?.locale

    internal fun register(player: Player): Boolean {
        val connection = Entry(player)
        val entry =
            cache.compute(player.uniqueId) { _, current ->
                if (player.isActive && current?.player !== player) connection else current
            }
        return entry === connection
    }

    internal fun beginRefresh(player: Player): Read? {
        val read = Read(player)
        val entry =
            cache.computeIfPresent(player.uniqueId) { _, current ->
                if (current.player === player && player.isActive && current.pendingWrite == null) {
                    current.copy(pendingRead = read)
                } else {
                    current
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
        val write = Write(player)
        val entry =
            cache.compute(player.uniqueId) { _, current ->
                if (player.isActive && (current == null || current.player === player)) {
                    player.effectiveLocale = locale
                    Entry(player, locale, pendingWrite = write)
                } else {
                    current
                }
            }
        return write.takeIf { entry?.pendingWrite === it }
    }

    internal fun isPending(write: Write): Boolean =
        cache[write.player.uniqueId]?.pendingWrite === write

    internal fun completeWrite(write: Write) {
        cache.computeIfPresent(write.player.uniqueId) { _, current ->
            if (current.pendingWrite === write) current.copy(pendingWrite = null) else current
        }
    }

    internal fun remove(player: Player) {
        cache.computeIfPresent(player.uniqueId) { _, current ->
            if (current.player === player) null else current
        }
    }

    fun clear() {
        cache.clear()
    }
}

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
    )

    internal class Read(val player: Player)

    fun get(playerId: UUID): Locale? = cache[playerId]?.locale

    internal fun beginLoginRead(player: Player): Read? {
        val read = Read(player)
        val entry =
            cache.compute(player.uniqueId) { _, current ->
                if (player.isActive && current?.player !== player) Entry(player, pendingRead = read)
                else current
            }
        return read.takeIf { entry?.pendingRead === it }
    }

    internal fun beginRefresh(player: Player): Read? {
        val read = Read(player)
        val entry =
            cache.computeIfPresent(player.uniqueId) { _, current ->
                if (current.player === player && player.isActive) current.copy(pendingRead = read)
                else current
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

    /**
     * Records the chosen language and makes it the connection's effective locale. Velocity uses it
     * for translatable messages and the player's `Identity.LOCALE` pointer, including messages
     * relayed from another proxy. Any read started before the manual choice is superseded.
     */
    fun choose(player: Player, locale: Locale) {
        cache.compute(player.uniqueId) { _, current ->
            if (player.isActive && (current == null || current.player === player)) {
                player.effectiveLocale = locale
                Entry(player, locale)
            } else {
                current
            }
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

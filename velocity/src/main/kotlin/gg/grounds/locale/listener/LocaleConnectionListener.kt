package gg.grounds.locale.listener

import com.velocitypowered.api.event.EventTask
import com.velocitypowered.api.event.Subscribe
import com.velocitypowered.api.event.connection.DisconnectEvent
import com.velocitypowered.api.event.connection.PluginMessageEvent
import com.velocitypowered.api.event.connection.PostLoginEvent
import com.velocitypowered.api.proxy.ServerConnection
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier
import gg.grounds.locale.PlayerLocaleCache
import gg.grounds.locale.SupportedLanguages
import gg.grounds.presence.PlayerPresenceService

/**
 * Seeds the [PlayerLocaleCache] from the player's stored preference on join, and clears it on
 * disconnect. Reads from service-player run asynchronously and belong to the connection that
 * started them.
 *
 * A backend that changed the preference itself (the lobby's `/settings`) says so with an empty
 * plugin message on [CHANNEL]. The message is a nudge, not a value: the language is read again from
 * service-player and applied like at join, effective locale included, so a backend cannot set
 * anything the store does not hold, and a client — which can send any plugin message it likes — is
 * ignored outright.
 */
class LocaleConnectionListener(
    private val cache: PlayerLocaleCache,
    private val presence: PlayerPresenceService,
) {
    @Subscribe
    fun onPostLogin(event: PostLoginEvent): EventTask? =
        cache.beginLoginRead(event.player)?.let { readStored(it, resetOnMissing = false) }

    @Subscribe
    fun onPluginMessage(event: PluginMessageEvent): EventTask? {
        if (event.identifier != CHANNEL) return null
        // never forward it to the client, whoever sent it
        event.result = PluginMessageEvent.ForwardResult.handled()
        val player = (event.source as? ServerConnection)?.player ?: return null
        return cache.beginRefresh(player)?.let { readStored(it, resetOnMissing = true) }
    }

    @Subscribe
    fun onDisconnect(event: DisconnectEvent) {
        cache.remove(event.player)
    }

    private fun readStored(read: PlayerLocaleCache.Read, resetOnMissing: Boolean): EventTask =
        EventTask.async {
            if (!cache.isPending(read)) return@async
            val tag = presence.getLocale(read.player.uniqueId)
            if (tag != null || resetOnMissing) {
                cache.applyRead(read, tag?.let(SupportedLanguages::parse))
            }
        }

    companion object {
        val CHANNEL: MinecraftChannelIdentifier =
            MinecraftChannelIdentifier.create("grounds", "locale")
    }
}

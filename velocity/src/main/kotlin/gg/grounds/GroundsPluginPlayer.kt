package gg.grounds

import com.google.inject.Inject
import com.velocitypowered.api.event.Subscribe
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent
import com.velocitypowered.api.plugin.Dependency
import com.velocitypowered.api.plugin.Plugin
import com.velocitypowered.api.plugin.annotation.DataDirectory
import com.velocitypowered.api.proxy.ProxyServer
import gg.grounds.config.MessagesConfigLoader
import gg.grounds.edition.FloodgateLookup
import gg.grounds.edition.listener.EditionStampListener
import gg.grounds.i18n.Translations
import gg.grounds.link.ForgeLinkClient
import gg.grounds.link.LinkCommand
import gg.grounds.listener.PlayerConnectionListener
import gg.grounds.locale.PlayerLocaleCache
import gg.grounds.locale.PlayerLocaleQueryImpl
import gg.grounds.locale.commands.LangCommand
import gg.grounds.locale.listener.LocaleConnectionListener
import gg.grounds.presence.PlayerHeartbeatScheduler
import gg.grounds.presence.PlayerPresenceService
import gg.grounds.presence.PlayerSessionQueryImpl
import gg.grounds.presence.PlayerSessionTransferImpl
import gg.grounds.presentation.VelocitySystemMessages
import gg.grounds.proxy.api.PlayerLocaleQuery
import gg.grounds.proxy.api.PlayerSessionQuery
import gg.grounds.proxy.api.PlayerSessionTransfer
import gg.grounds.proxy.api.ProxyServiceRegistry
import gg.grounds.region.PreferredRegionListener
import gg.grounds.region.PreferredRegionPolicy
import gg.grounds.region.RegionCatalog
import java.nio.file.Path
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import org.slf4j.Logger

@Plugin(
    id = "plugin-player",
    name = "Grounds Player Plugin",
    version = BuildInfo.VERSION,
    description = "A plugin which manages player related actions and data transactions",
    authors = ["Grounds Development Team and contributors"],
    url = "https://github.com/groundsgg/plugin-player",
    // plugin-proxy owns the ProxyServiceRegistry this plugin publishes its session lookup into.
    dependencies = [Dependency(id = "plugin-proxy"), Dependency(id = "floodgate", optional = true)],
)
class GroundsPluginPlayer
@Inject
constructor(
    private val proxy: ProxyServer,
    private val logger: Logger,
    @param:DataDirectory private val dataDirectory: Path,
) {
    private val playerPresenceService = PlayerPresenceService()
    private val playerLocaleCache = PlayerLocaleCache()
    private val localeConnectionListener =
        LocaleConnectionListener(playerLocaleCache, playerPresenceService)
    private val localeWriteExecutor =
        ThreadPoolExecutor(
            1,
            1,
            0,
            TimeUnit.SECONDS,
            ArrayBlockingQueue(128),
            Thread.ofPlatform().daemon().name("grounds-player-locale-write").factory(),
        )
    private val heartbeatScheduler =
        PlayerHeartbeatScheduler(this, proxy, logger, playerPresenceService)

    init {
        logger.info("Initialized plugin (plugin=plugin-player, version={})", BuildInfo.VERSION)
    }

    @Subscribe
    fun onInitialize(event: ProxyInitializeEvent) {
        val messages = MessagesConfigLoader(logger, dataDirectory).loadOrCreate()
        val translations =
            Translations.forBundleWithSystemRenderer(
                "gg.grounds.player.messages",
                javaClass.classLoader,
                systemRenderer = VelocitySystemMessages.renderer,
            )
        val serviceUrl = resolveServiceUrl()
        playerPresenceService.configure(serviceUrl)
        val floodgate = FloodgateLookup.create(logger)

        proxy.eventManager.register(
            this,
            PlayerConnectionListener(
                logger = logger,
                playerPresenceService = playerPresenceService,
                messages = messages,
                proxy = proxy,
                plugin = this,
            ),
        )

        // Publish the network-wide player lookup. plugin-proxy's ProxyService falls back to this
        // for
        // anyone who is not on this proxy — it is what lets chat and social reach across proxies.
        ProxyServiceRegistry.register(
            PlayerSessionQuery::class.java,
            PlayerSessionQueryImpl(playerPresenceService) { id -> proxy.getPlayer(id).orElse(null) },
        )
        ProxyServiceRegistry.register(
            PlayerSessionTransfer::class.java,
            PlayerSessionTransferImpl(proxy, playerPresenceService) { id ->
                floodgate?.isBedrock(id) == true
            },
        )

        // Per-player language: seed the cache on join, publish it to localized plugins (social),
        // and let the player change it with /lang.
        proxy.eventManager.register(this, localeConnectionListener)
        proxy.channelRegistrar.register(LocaleConnectionListener.CHANNEL)
        ProxyServiceRegistry.register(
            PlayerLocaleQuery::class.java,
            PlayerLocaleQueryImpl(playerLocaleCache),
        )
        proxy.commandManager.register(
            LangCommand.create(
                playerLocaleCache,
                playerPresenceService,
                logger,
                translations,
                localeWriteExecutor,
            ) {
                localeConnectionListener.refreshAfterWrite(it)
            }
        )

        registerLinkCommands(translations)
        registerEditionStamp(floodgate)
        registerPreferredRegion(floodgate)

        heartbeatScheduler.start()
        logger.info("Configured player presence client (serviceUrl={})", serviceUrl)
    }

    /**
     * Tells backends which of their players came from Bedrock, by stamping a property onto the
     * signed part of the forwarding payload.
     *
     * Only the Bedrock proxy carries Floodgate, so on the Java proxies there is nothing to ask and
     * the listener is not registered at all — rather than registered and answering "Java" for
     * everyone, which is the same outcome for more moving parts.
     */
    private fun registerEditionStamp(floodgate: FloodgateLookup?) {
        if (floodgate == null) {
            logger.debug("Floodgate not installed; backends see no edition marker from this proxy")
            return
        }
        proxy.eventManager.register(this, EditionStampListener(floodgate, logger))
        logger.info(
            "Marking authenticated player edition for backends ({})",
            EditionStampListener.PROPERTY,
        )
    }

    /**
     * Moves a joining player to the region they prefer when geo-steering put them elsewhere. The
     * catalogue and this proxy's continent come from the chart (`REGIONS`, `CONTINENT`); without
     * another region in the catalogue the listener never asks service-player.
     */
    private fun registerPreferredRegion(floodgate: FloodgateLookup?) {
        val catalog = RegionCatalog.parse(System.getenv("REGIONS"))
        val currentCode =
            PreferredRegionPolicy.currentCode(System.getenv("CONTINENT"), System.getenv("REGION"))
        proxy.eventManager.register(
            this,
            PreferredRegionListener(
                policy = PreferredRegionPolicy(catalog, currentCode),
                presence = playerPresenceService,
                // UUID shape alone is not authenticated edition evidence.
                isBedrock = { id -> floodgate?.isBedrock(id) == true },
                logger = logger,
            ),
        )
        logger.info(
            "Preferred-region redirect configured (region={}, catalogue={})",
            currentCode,
            catalog.regions.joinToString(",") { it.code },
        )
    }

    /**
     * /link + /unlink talk to forge over HTTP, which needs the platform context forge injects into
     * pushed workloads. Outside that context (a bare local proxy, say) the env vars are absent —
     * skip the commands rather than register ones that can only ever fail.
     */
    private fun registerLinkCommands(messages: Translations) {
        val forgeUrl = System.getenv("GROUNDS_FORGE_URL")?.trim()?.trimEnd('/')
        if (forgeUrl.isNullOrEmpty()) {
            logger.info("GROUNDS_FORGE_URL is not set; /link is unavailable")
            return
        }

        // Read the token per call, not once here: it comes from a mounted Secret and holding it in
        // a field is how credentials end up in logs.
        val client =
            ForgeLinkClient(
                forgeUrl = forgeUrl,
                tokenProvider = {
                    System.getenv("GROUNDS_TOKEN")?.trim()?.takeIf { it.isNotEmpty() }
                },
            )

        proxy.commandManager.register(LinkCommand.create(client, messages, logger))
        proxy.commandManager.register(LinkCommand.createUnlink(client, messages, logger))
        logger.info("Registered /link and /unlink (forgeUrl={})", forgeUrl)
    }

    @Subscribe
    fun onShutdown(event: ProxyShutdownEvent) {
        ProxyServiceRegistry.unregister(PlayerSessionQuery::class.java)
        ProxyServiceRegistry.unregister(PlayerSessionTransfer::class.java)
        ProxyServiceRegistry.unregister(PlayerLocaleQuery::class.java)
        localeWriteExecutor.shutdown()
        localeConnectionListener.close()
        playerLocaleCache.clear()
        heartbeatScheduler.stop()
        playerPresenceService.close()
    }

    /**
     * Where service-player answers. Required: a proxy that cannot reach presence cannot decide
     * whether a player may join, and failing at startup says so louder than every login failing.
     */
    private fun resolveServiceUrl(): String {
        return System.getenv("PLAYER_SERVICE_URL")?.takeIf { it.isNotBlank() }
            ?: error("Missing required environment variable PLAYER_SERVICE_URL")
    }
}

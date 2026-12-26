package gg.grounds.player.settings.minestom

import gg.grounds.minigame.minestom.SidebarLocale
import gg.grounds.minigame.minestom.SidebarVisibility
import gg.grounds.modules.get
import gg.grounds.player.settings.HubHooks
import gg.grounds.player.settings.PlayerPreferenceController
import gg.grounds.player.settings.PlayerSettingsClient
import gg.grounds.player.settings.SettingsDialog
import gg.grounds.player.settings.SettingsHooks
import gg.grounds.player.settings.SettingsLanguage
import gg.grounds.player.settings.SettingsMenu
import gg.grounds.player.settings.SettingsPlatform
import gg.grounds.player.settings.VoiceSettings
import gg.grounds.player.settings.sidebar.SidebarPreferenceController
import gg.grounds.runtime.GroundsModule
import gg.grounds.runtime.GroundsServerContext
import gg.grounds.runtime.ServerType
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import net.kyori.adventure.key.Key
import net.kyori.adventure.nbt.CompoundBinaryTag
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.HoverEvent
import net.minestom.server.MinecraftServer
import net.minestom.server.advancements.AdvancementAction
import net.minestom.server.advancements.AdvancementRoot
import net.minestom.server.advancements.AdvancementTab
import net.minestom.server.advancements.FrameType
import net.minestom.server.adventure.MinestomDataComponentValue.dataComponentValue
import net.minestom.server.command.builder.Command
import net.minestom.server.dialog.Dialog
import net.minestom.server.dialog.DialogAction
import net.minestom.server.dialog.DialogActionButton
import net.minestom.server.dialog.DialogAfterAction
import net.minestom.server.dialog.DialogBody
import net.minestom.server.dialog.DialogMetadata
import net.minestom.server.entity.Player
import net.minestom.server.event.Event
import net.minestom.server.event.EventNode
import net.minestom.server.event.player.AsyncPlayerConfigurationEvent
import net.minestom.server.event.player.PlayerCustomClickEvent
import net.minestom.server.event.player.PlayerDisconnectEvent
import net.minestom.server.event.player.PlayerPacketEvent
import net.minestom.server.event.player.PlayerSettingsChangeEvent
import net.minestom.server.event.player.PlayerSpawnEvent
import net.minestom.server.item.Material
import net.minestom.server.network.packet.client.common.ClientPongPacket
import net.minestom.server.network.packet.client.play.ClientAdvancementTabPacket
import net.minestom.server.network.packet.server.common.PingPacket
import net.minestom.server.network.packet.server.common.ShowDialogPacket
import net.minestom.server.network.packet.server.play.BundlePacket
import net.minestom.server.network.packet.server.play.CloseWindowPacket
import net.minestom.server.tag.Tag
import net.minestom.server.timer.Task
import net.minestom.server.timer.TaskSchedule

/**
 * `/settings` on every Minestom server: the lobby and the games. The menu itself is [SettingsMenu];
 * this module shows it as a Minestom dialog and hands it the dialog's clicks.
 *
 * On a lobby it also answers a bare `/region`, the menu on its region tab: the proxy keeps
 * `/region` everywhere else and hands the bare command on only from a lobby.
 */
class GroundsSettingsModule
internal constructor(private val createClient: () -> PlayerSettingsClient) : GroundsModule {
    constructor() : this({ PlayerSettingsClient.fromEnvironment() })

    override val id: String = MODULE_ID

    private val io =
        Executors.newFixedThreadPool(2) {
            Thread(it, "grounds-sidebar-settings").apply { isDaemon = true }
        }
    private var sidebar: SidebarPreferenceController<Player>? = null
    private var languages: PlayerPreferenceController<Player, String?>? = null
    private var invalidations: SettingsInvalidationSubscription? = null
    private var reconcile: Task? = null
    private var menu: SettingsMenu<Player>? = null
    private var node: EventNode<Event>? = null
    private var shortcutTab: AdvancementTab? = null
    private val commands = mutableListOf<Command>()

    override fun install(ctx: GroundsServerContext) {
        // Read per call, not once here: modules install in an order nobody declares, so the lobby
        // may register its hooks after this module installed.
        val hooks = { ctx.services.get<SettingsHooks>() }
        val client = createClient()
        val sidebar =
            SidebarPreferenceController<Player>(
                idOf = { it.uuid },
                read = client::sidebarEnabled,
                dispatch = { player, task -> MinestomSettings.dispatch(player, task::run) },
                apply = SidebarVisibility::setVisible,
                execute = { if (!io.isShutdown) runCatching { io.execute(it) } },
            )
        this.sidebar = sidebar
        val languages =
            PlayerPreferenceController<Player, String?>(
                idOf = { it.uuid },
                read = client::locale,
                dispatch = { player, task -> MinestomSettings.dispatch(player, task::run) },
                apply = { player, tag ->
                    MinestomSettings.languageLoaded(player, tag)
                    try {
                        hooks()?.languageSaved(player.uuid, tag)
                    } catch (failure: Exception) {
                        System.getLogger(GroundsSettingsModule::class.java.name)
                            .log(
                                System.Logger.Level.WARNING,
                                "Stored language hook failed (player=${player.uuid})",
                                failure,
                            )
                    }
                },
                execute = { if (!io.isShutdown) runCatching { io.execute(it) } },
            )
        this.languages = languages
        val refresh: (UUID) -> Unit = { id ->
            sidebar.refresh(id)
            languages.refresh(id)
        }
        val reconcile = {
            sidebar.reconcile()
            languages.reconcile()
        }
        val invalidations = SettingsInvalidationSubscription.fromEnvironment(refresh, reconcile)
        this.invalidations = invalidations
        io.execute {
            runCatching { invalidations.start() }
                .onFailure {
                    System.getLogger(GroundsSettingsModule::class.java.name)
                        .log(
                            System.Logger.Level.WARNING,
                            "Settings invalidations unavailable; periodic reconciliation remains active",
                            it,
                        )
                }
        }
        this.reconcile =
            MinecraftServer.getSchedulerManager()
                .buildTask(reconcile)
                .delay(TaskSchedule.seconds(60))
                .repeat(TaskSchedule.seconds(60))
                .schedule()
        val menu =
            SettingsMenu(
                MinestomSettings,
                client,
                SettingsMenu.messages { (it as? Player)?.getTag(CHAT_FONT_READY) == true },
                liveRegions = { hooks()?.liveRegions().orEmpty() },
                onLanguageSaved = languages::savedAndRefresh,
                voiceChat = { ctx.services.get<VoiceSettings>() },
                onSidebarSaved = sidebar::saved,
            )
        this.menu = menu
        fun openHub(player: Player, shortcut: Boolean = false) {
            val hub = if (ctx.serverType == ServerType.LOBBY) hooks() as? HubHooks else null
            if (hub == null) {
                if (shortcut) menu.openShortcut(player) else menu.open(player)
                return
            }
            menu.forget(player)
            var first = shortcut
            hub.openHub(
                player,
                { dialog ->
                    if (first) {
                        first = false
                        MinestomSettings.showHubShortcut(player, dialog)
                    } else MinestomSettings.show(player, dialog)
                },
                { menu.openFromHub(player) { openHub(player) } },
            )
        }
        // An empty advancements screen sends no OPENED_TAB packet. Keep a tab with a
        // background, but hide its unachieved root widget while Settings loads.
        val root =
            AdvancementRoot(
                    Component.empty(),
                    Component.empty(),
                    Material.COMPARATOR,
                    FrameType.TASK,
                    0f,
                    0f,
                    "grounds:gui/settings_shortcut",
                )
                .apply { setHidden(true) }
        val shortcutTab = MinecraftServer.getAdvancementManager().createTab(SHORTCUT_TAB, root)
        this.shortcutTab = shortcutTab
        val node = ctx.eventNode("grounds-settings")
        node.addListener(PlayerSpawnEvent::class.java) { shortcutTab.addViewer(it.player) }
        node.addListener(PlayerPacketEvent::class.java) { event ->
            val pong = event.packet as? ClientPongPacket
            if (pong != null) {
                MinestomSettings.dispatch(event.player) {
                    if (MinestomSettings.acceptPong(event.player, pong.id()))
                        event.isCancelled = true
                }
                return@addListener
            }
            val packet = event.packet as? ClientAdvancementTabPacket ?: return@addListener
            if (packet.action() == AdvancementAction.OPENED_TAB) {
                event.isCancelled = true
                MinestomSettings.dispatch(event.player) {
                    if (MinestomSettings.beginShortcut(event.player))
                        openHub(event.player, shortcut = true)
                }
            } else {
                MinestomSettings.dispatch(event.player) {
                    if (MinestomSettings.cancelShortcut(event.player)) menu.forget(event.player)
                }
            }
        }
        node.addListener(PlayerCustomClickEvent::class.java) { menu.onClick(it.player, it.key) }
        node.addListener(AsyncPlayerConfigurationEvent::class.java) {
            val visibilityRead = sidebar.connect(it.player)
            val languageRead = languages.connect(it.player)
            visibilityRead.run()
            languageRead.run()
        }
        node.addListener(PlayerDisconnectEvent::class.java) {
            MinestomSettings.forgetShortcut(it.player)
            shortcutTab.removeViewer(it.player)
            sidebar.disconnect(it.player)
            languages.disconnect(it.player)
            menu.forget(it.player)
        }
        node.addListener(PlayerSettingsChangeEvent::class.java) { event ->
            val player = event.player
            player.scheduleNextTick {
                if (
                    this.languages === languages &&
                        MinecraftServer.getConnectionManager()
                            .getOnlinePlayerByUuid(player.uuid) === player
                )
                    SidebarLocale.refresh(player)
            }
        }
        // ctx.eventNode only creates the node; nothing fires until it hangs off the global handler.
        MinecraftServer.getGlobalEventHandler().addChild(node)
        this.node = node
        register("settings") { menu.open(it) }
        if (ctx.serverType == ServerType.LOBBY) {
            register("menu") { openHub(it) }
            register("region") { menu.open(it, SettingsMenu.Tab.REGION) }
        }
    }

    override fun stop() {
        reconcile?.cancel()
        reconcile = null
        sidebar?.close()
        sidebar = null
        languages?.close()
        languages = null
        invalidations?.close()
        invalidations = null
        io.shutdownNow()
        commands.forEach(MinecraftServer.getCommandManager()::unregister)
        commands.clear()
        node?.let(MinecraftServer.getGlobalEventHandler()::removeChild)
        node = null
        shortcutTab?.let { MinecraftServer.getAdvancementManager().removeTab(SHORTCUT_TAB) }
        shortcutTab = null
        menu?.close()
        menu = null
    }

    private fun register(name: String, open: (Player) -> Unit) {
        val command =
            Command(name).apply {
                setDefaultExecutor { sender, _ ->
                    (sender as? Player)?.let { player ->
                        MinestomSettings.clearShortcut(player)
                        open(player)
                    }
                }
            }
        MinecraftServer.getCommandManager().register(command)
        commands += command
    }

    companion object {
        const val MODULE_ID = "grounds.settings"
        private const val SHORTCUT_TAB = "grounds:settings"

        /** Set by plugin-chat once the proxy confirmed the player's pack draws the chat logo. */
        private val CHAT_FONT_READY = Tag.Boolean("grounds:chat-font-ready")
    }
}

internal object MinestomSettings : SettingsPlatform<Player> {
    override fun outlineHover(marker: Component) =
        HoverEvent.showItem(
            Key.key("minecraft", "paper"),
            1,
            mapOf(
                Key.key("minecraft", "item_name") to dataComponentValue(marker),
                Key.key("minecraft", "tooltip_style") to dataComponentValue("grounds:control"),
            ),
        )

    private val LANGUAGE = Tag.Transient<SettingsLanguage>("grounds:settings-loaded-language")

    internal fun languageLoaded(player: Player, stored: String?) {
        SidebarLocale.set(player, stored)
        player.setTag(
            LANGUAGE,
            SettingsLanguage(
                stored,
                SidebarLocale.localeOf(player),
                player.locale ?: Locale.ENGLISH,
            ),
        )
    }

    override fun language(player: Player): SettingsLanguage? =
        player.getTag(LANGUAGE)?.let {
            SettingsLanguage(
                it.stored,
                SidebarLocale.localeOf(player),
                player.locale ?: Locale.ENGLISH,
            )
        }

    private val SHORTCUT_PENDING = Tag.Boolean("grounds:settings-shortcut-pending")
    private val SHORTCUT_CANCELLED = Tag.Boolean("grounds:settings-shortcut-cancelled")
    private val OPENING_DIALOG_ACTIVE = Tag.Boolean("grounds:settings-opening-dialog-active")
    private val CURRENT_PROBE_AWAIT = Tag.Integer("grounds:settings-shortcut-current-probe")
    private val OUTSTANDING_PROBES = Tag.Integer("grounds:settings-shortcut-probes").list()
    private val IGNORE_NEXT_ADV_CLOSED = Tag.Boolean("grounds:settings-shortcut-ignore-close")
    private val bridgeIds = AtomicInteger(Int.MIN_VALUE)
    private const val MAX_OUTSTANDING_PROBES = 64

    internal fun beginShortcut(player: Player): Boolean {
        // A Pong need not have a Closed when an earlier bundle already closed advancements.
        // A new client Open must never inherit that stale ignore marker.
        player.removeTag(IGNORE_NEXT_ADV_CLOSED)
        if (player.getTag(SHORTCUT_PENDING) == true || player.getTag(CURRENT_PROBE_AWAIT) != null)
            return false
        player.removeTag(SHORTCUT_CANCELLED)
        player.setTag(SHORTCUT_PENDING, true)
        return true
    }

    internal fun acceptPong(player: Player, id: Int): Boolean {
        val outstanding = player.getTag(OUTSTANDING_PROBES).orEmpty()
        if (id !in outstanding) return false
        val remaining = outstanding.filterNot { it == id }
        if (remaining.isEmpty()) player.removeTag(OUTSTANDING_PROBES)
        else player.setTag(OUTSTANDING_PROBES, remaining)
        // The client sends this Pong before processing CloseWindow in the same bundle. Keep old
        // probes across retries: their following synthetic Closed must not cancel a newer read.
        player.setTag(IGNORE_NEXT_ADV_CLOSED, true)
        if (player.getTag(CURRENT_PROBE_AWAIT) == id) player.removeTag(CURRENT_PROBE_AWAIT)
        return true
    }

    internal fun cancelShortcut(player: Player): Boolean {
        if (player.getTag(IGNORE_NEXT_ADV_CLOSED) == true) {
            player.removeTag(IGNORE_NEXT_ADV_CLOSED)
            return false
        }
        if (player.getTag(SHORTCUT_PENDING) != true && player.getTag(CURRENT_PROBE_AWAIT) == null)
            return false
        val dialogSent =
            player.getTag(OPENING_DIALOG_ACTIVE) == true ||
                player.getTag(CURRENT_PROBE_AWAIT) != null
        clearPhase(player)
        // Do not clear cancellation when dismissing sent loading (or Ready before its Pong).
        player.setTag(SHORTCUT_CANCELLED, true)
        if (dialogSent) player.closeDialog()
        return true
    }

    private fun clearPhase(player: Player) {
        player.removeTag(SHORTCUT_PENDING)
        player.removeTag(OPENING_DIALOG_ACTIVE)
        player.removeTag(CURRENT_PROBE_AWAIT)
        player.removeTag(IGNORE_NEXT_ADV_CLOSED)
    }

    internal fun clearShortcut(player: Player) {
        clearPhase(player)
        player.removeTag(SHORTCUT_CANCELLED)
        // Outstanding own probes still identify their ordered synthetic Closed after a UI retry.
    }

    internal fun forgetShortcut(player: Player) {
        clearShortcut(player)
        player.removeTag(OUTSTANDING_PROBES)
        player.removeTag(LANGUAGE)
    }

    override fun id(player: Player): UUID = player.uuid

    override fun isCurrent(player: Player): Boolean =
        MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(player.uuid) === player

    override fun dispatch(player: Player, action: () -> Unit) {
        if (player.acquirable().isLocal) action() else player.scheduleNextTick { action() }
    }

    override fun showOpening(player: Player, dialog: SettingsDialog) {
        if (
            player.getTag(SHORTCUT_CANCELLED) == true ||
                player.getTag(SHORTCUT_PENDING) != true ||
                player.getTag(OPENING_DIALOG_ACTIVE) == true
        )
            return
        player.setTag(OPENING_DIALOG_ACTIVE, true)
        val pingId = bridgeIds.getAndIncrement()
        player.setTag(CURRENT_PROBE_AWAIT, pingId)
        player.setTag(
            OUTSTANDING_PROBES,
            (player.getTag(OUTSTANDING_PROBES).orEmpty() + pingId).takeLast(MAX_OUTSTANDING_PROBES),
        )
        // Replace the advancement bridge with the real loading dialog in one client operation.
        player.sendPackets(
            BundlePacket(),
            PingPacket(pingId),
            CloseWindowPacket(0),
            ShowDialogPacket(Dialog.unwrap(dialog(dialog))),
            BundlePacket(),
        )
    }

    internal fun showHubShortcut(player: Player, dialog: SettingsDialog) {
        // The hub is ready immediately. Keep the probe until the synthetic Closed arrives.
        showOpening(player, dialog)
        player.removeTag(SHORTCUT_PENDING)
        player.removeTag(OPENING_DIALOG_ACTIVE)
    }

    override fun show(player: Player, dialog: SettingsDialog) {
        if (player.getTag(SHORTCUT_CANCELLED) == true) return
        player.removeTag(SHORTCUT_PENDING)
        player.removeTag(OPENING_DIALOG_ACTIVE)
        // Updating the existing dialog keeps its screen and cursor; never close the bridge here.
        player.showDialog(dialog(dialog))
    }

    override fun openFailed(player: Player) {
        if (player.getTag(SHORTCUT_PENDING) != true) return
        if (player.getTag(OPENING_DIALOG_ACTIVE) == true) close(player)
        else {
            clearShortcut(player)
            player.sendPacket(CloseWindowPacket(0))
        }
    }

    override fun close(player: Player) {
        clearShortcut(player)
        player.closeDialog()
    }

    override fun sendPluginMessage(player: Player, channel: String, message: ByteArray) =
        player.sendPluginMessage(channel, message)

    internal fun dialog(dialog: SettingsDialog): Dialog {
        val meta =
            DialogMetadata(
                if (dialog.titleInBody) Component.empty() else dialog.title,
                dialog.title,
                /* canCloseWithEscape = */ true,
                /* pause = */ false,
                // NONE keeps the dialog open after a body click (see SettingsDialog)
                DialogAfterAction.NONE,
                listOf(DialogBody.PlainMessage(dialog.body, dialog.width)),
                emptyList(),
            )
        val done =
            DialogActionButton(
                dialog.done,
                null,
                100,
                DialogAction.Custom(dialog.close, CompoundBinaryTag.empty()),
            )
        val back = dialog.back ?: return Dialog.Notice(meta, done)
        // Vanilla puts both actions in one footer and sends the second action on Escape.
        return Dialog.Confirmation(
            meta,
            DialogActionButton(
                back.first,
                null,
                100,
                DialogAction.Custom(back.second, CompoundBinaryTag.empty()),
            ),
            done,
        )
    }
}

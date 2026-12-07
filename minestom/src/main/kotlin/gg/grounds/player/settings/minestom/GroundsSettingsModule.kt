package gg.grounds.player.settings.minestom

import gg.grounds.minigame.minestom.SidebarLocale
import gg.grounds.minigame.minestom.SidebarVisibility
import gg.grounds.modules.get
import gg.grounds.player.settings.PlayerPreferenceController
import gg.grounds.player.settings.PlayerSettingsClient
import gg.grounds.player.settings.SettingsDialog
import gg.grounds.player.settings.SettingsHooks
import gg.grounds.player.settings.SettingsMenu
import gg.grounds.player.settings.SettingsPlatform
import gg.grounds.player.settings.VoiceSettings
import gg.grounds.player.settings.sidebar.SidebarPreferenceController
import gg.grounds.runtime.GroundsModule
import gg.grounds.runtime.GroundsServerContext
import gg.grounds.runtime.ServerType
import java.util.UUID
import java.util.concurrent.Executors
import net.kyori.adventure.nbt.CompoundBinaryTag
import net.kyori.adventure.text.Component
import net.minestom.server.MinecraftServer
import net.minestom.server.advancements.AdvancementAction
import net.minestom.server.advancements.AdvancementRoot
import net.minestom.server.advancements.AdvancementTab
import net.minestom.server.advancements.FrameType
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
import net.minestom.server.network.packet.client.play.ClientAdvancementTabPacket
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
                    SidebarLocale.set(player, tag)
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
            val packet = event.packet as? ClientAdvancementTabPacket ?: return@addListener
            if (packet.action() == AdvancementAction.OPENED_TAB) {
                event.isCancelled = true
                MinestomSettings.beginShortcut(event.player)
                menu.open(event.player)
            } else if (MinestomSettings.cancelShortcut(event.player)) {
                // Escape/Done during loading must also invalidate the pending menu read.
                menu.forget(event.player)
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
            MinestomSettings.clearShortcut(it.player)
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
    private val SHORTCUT_PENDING = Tag.Boolean("grounds:settings-shortcut-pending")
    private val SHORTCUT_CANCELLED = Tag.Boolean("grounds:settings-shortcut-cancelled")

    internal fun beginShortcut(player: Player) {
        player.removeTag(SHORTCUT_CANCELLED)
        player.setTag(SHORTCUT_PENDING, true)
    }

    internal fun cancelShortcut(player: Player): Boolean {
        if (player.getTag(SHORTCUT_PENDING) != true) return false
        player.removeTag(SHORTCUT_PENDING)
        // Also suppress a load whose owner callback had not run when Escape arrived.
        player.setTag(SHORTCUT_CANCELLED, true)
        return true
    }

    internal fun clearShortcut(player: Player) {
        player.removeTag(SHORTCUT_PENDING)
        player.removeTag(SHORTCUT_CANCELLED)
    }

    private fun dismissShortcut(player: Player) {
        if (player.getTag(SHORTCUT_PENDING) != true) return
        player.removeTag(SHORTCUT_PENDING)
        player.sendPacket(CloseWindowPacket(0))
    }

    override fun id(player: Player): UUID = player.uuid

    override fun isCurrent(player: Player): Boolean =
        MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(player.uuid) === player

    override fun dispatch(player: Player, action: () -> Unit) {
        player.scheduleNextTick { action() }
    }

    override fun show(player: Player, dialog: SettingsDialog) {
        if (player.getTag(SHORTCUT_CANCELLED) == true) return
        val rendered = dialog(dialog)
        if (player.getTag(SHORTCUT_PENDING) == true) {
            player.removeTag(SHORTCUT_PENDING)
            // A protocol bundle makes the client close the bridge and open Settings in one
            // operation, even if the network splits the payload between frames.
            player.sendPackets(
                BundlePacket(),
                CloseWindowPacket(0),
                ShowDialogPacket(Dialog.unwrap(rendered)),
                BundlePacket(),
            )
        } else {
            player.showDialog(rendered)
        }
    }

    override fun openFailed(player: Player) = dismissShortcut(player)

    override fun close(player: Player) = player.closeDialog()

    override fun sendPluginMessage(player: Player, channel: String, message: ByteArray) =
        player.sendPluginMessage(channel, message)

    internal fun dialog(dialog: SettingsDialog): Dialog {
        val meta =
            DialogMetadata(
                dialog.title,
                dialog.title,
                /* canCloseWithEscape = */ true,
                /* pause = */ false,
                // NONE keeps the dialog open after a body click (see SettingsDialog)
                DialogAfterAction.NONE,
                listOf(DialogBody.PlainMessage(dialog.body, dialog.width)),
                emptyList(),
            )
        return Dialog.Notice(
            meta,
            DialogActionButton(
                dialog.done,
                null,
                100,
                DialogAction.Custom(dialog.close, CompoundBinaryTag.empty()),
            ),
        )
    }
}

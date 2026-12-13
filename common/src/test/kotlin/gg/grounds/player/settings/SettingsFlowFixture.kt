package gg.grounds.player.settings

import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import net.kyori.adventure.audience.Audience
import net.kyori.adventure.identity.Identity
import net.kyori.adventure.key.Key
import net.kyori.adventure.pointer.Pointers
import net.kyori.adventure.text.Component

/** Real HTTP and rendered revision tokens; held writes make lifecycle races deterministic. */
internal class SettingsFlowFixture(temporary: Path) : AutoCloseable {
    val feedbackScheduler = ControlledFeedbackScheduler()
    var dispatchHandler: ((() -> Unit) -> Unit)? = null

    class Player(val id: UUID = UUID.randomUUID()) : Audience {
        var clientLocale: Locale = Locale.ENGLISH
        val messages = LinkedBlockingQueue<Component>()

        override fun pointers(): Pointers =
            Pointers.builder()
                .withStatic(Identity.UUID, id)
                .withDynamic(Identity.LOCALE) { clientLocale }
                .build()

        override fun sendMessage(message: Component) {
            messages.add(message)
        }
    }

    var current = Player()
    var platformLanguage: SettingsLanguage? = null
    val shown = LinkedBlockingQueue<SettingsDialog>()
    val closed = LinkedBlockingQueue<Player>()
    val requests = LinkedBlockingQueue<String>()
    val writes = LinkedBlockingQueue<Pair<String, String>>()
    val notifications = LinkedBlockingQueue<Player>()
    val entered = CompletableFuture<Unit>()
    val release = CompletableFuture<Unit>()
    @Volatile var beforeWrite: (String, String) -> Unit = { _, _ -> }
    @Volatile var hold = false
    @Volatile var loseResponse = false
    @Volatile var writeStatus: (String, String) -> Int = { _, _ -> 200 }
    @Volatile var readStatus = 200
    var chatFontReady = false
    val readinessRecipients = LinkedBlockingQueue<Audience>()
    @Volatile var beforeRead: (String) -> Unit = {}
    @Volatile var region: String? = null
    @Volatile var language: String? = "en"
    private val executor = Executors.newCachedThreadPool()
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            this.executor = this@SettingsFlowFixture.executor
            createContext("/") { exchange ->
                val path = exchange.requestURI.path
                requests.add("${exchange.requestMethod} $path")
                var status = readStatus
                val body =
                    if (exchange.requestMethod == "PUT") {
                        val raw = exchange.requestBody.reader().readText()
                        writes.add(path.substringAfterLast('/') to raw)
                        if (hold) {
                            entered.complete(Unit)
                            release.get(5, TimeUnit.SECONDS)
                        }
                        beforeWrite(path, raw)
                        status = writeStatus(path, raw)
                        val json = JsonParser.parseString(raw).asJsonObject
                        if (path.endsWith("/region"))
                            region = json["region"].takeUnless { it.isJsonNull }?.asString
                        if (path.endsWith("/locale"))
                            language = json["locale"].takeUnless { it.isJsonNull }?.asString
                        raw
                    } else {
                        val snapshot =
                            if (path.startsWith("/v1/social/")) SettingsSnapshotFixtures.social()
                            else SettingsSnapshotFixtures.player(locale = language, region = region)
                        beforeRead(path)
                        snapshot
                    }
                if (exchange.requestMethod == "PUT" && loseResponse) {
                    exchange.close()
                    return@createContext
                }
                val bytes = body.toByteArray()
                exchange.sendResponseHeaders(status, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
                exchange.close()
            }
            start()
        }
    val menu =
        SettingsMenu(
                object : SettingsPlatform<Player> {
                    override fun id(player: Player) = player.id

                    override fun language(player: Player) = platformLanguage

                    override fun isCurrent(player: Player) = player === current

                    override fun dispatch(player: Player, action: () -> Unit) {
                        dispatchHandler?.invoke(action) ?: action()
                    }

                    override fun show(player: Player, dialog: SettingsDialog) {
                        shown.add(dialog)
                    }

                    override fun close(player: Player) {
                        closed.add(player)
                    }

                    override fun sendPluginMessage(
                        player: Player,
                        channel: String,
                        message: ByteArray,
                    ) {
                        notifications.add(player)
                    }
                },
                PlayerSettingsClient(
                    "http://127.0.0.1:${server.address.port}",
                    "http://127.0.0.1:${server.address.port}",
                    temporary.resolve("flow-token").also {
                        Files.writeString(it, "test-workload-token")
                    },
                ),
                SettingsMenu.messages {
                    readinessRecipients.add(it)
                    chatFontReady
                },
            )
            .also { it.feedbackScheduler = feedbackScheduler }

    fun dialog(): SettingsDialog =
        checkNotNull(shown.poll(5, TimeUnit.SECONDS)) { "Missing dialog" }

    fun open(tab: SettingsMenu.Tab = SettingsMenu.Tab.GENERAL): SettingsDialog {
        menu.open(current, tab)
        return dialog()
    }

    fun token(dialog: SettingsDialog, x: Int, y: Int): Key =
        checkNotNull(ClientSim.clickAt(dialog.body, x, y)) { "No control at $x,$y" }

    fun click(dialog: SettingsDialog, x: Int, y: Int): SettingsDialog {
        menu.onClick(current, token(dialog, x, y))
        return dialog()
    }

    fun token(dialog: SettingsDialog, hover: String): Key =
        checkNotNull(
            ClientSim.lines(dialog.body)
                .flatten()
                .first {
                    it.hover?.let(
                        net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
                            .plainText()::serialize
                    ) == hover && it.click != null
                }
                .click
        )

    fun click(dialog: SettingsDialog, hover: String): SettingsDialog {
        menu.onClick(current, token(dialog, hover))
        return dialog()
    }

    fun pick(dialog: SettingsDialog, latitude: Double, longitude: Double): SettingsDialog {
        val (x, y) = WorldMap.project(latitude, longitude)
        // The displayed map includes its source sea border and is scaled332×132 to366×146.
        return click(
            dialog,
            9 + (x + 1) * 366 / 332,
            SettingsRenderer.MAP_TOP + (y + 1) * 146 / 132,
        )
    }

    fun nextWrite(): Pair<String, String> = checkNotNull(writes.poll(5, TimeUnit.SECONDS))

    override fun close() {
        release.complete(Unit)
        menu.close()
        server.stop(0)
        executor.shutdownNow()
    }
}

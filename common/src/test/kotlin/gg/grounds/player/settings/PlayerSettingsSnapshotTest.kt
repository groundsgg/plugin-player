package gg.grounds.player.settings

import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFails
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class PlayerSettingsSnapshotTest {
    @TempDir lateinit var temporary: Path
    private val player = UUID.randomUUID()
    private val direct = Executor { it.run() }

    @Test
    fun `snapshots use their own service and decode every stored value`() =
        withClient { client, players, social ->
            players.body = json("""{"locale":"de-DE","region":"na","sidebar":false}""")
            social.body =
                json(
                    """{"friendRequests":false,"privateMessages":true,"globalChat":false,"mentionSounds":true,"friendAlerts":false,"partyInvites":true,"matchSounds":false,"voice":{"partyVoice":false,"hints":true}}"""
                )
            val personal =
                client.sendAsync(client.readPlayerSnapshot(player), direct).get(5, TimeUnit.SECONDS)
            assertEquals("de-DE", personal.locale)
            assertEquals("na", personal.region)
            assertEquals(false, personal.sidebar)
            val network =
                client.sendAsync(client.readSocialSnapshot(player), direct).get(5, TimeUnit.SECONDS)
            assertEquals(false, network.friendRequests)
            assertEquals(true, network.privateMessages)
            assertEquals(false, network.globalChat)
            assertEquals(true, network.mentionSounds)
            assertEquals(false, network.friendAlerts)
            assertEquals(true, network.partyInvites)
            assertEquals(false, network.matchSounds)
            assertEquals(VoicePreferences(false, true), network.voice)
            assertEquals(listOf("GET /v1/players/$player/settings"), players.requests.toList())
            assertEquals(
                listOf("GET /v1/social/players/$player/settings"),
                social.requests.toList(),
            )
            assertEquals(listOf("Bearer first-token"), players.authorization.toList())
            assertEquals(listOf("Bearer first-token"), social.authorization.toList())
        }

    @Test
    fun `explicit null locale and region follow player defaults`() =
        withClient { client, players, _ ->
            players.body = json(SettingsSnapshotFixtures.player(locale = null, region = null))
            val snapshot =
                client.sendAsync(client.readPlayerSnapshot(player), direct).get(5, TimeUnit.SECONDS)
            assertEquals(null, snapshot.locale)
            assertEquals(null, snapshot.region)
        }

    @Test
    fun `player snapshot rejects missing fields and incorrect types`() =
        withClient { client, players, _ ->
            val valid = json(SettingsSnapshotFixtures.player())
            for (field in listOf("locale", "region", "sidebar")) {
                players.body = valid.deepCopy().apply { remove(field) }
                assertFails("Missing $field must fail") {
                    client.sendAsync(client.readPlayerSnapshot(player), direct).join()
                }
            }
            for ((field, value) in
                listOf(
                    "locale" to JsonPrimitive(true),
                    "region" to JsonPrimitive(42),
                    "sidebar" to JsonNull.INSTANCE,
                    "sidebar" to JsonPrimitive("true"),
                )) {
                players.body = valid.deepCopy().apply { add(field, value) }
                assertFails("Invalid $field must fail") {
                    client.sendAsync(client.readPlayerSnapshot(player), direct).join()
                }
            }
        }

    @Test
    fun `social snapshot rejects every missing field and invalid voice values`() =
        withClient { client, _, social ->
            val valid = json(SettingsSnapshotFixtures.social())
            for (field in
                listOf(
                    "friendRequests",
                    "privateMessages",
                    "globalChat",
                    "mentionSounds",
                    "friendAlerts",
                    "partyInvites",
                    "matchSounds",
                    "voice",
                )) {
                social.body = valid.deepCopy().apply { remove(field) }
                assertFails("Missing $field must fail") {
                    client.sendAsync(client.readSocialSnapshot(player), direct).join()
                }
            }
            for (field in
                listOf(
                    "friendRequests",
                    "privateMessages",
                    "globalChat",
                    "mentionSounds",
                    "friendAlerts",
                    "partyInvites",
                    "matchSounds",
                )) {
                for (value in listOf(JsonNull.INSTANCE, JsonPrimitive("true"), JsonPrimitive(1))) {
                    social.body = valid.deepCopy().apply { add(field, value) }
                    assertFails("Invalid $field must fail") {
                        client.sendAsync(client.readSocialSnapshot(player), direct).join()
                    }
                }
            }
            for (field in listOf("partyVoice", "hints")) {
                social.body = valid.deepCopy().apply { getAsJsonObject("voice").remove(field) }
                assertFails("Missing voice.$field must fail") {
                    client.sendAsync(client.readSocialSnapshot(player), direct).join()
                }
                social.body =
                    valid.deepCopy().apply { getAsJsonObject("voice").addProperty(field, "true") }
                assertFails("Invalid voice.$field must fail") {
                    client.sendAsync(client.readSocialSnapshot(player), direct).join()
                }
            }
            for (value in listOf(JsonNull.INSTANCE, JsonPrimitive(true))) {
                social.body = valid.deepCopy().apply { add("voice", value) }
                assertFails("Invalid voice object must fail") {
                    client.sendAsync(client.readSocialSnapshot(player), direct).join()
                }
            }
        }

    @Test
    fun `snapshot errors fail without individual read fallbacks and tokens rotate per request`() =
        withClient { client, players, social ->
            players.status = 503
            social.status = 404
            assertFails { client.sendAsync(client.readPlayerSnapshot(player), direct).join() }
            assertFails { client.sendAsync(client.readSocialSnapshot(player), direct).join() }
            Files.writeString(temporary.resolve("token"), "second-token")
            social.status = 200
            client.sendAsync(client.readSocialSnapshot(player), direct).join()
            assertEquals(listOf("GET /v1/players/$player/settings"), players.requests.toList())
            assertEquals(
                List(2) { "GET /v1/social/players/$player/settings" },
                social.requests.toList(),
            )
            assertEquals(
                listOf("Bearer first-token", "Bearer second-token"),
                social.authorization.toList(),
            )
        }

    private fun withClient(test: (PlayerSettingsClient, Backend, Backend) -> Unit) {
        val token = temporary.resolve("token")
        Files.writeString(token, "first-token")
        Backend(json(SettingsSnapshotFixtures.player())).use { players ->
            Backend(json(SettingsSnapshotFixtures.social())).use { social ->
                test(PlayerSettingsClient(players.url, social.url, token), players, social)
            }
        }
    }

    private fun json(body: String) = JsonParser.parseString(body).asJsonObject

    private class Backend(@Volatile var body: JsonObject) : AutoCloseable {
        @Volatile var status = 200
        val requests = LinkedBlockingQueue<String>()
        val authorization = LinkedBlockingQueue<String>()
        private val server =
            HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                createContext("/") { exchange ->
                    requests.add("${exchange.requestMethod} ${exchange.requestURI.path}")
                    authorization.add(exchange.requestHeaders.getFirst("Authorization"))
                    val bytes = body.toString().toByteArray()
                    exchange.sendResponseHeaders(status, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                    exchange.close()
                }
                start()
            }
        val url
            get() = "http://127.0.0.1:${server.address.port}"

        override fun close() = server.stop(0)
    }
}

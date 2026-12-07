package gg.grounds.player.settings

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** The per-player REST settings stored by service-player and service-social. */
class PlayerSettingsClient(
    private val playerServiceUrl: String,
    private val socialServiceUrl: String,
    private val tokenFile: Path,
) {
    private val http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build()

    internal enum class Flag(val path: String) {
        SIDEBAR("sidebar"),
        FRIEND_REQUESTS("friend-requests"),
        PRIVATE_MESSAGES("private-messages"),
        GLOBAL_CHAT("global-chat"),
        MENTION_SOUNDS("mention-sounds"),
        FRIEND_ALERTS("friend-alerts"),
        PARTY_INVITES("party-invites"),
        MATCH_SOUND("match-sounds"),
    }

    internal class Request<T>(val build: () -> HttpRequest, val decode: (JsonObject) -> T)

    internal data class PlayerSnapshot(
        val locale: String?,
        val region: String?,
        val sidebar: Boolean,
    )

    internal data class SocialSnapshot(
        val friendRequests: Boolean,
        val privateMessages: Boolean,
        val globalChat: Boolean,
        val mentionSounds: Boolean,
        val friendAlerts: Boolean,
        val partyInvites: Boolean,
        val matchSounds: Boolean,
        val voice: VoicePreferences,
    )

    internal fun readPlayerSnapshot(player: UUID) =
        Request({ get("$playerServiceUrl/v1/players/$player/settings") }) { body ->
            PlayerSnapshot(
                locale = requiredNullableString(body, "locale"),
                region = requiredNullableString(body, "region"),
                sidebar = requiredBoolean(body, "sidebar"),
            )
        }

    internal fun readSocialSnapshot(player: UUID) =
        Request({ get("$socialServiceUrl/v1/social/players/$player/settings") }) { body ->
            val voice = body.get("voice")
            require(voice != null && voice.isJsonObject) {
                "Invalid settings snapshot field: voice"
            }
            SocialSnapshot(
                friendRequests = requiredBoolean(body, "friendRequests"),
                privateMessages = requiredBoolean(body, "privateMessages"),
                globalChat = requiredBoolean(body, "globalChat"),
                mentionSounds = requiredBoolean(body, "mentionSounds"),
                friendAlerts = requiredBoolean(body, "friendAlerts"),
                partyInvites = requiredBoolean(body, "partyInvites"),
                matchSounds = requiredBoolean(body, "matchSounds"),
                voice =
                    VoicePreferences(
                        requiredBoolean(voice.asJsonObject, "partyVoice"),
                        requiredBoolean(voice.asJsonObject, "hints"),
                    ),
            )
        }

    private fun requiredBoolean(body: JsonObject, name: String): Boolean {
        val value = body.get(name)
        require(value != null && value.isJsonPrimitive && value.asJsonPrimitive.isBoolean) {
            "Invalid settings snapshot boolean: $name"
        }
        return value.asBoolean
    }

    private fun requiredNullableString(body: JsonObject, name: String): String? {
        val value = body.get(name)
        require(
            value != null &&
                (value.isJsonNull || value.isJsonPrimitive && value.asJsonPrimitive.isString)
        ) {
            "Invalid settings snapshot nullable string: $name"
        }
        return if (value.isJsonNull) null else value.asString
    }

    /** The stored language tag, or null when the player follows their client's language. */
    fun locale(player: UUID): String? = send(readLocale(player))

    /** Stores [locale]; null clears it, so the client's own language applies again. */
    fun setLocale(player: UUID, locale: String?) = send(writeLocale(player, locale))

    /** The stored region code (`eu`, `na`, ...), or null when the player takes the nearest. */
    fun region(player: UUID): String? = send(readRegion(player))

    /** Stores [region]; null clears it, so the geo-steered nearest region applies again. */
    fun setRegion(player: UUID, region: String?) = send(writeRegion(player, region))

    fun sidebarEnabled(player: UUID): Boolean = send(readFlag(player, Flag.SIDEBAR))

    fun setSidebarEnabled(player: UUID, enabled: Boolean) =
        send(writeFlag(player, Flag.SIDEBAR, enabled))

    fun friendRequestsEnabled(player: UUID): Boolean = send(readFlag(player, Flag.FRIEND_REQUESTS))

    fun setFriendRequestsEnabled(player: UUID, enabled: Boolean) =
        send(writeFlag(player, Flag.FRIEND_REQUESTS, enabled))

    fun privateMessagesEnabled(player: UUID): Boolean =
        send(readFlag(player, Flag.PRIVATE_MESSAGES))

    fun setPrivateMessagesEnabled(player: UUID, enabled: Boolean) =
        send(writeFlag(player, Flag.PRIVATE_MESSAGES, enabled))

    fun globalChatEnabled(player: UUID): Boolean = send(readFlag(player, Flag.GLOBAL_CHAT))

    fun setGlobalChatEnabled(player: UUID, enabled: Boolean) =
        send(writeFlag(player, Flag.GLOBAL_CHAT, enabled))

    fun mentionSoundsEnabled(player: UUID): Boolean = send(readFlag(player, Flag.MENTION_SOUNDS))

    fun setMentionSoundsEnabled(player: UUID, enabled: Boolean) =
        send(writeFlag(player, Flag.MENTION_SOUNDS, enabled))

    fun alertEnabled(player: UUID, setting: String): Boolean =
        send(readEnabled(socialSettingsUrl(player, setting)))

    fun setAlertEnabled(player: UUID, setting: String, value: Boolean) =
        send(writeEnabled(socialSettingsUrl(player, setting), value))

    fun voicePreferences(player: UUID): VoicePreferences = send(readVoice(player))

    fun setVoicePreferences(player: UUID, preferences: VoicePreferences) =
        send(writeVoice(player, preferences))

    internal fun readLocale(player: UUID) =
        readString(playerSettingsUrl(player, "locale"), "locale")

    internal fun writeLocale(player: UUID, locale: String?) =
        writeString(playerSettingsUrl(player, "locale"), "locale", locale)

    internal fun readRegion(player: UUID) =
        readString(playerSettingsUrl(player, "region"), "region")

    internal fun writeRegion(player: UUID, region: String?) =
        writeString(playerSettingsUrl(player, "region"), "region", region)

    internal fun readFlag(player: UUID, flag: Flag) = readEnabled(flagUrl(player, flag))

    internal fun writeFlag(player: UUID, flag: Flag, value: Boolean) =
        writeEnabled(flagUrl(player, flag), value)

    internal fun readVoice(player: UUID) =
        Request({ get(socialSettingsUrl(player, "voice")) }) {
            VoicePreferences(it.get("partyVoice").asBoolean, it.get("hints").asBoolean)
        }

    internal fun writeVoice(player: UUID, preferences: VoicePreferences) =
        write(socialSettingsUrl(player, "voice")) {
            addProperty("partyVoice", preferences.partyVoice)
            addProperty("hints", preferences.hints)
        }

    private fun flagUrl(player: UUID, flag: Flag) =
        if (flag == Flag.SIDEBAR) playerSettingsUrl(player, flag.path)
        else socialSettingsUrl(player, flag.path)

    private fun playerSettingsUrl(player: UUID, setting: String) =
        "$playerServiceUrl/v1/players/$player/$setting"

    private fun socialSettingsUrl(player: UUID, setting: String) =
        "$socialServiceUrl/v1/social/players/$player/$setting/settings"

    private fun readEnabled(url: String) = Request({ get(url) }) { it.get("enabled").asBoolean }

    private fun writeEnabled(url: String, value: Boolean) =
        write(url) { addProperty("enabled", value) }

    private fun readString(url: String, property: String) =
        Request({ get(url) }) { body ->
            body.get(property)?.takeUnless { it.isJsonNull }?.asString?.takeIf { it.isNotBlank() }
        }

    private fun writeString(url: String, property: String, value: String?) =
        write(url) { addProperty(property, value) }

    private fun write(url: String, body: JsonObject.() -> Unit) =
        Request({ put(url, JsonObject().apply(body)) }) { Unit }

    private fun get(url: String) = request(url).GET().build()

    private fun put(url: String, body: JsonObject) =
        request(url)
            .header("Content-Type", "application/json")
            .PUT(HttpRequest.BodyPublishers.ofString(body.toString()))
            .build()

    // The token is projected and rotated by the kubelet, so it is read per request.
    private fun request(url: String) =
        HttpRequest.newBuilder(URI.create(url))
            .timeout(TIMEOUT)
            .header("Authorization", "Bearer ${Files.readString(tokenFile).trim()}")

    /** The synchronous callers already own their I/O boundary. */
    private fun <T> send(operation: Request<T>): T =
        operation.decode(body(http.send(operation.build(), HttpResponse.BodyHandlers.ofString())))

    /**
     * Only request preparation needs a worker. Java's HTTP client owns the asynchronous transport.
     */
    internal fun <T> sendAsync(operation: Request<T>, worker: Executor): CompletableFuture<T> =
        CompletableFuture.supplyAsync(operation.build, worker)
            .thenCompose { request ->
                val transport = http.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                transport
                    .copy()
                    .orTimeout(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
                    .whenComplete { _, failure ->
                        // Bound the complete body as well as time to response headers.
                        if (failure is TimeoutException) transport.cancel(true)
                    }
            }
            .thenApply { operation.decode(body(it)) }

    private fun body(response: HttpResponse<String>): JsonObject {
        check(response.statusCode() in 200..299) {
            "${response.request().method()} ${response.uri()} answered ${response.statusCode()}"
        }
        val body = response.body()
        return if (body.isBlank()) JsonObject() else JsonParser.parseString(body).asJsonObject
    }

    companion object {
        private val TIMEOUT = Duration.ofSeconds(3)

        fun fromEnvironment(env: Map<String, String> = System.getenv()) =
            PlayerSettingsClient(
                playerServiceUrl = env["PLAYER_SERVICE_URL"] ?: "http://service-player:9000",
                socialServiceUrl = env["SOCIAL_SERVICE_URL"] ?: "http://service-social:9000",
                tokenFile = Path.of(env["GROUNDS_TOKEN_FILE"] ?: "/var/run/secrets/grounds/token"),
            )
    }
}

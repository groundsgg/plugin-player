package gg.grounds.player.presence

import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.time.Instant
import java.util.UUID
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * service-player's HTTP API, as this proxy uses it.
 *
 * Nothing here throws. Every lookup runs on the command path — `/msg`, tab-complete, a join — and
 * an exception on Velocity's event loop is worse than not knowing the answer, so a failure resolves
 * to the method's documented "unknown" (null, an empty list, false). Login is the exception that
 * proves it: it reports *why* it failed, because "the player may not join" and "I could not ask"
 * lead the caller to different behaviour.
 *
 * Calls are synchronous with a short timeout. The presence service is one hop away in the same
 * cluster, and the alternative — letting a join wait on an unbounded call — is what the timeout
 * exists to prevent.
 */
class HttpPlayerPresenceClient(
    baseUrl: String,
    private val tokenProvider: () -> String? = WorkloadToken::load,
    httpClient: HttpClient = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build(),
) : AutoCloseable {

    private val baseUrl = normalizeBaseUrl(baseUrl)
    private val transport = PresenceHttpTransport(httpClient)
    private val mapper = JsonMapper.builder().build()

    /**
     * Claims the network-wide session for a player.
     *
     * 409 is the network refusing a second login, which is an answer rather than a failure. A
     * timeout or 5xx is [PlayerLoginResult.Unavailable]: the proxy has learned nothing, and letting
     * the player in anyway is a decision for the caller to make knowingly.
     */
    fun tryLogin(
        playerId: UUID,
        playerName: String = "",
        proxyId: String = "",
        region: String = "",
    ): PlayerLoginResult {
        val response =
            transport.send {
                val body =
                    mapper.writeValueAsString(
                        mapOf(
                            "playerId" to playerId.toString(),
                            "playerName" to playerName,
                            "proxyId" to proxyId,
                            "region" to region,
                        )
                    )
                request("/v1/players/sessions")
                    .header("Content-Type", APPLICATION_JSON)
                    .POST(HttpRequest.BodyPublishers.ofString(body))
            } ?: return PlayerLoginResult.Unavailable("presence service did not answer")

        return when (response.statusCode()) {
            201 -> PlayerLoginResult.Accepted
            409 -> PlayerLoginResult.AlreadyOnline
            400 -> PlayerLoginResult.Invalid(problemDetail(response.body()))
            in 500..599 -> PlayerLoginResult.Unavailable(problemDetail(response.body()))
            else -> PlayerLoginResult.Error("unexpected status ${response.statusCode()}")
        }
    }

    /** Claims the final authenticated profile under a per-connection fencing UUID. */
    fun claimExactSession(
        playerId: UUID,
        sessionId: UUID,
        playerName: String,
        proxyId: String,
        region: String,
    ): ExactPlayerLoginResult {
        val deadline = PresenceDeadline()
        val claimRequest = {
            val body =
                mapper.writeValueAsString(
                    mapOf(
                        "playerId" to playerId.toString(),
                        "sessionId" to sessionId.toString(),
                        "playerName" to playerName,
                        "proxyId" to proxyId,
                        "region" to region,
                    )
                )
            request("/v2/players/sessions")
                .header("Content-Type", APPLICATION_JSON)
                .POST(HttpRequest.BodyPublishers.ofString(body))
        }
        var response: HttpResponse<String>? = null
        var attempts = 0
        while (attempts < EXACT_CLAIM_ATTEMPTS && deadline.remaining() > 0) {
            val current = transport.send(deadline, claimRequest)
            attempts++
            response = current
            if (current != null && current.statusCode() !in 500..599) break
        }
        val finalResponse = response
        if (finalResponse == null || finalResponse.statusCode() in 500..599) {
            // The first request may have committed while its response was lost. This random ID is
            // unique to this connection, so an exact cleanup cannot touch a later connection.
            transport.cleanup(deadline, listOf(logoutRequest(playerId, sessionId)))
            return ExactPlayerLoginResult.Unavailable(
                finalResponse?.let { problemDetail(it.body()) } ?: "presence service did not answer"
            )
        }
        return when (finalResponse.statusCode()) {
            201 -> {
                val json = parse(finalResponse.body())
                val returnedId =
                    runCatching { UUID.fromString(json?.get("sessionId")?.asString()) }.getOrNull()
                val expiry = json?.get("leaseExpiresAt")?.asString()
                if (returnedId == sessionId && expiry != null) {
                    ExactPlayerLoginResult.Accepted(
                        AdmittedPlayerSession(sessionId, parseInstantMillis(expiry))
                    )
                } else
                    ExactPlayerLoginResult.Error(
                        "presence service returned an invalid session lease"
                    )
            }
            409 -> ExactPlayerLoginResult.AlreadyOnline
            in 500..599 -> ExactPlayerLoginResult.Unavailable(problemDetail(finalResponse.body()))
            else -> ExactPlayerLoginResult.Error("unexpected status ${finalResponse.statusCode()}")
        }
    }

    /** Renew exact profile/session pairs. A missing lease is a fence signal to the caller. */
    fun heartbeatExactSessions(sessions: Collection<Pair<UUID, UUID>>): PlayerHeartbeatResult {
        val response =
            transport.send {
                val body =
                    mapper.writeValueAsString(
                        mapOf(
                            "sessions" to
                                sessions.map { (playerId, sessionId) ->
                                    mapOf(
                                        "playerId" to playerId.toString(),
                                        "sessionId" to sessionId.toString(),
                                    )
                                }
                        )
                    )
                request("/v2/players/sessions/heartbeats")
                    .header("Content-Type", APPLICATION_JSON)
                    .POST(HttpRequest.BodyPublishers.ofString(body))
            }
                ?: return PlayerHeartbeatResult(
                    false,
                    "presence service did not answer",
                    0,
                    sessions.size,
                )
        if (response.statusCode() != 200)
            return PlayerHeartbeatResult(false, problemDetail(response.body()), 0, sessions.size)
        return heartbeatResult(response.body(), sessions.size)
    }

    private fun logoutRequest(playerId: UUID, sessionId: UUID): PresenceRequest = {
        request("/v2/players/$playerId/session?sessionId=$sessionId").DELETE()
    }

    fun logoutExactSession(playerId: UUID, sessionId: UUID): PlayerLogoutResult {
        val response =
            transport.send(request = logoutRequest(playerId, sessionId))
                ?: return PlayerLogoutResult.Failed("presence service did not answer")
        return when (response.statusCode()) {
            204 -> PlayerLogoutResult.Removed
            404 -> PlayerLogoutResult.NotFound
            else -> PlayerLogoutResult.Failed("unexpected status ${response.statusCode()}")
        }
    }

    fun updateExactSessionServer(playerId: UUID, sessionId: UUID, serverName: String): Boolean {
        val response =
            transport.send {
                val body =
                    mapper.writeValueAsString(
                        mapOf("sessionId" to sessionId.toString(), "serverName" to serverName)
                    )
                request("/v2/players/$playerId/session/server")
                    .header("Content-Type", APPLICATION_JSON)
                    .PUT(HttpRequest.BodyPublishers.ofString(body))
            } ?: return false
        return response.statusCode() == 204
    }

    fun issueHandoff(
        playerId: UUID,
        sessionId: UUID,
        boundedAdmission: Boolean = false,
    ): SessionHandoff? {
        val response =
            transport.send {
                val body =
                    mapper.writeValueAsString(
                        mapOf(
                            "sessionId" to sessionId.toString(),
                            "boundedAdmission" to boundedAdmission,
                        )
                    )
                request("/v2/players/$playerId/session/transfer")
                    .header("Content-Type", APPLICATION_JSON)
                    .POST(HttpRequest.BodyPublishers.ofString(body))
            } ?: return null
        if (response.statusCode() != 201) return null
        val json = parse(response.body()) ?: return null
        val token = json.get("token")?.asString()?.takeIf(String::isNotBlank) ?: return null
        val expiry = json.get("expiresAt")?.asString() ?: return null
        return SessionHandoff(token, parseInstantMillis(expiry))
    }

    private fun abortHandoffRequest(
        playerId: UUID,
        token: String,
        connectionId: UUID,
        proxyId: String,
    ): PresenceRequest = {
        val body =
            mapper.writeValueAsString(
                mapOf(
                    "playerId" to playerId.toString(),
                    "handoffToken" to token,
                    "connectionId" to connectionId.toString(),
                    "destinationProxyId" to proxyId,
                )
            )
        request("/v2/players/sessions/transfer/admission/abort")
            .header("Content-Type", APPLICATION_JSON)
            .POST(HttpRequest.BodyPublishers.ofString(body))
    }

    fun consumeHandoff(
        playerId: UUID,
        sessionId: UUID,
        token: String,
        playerName: String,
        proxyId: String,
        region: String,
        admissionConnectionId: UUID? = null,
    ): ExactPlayerLoginResult {
        val deadline = PresenceDeadline()
        fun cleanup() =
            transport.cleanup(
                deadline,
                buildList {
                    if (admissionConnectionId != null)
                        add(abortHandoffRequest(playerId, token, admissionConnectionId, proxyId))
                    add(logoutRequest(playerId, sessionId))
                },
            )
        val response =
            transport.send(deadline) {
                val body =
                    mapper.writeValueAsString(
                        mapOf(
                            "playerId" to playerId.toString(),
                            "sessionId" to sessionId.toString(),
                            "handoffToken" to token,
                            "playerName" to playerName,
                            "proxyId" to proxyId,
                            "region" to region,
                            "connectionId" to admissionConnectionId?.toString(),
                        )
                    )
                request("/v2/players/sessions/transfer")
                    .header("Content-Type", APPLICATION_JSON)
                    .POST(HttpRequest.BodyPublishers.ofString(body))
            }
        if (response == null || response.statusCode() in 500..599) {
            cleanup()
            return ExactPlayerLoginResult.Unavailable(
                response?.let { problemDetail(it.body()) } ?: "presence service did not answer"
            )
        }
        return when (response.statusCode()) {
            201 -> {
                val json = parse(response.body())
                val returnedId =
                    runCatching { UUID.fromString(json?.get("sessionId")?.asString()) }.getOrNull()
                val expiry = json?.get("leaseExpiresAt")?.asString()
                if (returnedId == sessionId && expiry != null)
                    ExactPlayerLoginResult.Accepted(
                        AdmittedPlayerSession(sessionId, parseInstantMillis(expiry))
                    )
                else {
                    cleanup()
                    ExactPlayerLoginResult.Error(
                        "presence service returned an invalid transferred lease"
                    )
                }
            }
            409 -> ExactPlayerLoginResult.AlreadyOnline
            in 500..599 -> ExactPlayerLoginResult.Unavailable(problemDetail(response.body()))
            else -> ExactPlayerLoginResult.Error("unexpected status ${response.statusCode()}")
        }
    }

    /**
     * Releases this proxy's session for a player.
     *
     * [proxyId] scopes the delete to the session this proxy owns: a logout that raced a
     * proxy-to-proxy transfer must not remove the session the next proxy just created. Blank omits
     * the scope, which deletes unconditionally.
     */
    fun logout(playerId: UUID, proxyId: String = ""): PlayerLogoutResult {
        val query = if (proxyId.isBlank()) "" else "?proxyId=${encode(proxyId)}"
        val response =
            transport.send { request("/v1/players/$playerId/session$query").DELETE() }
                ?: return PlayerLogoutResult.Failed("presence service did not answer")

        return when (response.statusCode()) {
            204 -> PlayerLogoutResult.Removed
            404 -> PlayerLogoutResult.NotFound
            else -> PlayerLogoutResult.Failed("unexpected status ${response.statusCode()}")
        }
    }

    /** Keeps every session this proxy holds alive, in one call. */
    fun heartbeatBatch(playerIds: Collection<UUID>): PlayerHeartbeatResult {
        val response =
            transport.send {
                val body =
                    mapper.writeValueAsString(mapOf("playerIds" to playerIds.map(UUID::toString)))
                request("/v1/players/sessions/heartbeats")
                    .header("Content-Type", APPLICATION_JSON)
                    .POST(HttpRequest.BodyPublishers.ofString(body))
            }
                ?: return PlayerHeartbeatResult(
                    success = false,
                    message = "presence service did not answer",
                    updated = 0,
                    missing = playerIds.size,
                )

        if (response.statusCode() != 200) {
            return PlayerHeartbeatResult(
                success = false,
                message = problemDetail(response.body()),
                updated = 0,
                missing = playerIds.size,
            )
        }
        return heartbeatResult(response.body(), playerIds.size)
    }

    private fun heartbeatResult(body: String, requested: Int): PlayerHeartbeatResult {
        val json = parse(body)
        val updated =
            json?.get("updated")?.takeIf { it.isIntegralNumber && it.canConvertToInt() }?.asInt()
        val missing =
            json?.get("missing")?.takeIf { it.isIntegralNumber && it.canConvertToInt() }?.asInt()
        if (updated == null || missing == null || updated < 0 || missing < 0)
            return PlayerHeartbeatResult(
                false,
                "presence service returned an invalid heartbeat",
                0,
                requested,
            )
        return PlayerHeartbeatResult(true, "heartbeat accepted", updated, missing)
    }

    /** Who and where a player is, or null when they are not online or we could not ask. */
    fun getSession(playerId: UUID): PlayerSessionInfo? =
        readSession("/v1/players/$playerId/session")

    /** The session behind a name, matched case-insensitively. */
    fun resolveName(playerName: String): PlayerSessionInfo? =
        readSession("/v1/players/sessions?name=${encode(playerName)}")

    /** Tab-complete candidates. The server caps the count; a blank prefix returns nothing. */
    fun suggestNames(prefix: String, limit: Int): List<String> {
        val response =
            transport.send {
                request("/v1/players/names/suggestions?prefix=${encode(prefix)}&limit=$limit").GET()
            } ?: return emptyList()
        if (response.statusCode() != 200) return emptyList()
        val names = parse(response.body())?.get("playerNames") ?: return emptyList()
        return names.mapNotNull { it.asString() }
    }

    /** Records the backend server a player moved to. False means the move was not recorded. */
    fun updateServer(playerId: UUID, serverName: String): Boolean {
        val response =
            transport.send {
                val body = mapper.writeValueAsString(mapOf("serverName" to serverName))
                request("/v1/players/$playerId/session/server")
                    .header("Content-Type", APPLICATION_JSON)
                    .PUT(HttpRequest.BodyPublishers.ofString(body))
            } ?: return false
        return response.statusCode() == 204
    }

    /**
     * Players per backend server, network-wide. Null means the count is unknown — which is
     * deliberately distinct from a count of zero, because "nobody is online" is a number callers
     * will render.
     */
    fun countPlayersByServer(): ServerPlayerCounts? {
        val json = readJson("/v1/players/counts/servers") ?: return null
        val servers =
            json.get("servers")?.mapNotNull { entry ->
                val name = entry.get("serverName")?.asString() ?: return@mapNotNull null
                ServerPlayerCount(name, entry.get("players")?.asInt() ?: 0)
            } ?: emptyList()
        return ServerPlayerCounts(servers, json.get("total")?.asInt() ?: 0)
    }

    /** Players per proxy and region, network-wide. Null means unknown, as above. */
    fun countPlayersByProxy(): ProxyPlayerCounts? {
        val json = readJson("/v1/players/counts/proxies") ?: return null
        val proxies =
            json.get("proxies")?.mapNotNull { entry ->
                val id = entry.get("proxyId")?.asString() ?: return@mapNotNull null
                ProxyPlayerCount(
                    proxyId = id,
                    region = entry.get("region")?.asString()?.takeIf(String::isNotEmpty),
                    players = entry.get("players")?.asInt() ?: 0,
                )
            } ?: emptyList()
        return ProxyPlayerCounts(proxies, json.get("total")?.asInt() ?: 0)
    }

    /** The stored language tag, or null if unset or unavailable. */
    fun getLocale(playerId: UUID): String? = readLocale(playerId)?.tag

    /** The confirmed locale preference, or null if the lookup could not confirm one. */
    fun readLocale(playerId: UUID): StoredPlayerLocale? =
        storedLocale(readJson("/v1/players/$playerId/locale"))

    /**
     * Reads within the worker's admission deadline, including the projected token and response
     * body.
     */
    fun readLocale(
        playerId: UUID,
        reader: LocaleReader,
        remainingNanos: () -> Long,
    ): StoredPlayerLocale? {
        val request = request("/v1/players/$playerId/locale").GET()
        val response = reader.send(request, remainingNanos) ?: return null
        return if (response.statusCode() == 200) storedLocale(parse(response.body())) else null
    }

    private fun storedLocale(json: JsonNode?): StoredPlayerLocale? {
        val locale = json?.get("locale") ?: return null
        return when {
            locale.isNull -> StoredPlayerLocale(null)
            locale.isString -> StoredPlayerLocale(locale.stringValue().takeIf(String::isNotEmpty))
            else -> null
        }
    }

    /** Stores, or with a blank tag clears, the player's language. */
    fun setLocale(playerId: UUID, locale: String): Boolean {
        val response =
            transport.send {
                val body = mapper.writeValueAsString(mapOf("locale" to locale))
                request("/v1/players/$playerId/locale")
                    .header("Content-Type", APPLICATION_JSON)
                    .PUT(HttpRequest.BodyPublishers.ofString(body))
            } ?: return false
        return response.statusCode() == 204
    }

    /**
     * The region code the player prefers to play in, or null when they have chosen none — or when
     * we could not ask, which the join path treats the same way: no redirect.
     */
    fun getRegion(playerId: UUID): String? =
        readJson("/v1/players/$playerId/region")
            ?.get("region")
            ?.asString()
            ?.takeIf(String::isNotEmpty)

    /** Stores, or with null or a blank code clears, the player's preferred region. */
    fun setRegion(playerId: UUID, region: String?): Boolean {
        val response =
            transport.send {
                val body = mapper.writeValueAsString(mapOf("region" to region))
                request("/v1/players/$playerId/region")
                    .header("Content-Type", APPLICATION_JSON)
                    .PUT(HttpRequest.BodyPublishers.ofString(body))
            } ?: return false
        return response.statusCode() == 204
    }

    override fun close() {
        transport.close()
    }

    private fun readSession(path: String): PlayerSessionInfo? {
        val json = readJson(path) ?: return null
        val playerId =
            json.get("playerId")?.asString()?.let {
                runCatching { UUID.fromString(it) }.getOrNull()
            } ?: return null
        return PlayerSessionInfo(
            playerId = playerId,
            playerName = json.get("playerName")?.asString()?.takeIf(String::isNotEmpty),
            proxyId = json.get("proxyId")?.asString()?.takeIf(String::isNotEmpty),
            serverName = json.get("serverName")?.asString()?.takeIf(String::isNotEmpty),
            region = json.get("region")?.asString()?.takeIf(String::isNotEmpty),
            connectedAtMillis = parseInstantMillis(json.get("connectedAt")?.asString()),
        )
    }

    private fun readJson(path: String): JsonNode? {
        val response = transport.send { request(path).GET() } ?: return null
        if (response.statusCode() != 200) return null
        return parse(response.body())
    }

    private fun request(path: String): HttpRequest.Builder {
        val builder =
            HttpRequest.newBuilder(URI.create("$baseUrl$path"))
                .header("Accept", "$APPLICATION_JSON, $PROBLEM_JSON")
                .timeout(REQUEST_TIMEOUT)
        tokenProvider()?.let { builder.header("Authorization", "Bearer $it") }
        return builder
    }

    private fun parse(body: String?): JsonNode? =
        try {
            body?.takeIf(String::isNotBlank)?.let(mapper::readTree)
        } catch (_: Exception) {
            null
        }

    /** The `detail` out of an RFC 9457 body, falling back to something a log can still use. */
    private fun problemDetail(body: String?): String =
        parse(body)?.get("detail")?.asString()?.takeIf(String::isNotBlank)
            ?: "presence service rejected the request"

    private fun encode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)

    private fun parseInstantMillis(value: String?): Long =
        value?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L

    companion object {
        private const val APPLICATION_JSON = "application/json"
        private const val PROBLEM_JSON = "application/problem+json"
        private const val EXACT_CLAIM_ATTEMPTS = 2
        private val CONNECT_TIMEOUT = Duration.ofSeconds(2)

        /**
         * Matches the deadline the gRPC client used, for the same reason: this is on the join path.
         */
        private val REQUEST_TIMEOUT = Duration.ofSeconds(2)

        /**
         * The deploy sets the service address without a scheme, the way `MATCH_SERVICE_URL` is set.
         * Prepending it here keeps that from being a silent `URI.create` failure at the first
         * login.
         */
        internal fun normalizeBaseUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed
            else "http://$trimmed"
        }
    }
}

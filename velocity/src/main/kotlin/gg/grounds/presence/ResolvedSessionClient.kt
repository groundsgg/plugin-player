package gg.grounds.presence

import gg.grounds.player.presence.WorkloadToken
import gg.grounds.proxy.api.NetworkPlayerSession
import gg.grounds.proxy.api.SessionRead
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.time.Instant
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import tools.jackson.core.StreamReadFeature
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

internal class ResolvedSessionClient(
    baseUrl: String,
    tokenProvider: () -> String? = WorkloadToken::load,
    totalBudget: Duration = Duration.ofSeconds(3),
    transportBudget: Duration = Duration.ofSeconds(2),
) : AutoCloseable {
    private val base =
        baseUrl.trim().trimEnd('/').let {
            if (it.startsWith("http://") || it.startsWith("https://")) it else "http://$it"
        }
    private val http = SessionReadTransport(tokenProvider, totalBudget, transportBudget)
    private val mapper =
        JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build()

    fun resolveSession(playerId: UUID) =
        single("/v2/players/$playerId/session", false) { it.playerId == playerId }

    fun resolveSessionByName(name: String): CompletionStage<SessionRead<NetworkPlayerSession?>> {
        if (http.closed) return CompletableFuture.completedFuture(SessionRead.Unavailable)
        val canonical = name.trim()
        if (canonical.isEmpty()) return CompletableFuture.completedFuture(SessionRead.Invalid)
        val encoded = URLEncoder.encode(canonical, StandardCharsets.UTF_8)
        return single("/v2/players/sessions?name=$encoded", true) {
            it.name.equals(canonical, ignoreCase = true)
        }
    }

    private fun single(
        path: String,
        byName: Boolean,
        matches: (NetworkPlayerSession) -> Boolean,
    ): CompletionStage<SessionRead<NetworkPlayerSession?>> =
        http.submit({ HttpRequest.newBuilder(URI.create(base + path)).GET() }) { response ->
            val json = mapper.readTree(response.body())
            when {
                response.statusCode() == 200 ->
                    SessionRead.Success(parseRow(json).also { require(matches(it)) })
                isProblem(response, json, 404, "not_found") -> SessionRead.Success(null)
                byName && isProblem(response, json, 409, "ambiguous_name") -> SessionRead.Ambiguous
                isProblem(response, json, 400, "invalid_request") -> SessionRead.Invalid
                else -> SessionRead.Unavailable
            }
        }

    fun lookupSessions(
        playerIds: Collection<UUID>
    ): CompletionStage<SessionRead<Map<UUID, NetworkPlayerSession>>> {
        if (http.closed) return CompletableFuture.completedFuture(SessionRead.Unavailable)
        if (playerIds.size > 512) return CompletableFuture.completedFuture(SessionRead.Invalid)
        val ids = LinkedHashSet(playerIds)
        if (ids.isEmpty()) return CompletableFuture.completedFuture(SessionRead.Success(emptyMap()))
        return http.submit({
            HttpRequest.newBuilder(URI.create("$base/v2/players/sessions/lookup"))
                .header("Content-Type", "application/json")
                .POST(
                    HttpRequest.BodyPublishers.ofByteArray(
                        mapper.writeValueAsBytes(mapOf("playerIds" to ids))
                    )
                )
        }) { response ->
            val json = mapper.readTree(response.body())
            when {
                response.statusCode() == 200 -> {
                    val rows = json.required("sessions")
                    require(rows.isArray && rows.size() <= ids.size)
                    val found = HashMap<UUID, NetworkPlayerSession>()
                    for (row in rows) {
                        val session = parseRow(row)
                        require(
                            session.playerId in ids && found.put(session.playerId, session) == null
                        )
                    }
                    val ordered = LinkedHashMap<UUID, NetworkPlayerSession>()
                    ids.forEach { id -> found[id]?.let { ordered[id] = it } }
                    SessionRead.Success(Collections.unmodifiableMap(ordered))
                }
                isProblem(response, json, 400, "invalid_request") -> SessionRead.Invalid
                else -> SessionRead.Unavailable
            }
        }
    }

    private fun isProblem(response: HttpResponse<*>, json: JsonNode, status: Int, code: String) =
        response.statusCode() == status &&
            json.path("status").isIntegralNumber &&
            json.path("status").asInt() == status &&
            json.path("code").isString &&
            json.path("code").asString() == code

    private fun parseRow(row: JsonNode): NetworkPlayerSession {
        row.required("sessionId")
        fun text(field: String): String? {
            val value = row.get(field) ?: return null
            require(value.isString || value.isNull)
            return if (value.isNull) null else value.asString()
        }
        fun uuid(value: String): UUID =
            UUID.fromString(value).also { require(it.toString().equals(value, ignoreCase = true)) }
        return NetworkPlayerSession(
            uuid(requireNotNull(text("playerId"))),
            text("playerName"),
            text("proxyId"),
            text("sessionId")?.let(::uuid),
            text("serverName"),
            text("region"),
            Instant.parse(requireNotNull(text("connectedAt"))).toEpochMilli(),
        )
    }

    override fun close() = http.close()
}

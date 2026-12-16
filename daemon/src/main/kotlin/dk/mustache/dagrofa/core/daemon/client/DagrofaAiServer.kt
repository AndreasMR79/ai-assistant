package dk.mustache.dagrofa.core.daemon.client

import dk.mustache.dagrofa.core.ai.wire.events.Event
import dk.mustache.dagrofa.core.daemon.DaemonConfig
import dk.mustache.dagrofa.core.daemon.buffer.Outbox
import dk.mustache.dagrofa.core.daemon.daemonJson
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import org.slf4j.LoggerFactory

class DagrofaAiServer(
    private val config: DaemonConfig,
    private val outbox: Outbox,
) {
    private val log = LoggerFactory.getLogger(DagrofaAiServer::class.java)
    private val client = HttpClient(CIO)

    suspend fun emit(event: Event): Event? {
        val body = daemonJson.encodeToString(Event.serializer(), event)
        return try {
            val response = client.post("${config.serverUrl}/v1/events") {
                applyAuth()
                contentType(ContentType.Application.Json)
                setBody(body)
            }
            if (response.status.value in 200..299) {
                drainOutbox()
                daemonJson.decodeFromString(Event.serializer(), response.bodyAsText())
            } else {
                log.warn("server rejected event (HTTP ${response.status.value}); queued to outbox")
                outbox.enqueue(body)
                null
            }
        } catch (e: Exception) {
            log.warn("server unreachable (${e.message}); event queued to outbox")
            outbox.enqueue(body)
            null
        }
    }

    private suspend fun drainOutbox() {
        outbox.drain { line ->
            try {
                val response = client.post("${config.serverUrl}/v1/events") {
                    applyAuth()
                    contentType(ContentType.Application.Json)
                    setBody(line)
                }
                response.status.value in 200..299
            } catch (e: Exception) {
                false
            }
        }
    }

    private fun HttpRequestBuilder.applyAuth() {
        config.token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
    }

    fun close() = client.close()
}

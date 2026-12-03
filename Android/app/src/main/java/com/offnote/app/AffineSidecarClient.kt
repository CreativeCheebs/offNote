package com.offnote.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownServiceException
import java.nio.charset.StandardCharsets

/**
 * Delivers a note to AFFiNE via a self-hosted HTTP sidecar.
 * The phone never holds AFFiNE credentials - it only sends a connector name;
 * the sidecar resolves that to real email/password/workspace_id from its own
 * server-side connectors.json and runs the actual socket.io + Yjs CRDT sync.
 */
object AffineSidecarClient {
    fun append(connection: Connection, text: String, date: String? = null, clientId: String? = null) {
        val base = connection.sidecarUrl
            ?: throw IllegalStateException("connection '${connection.name}' has no sidecar_url configured")
        val token = connection.sidecarToken
            ?: throw IllegalStateException("connection '${connection.name}' has no sidecar_token configured")
        val connectorName = connection.sidecarConnector
            ?: throw IllegalStateException("connection '${connection.name}' has no sidecar_connector configured")

        val body = buildPayload(connectorName, text, date, clientId)

        val url = URL(base.trimEnd('/') + "/append")
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        // Never follow redirects: the bearer token must only reach the configured host.
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 15_000
        conn.readTimeout = 20_000
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("Authorization", "Bearer $token")

        try {
            OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { it.write(body) }

            val status = conn.responseCode
            if (status in 300..399) throw RuntimeException(REDIRECT_REFUSED)
            if (status !in 200..299) {
                // Read at most a small prefix, only to pick out a stable code.
                val prefix = conn.errorStream?.use { stream ->
                    val buf = ByteArray(MAX_ERROR_BYTES)
                    val n = stream.read(buf).coerceAtLeast(0)
                    String(buf, 0, n, StandardCharsets.UTF_8)
                }
                throw RuntimeException(errorMessage(status, prefix))
            }
            conn.inputStream?.close()
        } catch (e: UnknownServiceException) {
            // Android's network security policy refused plain http.
            throw RuntimeException(CLEARTEXT_BLOCKED)
        } finally {
            conn.disconnect()
        }
    }

    private const val MAX_ERROR_BYTES = 512

    internal const val REDIRECT_REFUSED =
        "sidecar answered with a redirect, which is not followed; check the sidecar URL (use the final https:// address)"

    /** Retry-stable id the sidecar dedupes on (1-128 chars): same note, same id. */
    internal fun clientIdFor(createdAtEpochMs: Long, noteId: Long): String = "android-$createdAtEpochMs-$noteId"

    internal fun buildPayload(connector: String, text: String, date: String?, clientId: String?): String =
        JSONObject().apply {
            put("connector", connector)
            put("texts", JSONArray().put(text))
            if (date != null) put("date", date)
            if (clientId != null) put("client_id", clientId.take(128))
        }.toString()

    /** The only sidecar error codes ever stored or shown. */
    internal val KNOWN_CODES = setOf("upstream_failed", "invalid_request", "unauthorized")

    internal const val CLEARTEXT_BLOCKED =
        "plain http:// is blocked in this build; use an https:// sidecar URL"

    private val CODE = Regex("\"error\"\\s*:\\s*\"([a-z_]{1,32})\"")

    /**
     * What lands in Room and the UI for a failed POST: the HTTP status plus a
     * stable error code when the sidecar sent a known one. Response bodies
     * are never stored: they could echo the note or request headers.
     */
    internal fun errorMessage(status: Int, body: String?): String {
        val code = body?.let { CODE.find(it)?.groupValues?.get(1) }?.takeIf { it in KNOWN_CODES }
        return if (code != null) "sidecar returned HTTP $status ($code)" else "sidecar returned HTTP $status"
    }
}

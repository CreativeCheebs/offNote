package com.offnote.app

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

/**
 * Web-hub sync: push finished text notes, pull everything newer. Bodies are
 * immutable and keyed by client UUID, so retries and reinstalls dedupe
 * instead of duplicating. Pulled rows land processed with no targets: the
 * server copy counts as delivered, so DeliveryWorker ignores them.
 *
 * Transport is a tiny interface so JVM tests can fake the hub.
 */
class SyncRepository(private val http: SyncHttp = RealSyncHttp()) {
    interface SyncHttp {
        fun post(url: String, token: String, body: String): String
        fun get(url: String, token: String): String
    }

    data class PulledNote(
        val uuid: String,
        val body: String,
        val createdAt: String,
        val location: String,
        val tags: List<String>,
        val updatedAt: String,
    )

    /** Pushes up to 200 unsynced text notes; returns (inserted, duplicates). */
    suspend fun push(baseUrl: String, token: String, dao: NoteDao): Pair<Int, Int> {
        val rows = dao.unsynced(200)
        if (rows.isEmpty()) return 0 to 0
        val arr = JSONArray()
        for (n in rows) {
            arr.put(
                JSONObject()
                    .put("uuid", n.uuid)
                    .put("body", n.data)
                    .put("created_at", n.createdAt)
                    .put("location", "")
                    .put("tags", JSONArray(n.tags.split(",").map { it.trim() }.filter { it.isNotEmpty() })),
            )
        }
        val out = JSONObject(http.post("$baseUrl/api/sync/push", token, JSONObject().put("notes", arr).toString()))
        val inserted = out.optInt("inserted", -1)
        val duplicates = out.optInt("duplicates", -1)
        // The hub confirmed the whole batch (or named them duplicates):
        // either way these rows must not go up again.
        if (inserted >= 0 && duplicates >= 0 && inserted + duplicates == rows.size) {
            dao.markSynced(rows.map { it.id })
        } else {
            throw RuntimeException("sync failed: incomplete acknowledgement")
        }
        return inserted to duplicates
    }

    /**
     * Pulls pages using the server insertion cursor until a short page.
     * Legacy timestamp watermarks restart from the beginning and deduplicate.
     */
    suspend fun pull(baseUrl: String, token: String, since: String, dao: NoteDao, onBatch: suspend (List<PulledNote>) -> Unit = {}): String {
        var cursor = since.removePrefix("id:").takeIf { since.startsWith("id:") && (it.toLongOrNull() ?: -1) >= 0 } ?: "0"
        repeat(20) {
            val body = http.get("$baseUrl/api/sync/pull?cursor=${encode(cursor)}&limit=200", token)
            val root = JSONObject(body)
            val next = root.optString("next_cursor")
            if (next.toLongOrNull() == null || next.toLong() < cursor.toLong()) throw RuntimeException("sync failed: invalid cursor")
            val batch = parsePull(root)
            if (root.optJSONArray("notes") == null || batch.size != root.getJSONArray("notes").length()) throw RuntimeException("sync failed: invalid notes")
            if (batch.isNotEmpty() && next == cursor) throw RuntimeException("sync failed: cursor did not advance")
            if (batch.isEmpty()) return "id:$next"
            for (n in batch) {
                dao.insertIgnore(
                    NoteEntity(
                        createdAt = n.createdAt,
                        data = n.body,
                        tags = n.tags.joinToString(","),
                        targets = "",
                        source = "sync",
                        processed = true,
                        uuid = n.uuid,
                        synced = true,
                    ),
                )
            }
            onBatch(batch)
            if (batch.size < 200) return "id:$next"
            cursor = next
        }
        return "id:$cursor"
    }

    private fun encode(v: String): String = java.net.URLEncoder.encode(v, "UTF-8")

    private fun parsePull(root: JSONObject): List<PulledNote> {
        val out = mutableListOf<PulledNote>()
        val arr = root.optJSONArray("notes") ?: return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val tags = mutableListOf<String>()
            val ta = o.optJSONArray("tags")
            if (ta != null) {
                for (j in 0 until ta.length()) tags.add(ta.optString(j))
            }
            out.add(
                PulledNote(
                    uuid = o.optString("uuid"),
                    body = o.optString("body"),
                    createdAt = o.optString("created_at"),
                    location = o.optString("location"),
                    tags = tags,
                    updatedAt = o.optString("updated_at", o.optString("created_at")),
                ),
            )
        }
        return out.filter { it.uuid.isNotBlank() && it.body.isNotBlank() }
    }

    class RealSyncHttp : SyncHttp {
        override fun post(url: String, token: String, body: String): String =
            request(url, token, "POST", body)

        override fun get(url: String, token: String): String =
            request(url, token, "GET", null)

        private fun request(url: String, token: String, method: String, body: String?): String {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("Authorization", "Bearer $token")
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
            }
            try {
                val status = conn.responseCode
                if (status == 401) throw SyncAuthException()
                if (status !in 200..299) throw RuntimeException("sync failed (HTTP $status)")
                return (conn.inputStream ?: throw RuntimeException("empty sync reply"))
                    .bufferedReader().use { it.readText() }
            } finally {
                conn.disconnect()
            }
        }
    }

    /** Redeems a QR pairing code for this phone's token. Single-use server-side. */
    suspend fun redeem(baseUrl: String, code: String, label: String): Pair<String, String> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val out = postForm(
                "$baseUrl/api/pair/redeem",
                JSONObject().put("code", code).put("label", label).toString(),
                cookie = null,
            )
            val root = JSONObject(out.body)
            val token = root.optString("token")
            val username = root.optString("username")
            if (token.isBlank() || username.isBlank()) throw SyncAuthException()
            username to token
        }

    class SyncAuthException : RuntimeException("sign in again")

    /**
     * Signs in with a password (kept only in this call), mints a per-device
     * token, and returns it. The password is never stored.
     */
    suspend fun signIn(baseUrl: String, username: String, password: String, label: String): String =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val login = postForm(
                "$baseUrl/api/login",
                JSONObject().put("username", username).put("password", password).toString(),
                cookie = null,
            )
            // Header names arrive in server case; match case-insensitively.
            val session = login.headers.entries
                .firstOrNull { it.key.equals("Set-Cookie", ignoreCase = true) }
                ?.value?.substringBefore(";")
                ?: throw SyncAuthException()
            val mint = postForm(
                "$baseUrl/api/devices",
                JSONObject().put("label", label).toString(),
                cookie = session,
            )
            JSONObject(mint.body).optString("token").takeUnless { it.isBlank() }
                ?: throw RuntimeException("the server did not return a device token")
        }

    private data class HttpResult(val status: Int, val body: String, val headers: Map<String, String>)

    private fun postForm(url: String, body: String, cookie: String?): HttpResult {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("Content-Type", "application/json")
            if (cookie != null) setRequestProperty("Cookie", cookie)
            doOutput = true
            outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        try {
            val status = conn.responseCode
            val headers = conn.headerFields
                .filter { it.key != null }
                .mapValues { it.value.firstOrNull().orEmpty() }
            val text = ((if (status in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }).orEmpty()
            if (status == 401) throw SyncAuthException()
            if (status !in 200..299) throw RuntimeException("sign in failed (HTTP $status)")
            return HttpResult(status, text, headers)
        } finally {
            conn.disconnect()
        }
    }
}

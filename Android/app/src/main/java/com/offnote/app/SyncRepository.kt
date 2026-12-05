package com.offnote.app

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

/**
 * Web-hub sync: push finished notes (text, voice, ink), pull everything newer. Bodies are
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

        /** Any method, any status: the caller reads [HttpReply.status]. 401 still throws [SyncAuthException]. */
        fun send(method: String, url: String, token: String, body: String?): HttpReply =
            throw UnsupportedOperationException()

        /** Streams [file] as the request body; returns the HTTP status. */
        fun putFile(url: String, token: String, file: File, mime: String): Int =
            throw UnsupportedOperationException()

        /** Streams the reply body into [dest] on 2xx; returns the HTTP status. */
        fun getToFile(url: String, token: String, dest: File): Int =
            throw UnsupportedOperationException()
    }

    data class HttpReply(val status: Int, val body: String)

    data class PulledNote(
        val uuid: String,
        val body: String,
        val createdAt: String,
        val location: String,
        val tags: List<String>,
        val updatedAt: String,
        val kind: String = "text",
        val attachment: Attachments.Info? = null,
        val attachmentAvailable: Boolean = false,
    )

    /** The hub refused a whole push batch because of one note. */
    class PushRejectedException(val uuid: String) : RuntimeException("sync refused one note")

    /**
     * Pushes up to 200 unsynced notes; returns (inserted, duplicates).
     * Voice and ink rows are hashed from [filesDir] on their first push so
     * the server learns which file belongs to them. A row whose file cannot
     * form a valid attachment (missing, empty, too big, unknown type) is
     * sent as a text note when it has a transcript, otherwise kept local -
     * one bad file must never block the queue.
     */
    suspend fun push(baseUrl: String, token: String, dao: NoteDao, filesDir: File? = null): Pair<Int, Int> {
        repeat(5) {
            val rows = dao.unsynced(200)
            if (rows.isEmpty()) return 0 to 0
            val sendable = mutableListOf<NoteEntity>()
            val arr = JSONArray()
            val keepLocal = mutableListOf<Long>()
            for (row in rows) {
                val n = withAttachment(row, dao, filesDir)
                val json = pushJson(n)
                if (json == null) keepLocal.add(n.id) else {
                    sendable.add(n)
                    arr.put(json)
                }
            }
            // Nothing to share from these rows: stop offering them.
            if (keepLocal.isNotEmpty()) dao.markSynced(keepLocal)
            if (sendable.isEmpty()) return@repeat
            val reply = try {
                http.post("$baseUrl/api/sync/push", token, JSONObject().put("notes", arr).toString())
            } catch (e: PushRejectedException) {
                // The server stored nothing from this batch. Keep the named
                // note local so the rest can go up on the next attempt.
                val bad = sendable.firstOrNull { it.uuid == e.uuid } ?: throw e
                dao.markSynced(listOf(bad.id))
                return@repeat
            }
            val out = JSONObject(reply)
            val inserted = out.optInt("inserted", -1)
            val duplicates = out.optInt("duplicates", -1)
            // The hub confirmed the whole batch (or named them duplicates):
            // either way these rows must not go up again.
            if (inserted >= 0 && duplicates >= 0 && inserted + duplicates == sendable.size) {
                dao.markSynced(sendable.map { it.id })
            } else {
                throw RuntimeException("sync failed: incomplete acknowledgement")
            }
            return inserted to duplicates
        }
        return 0 to 0
    }

    /** Fills the attachment columns of an own voice/ink row from its file, once. */
    private suspend fun withAttachment(n: NoteEntity, dao: NoteDao, filesDir: File?): NoteEntity {
        if (n.kind != "voice" && n.kind != "ink") return n
        if (n.attachmentSha256 != null || filesDir == null || n.data.isBlank()) return n
        val info = Attachments.describe(File(filesDir, n.data), n.kind) ?: return n
        dao.setAttachment(n.id, info.sha256, info.mime, info.size)
        return n.copy(attachmentSha256 = info.sha256, attachmentMime = info.mime, attachmentSize = info.size)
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
            for (n in batch) dao.insertIgnore(pulledEntity(n))
            onBatch(batch)
            if (batch.size < 200) return "id:$next"
            cursor = next
        }
        return "id:$cursor"
    }

    /**
     * Uploads this phone's drawings, and its recordings when [includeVoice],
     * that the server does not have yet. Returns how many went up. A server
     * without the attachment endpoint (404) is skipped quietly; a file the
     * server refuses for good (wrong bytes, type or size) is not offered again.
     */
    suspend fun uploadAttachments(baseUrl: String, token: String, dao: NoteDao, filesDir: File, includeVoice: Boolean): Int {
        var uploaded = 0
        for (n in dao.pendingUploads(includeVoice, 50)) {
            val sha = n.attachmentSha256 ?: continue
            val file = File(filesDir, n.data)
            if (!file.isFile) continue
            when (val status = http.putFile("$baseUrl/api/attachments/$sha", token, file, n.attachmentMime ?: Attachments.mimeFor(file) ?: continue)) {
                200, 201 -> { dao.markUploaded(n.id); uploaded++ }
                404 -> return uploaded
                // Refused for good (wrong bytes, type or size): never resent.
                400, 413, 415 -> dao.markUploaded(n.id)
                // Full storage: keep the file waiting and tell the person once.
                507 -> throw StorageFullException()
                // Busy (429), server trouble (5xx) or anything else: try later.
                else -> throw RuntimeException("upload failed (HTTP $status)")
            }
        }
        return uploaded
    }

    /** The server's storage for recordings and drawings is full (HTTP 507). */
    class StorageFullException : RuntimeException("storage full")

    /**
     * Revokes a token this phone just received but cannot use (for example
     * the phone's notes belong to another account). Best effort.
     */
    fun revokeSelf(baseUrl: String, token: String) {
        runCatching { http.send("DELETE", "$baseUrl/api/device/self", token, null) }
    }

    /**
     * Downloads an attachment into [dest], verifying its SHA-256 first.
     * Returns false when the server does not have the file (yet).
     */
    fun downloadAttachment(baseUrl: String, token: String, sha256: String, dest: File): Boolean {
        if (!Attachments.isSha256(sha256)) return false
        val dir = dest.parentFile ?: throw IllegalArgumentException("no folder")
        dir.mkdirs()
        // Unique temp name in the same folder, so the rename is atomic and
        // two downloads of the same file never share a partial file.
        val tmp = File.createTempFile("dl-", ".part", dir)
        try {
            val status = http.getToFile("$baseUrl/api/attachments/$sha256", token, tmp)
            if (status == 404) return false
            if (status !in 200..299) throw RuntimeException("download failed (HTTP $status)")
            if (Attachments.sha256Hex(tmp) != sha256) throw RuntimeException("download did not match")
            if (!tmp.renameTo(dest)) throw RuntimeException("download could not be stored")
            return true
        } finally {
            tmp.delete()
        }
    }

    // ------------------------------------------------- account settings

    /** Server copy of the shared settings (§1). `yaml` holds only shared sections. */
    data class AccountConfig(val revision: Long, val yaml: String)

    sealed interface PutResult {
        data class Saved(val revision: Long) : PutResult
        data class Conflict(val current: AccountConfig) : PutResult
    }

    /** Thrown when the server has no account settings endpoint (older server). */
    class NotSupportedException : RuntimeException("not supported by this server")

    /** GET /api/account/config; null when [known] is still current (204). */
    fun getAccountConfig(baseUrl: String, token: String, known: Long? = null): AccountConfig? {
        val url = "$baseUrl/api/account/config" + (known?.let { "?known=$it" } ?: "")
        val reply = http.send("GET", url, token, null)
        return when (reply.status) {
            204 -> null
            200 -> parseAccountConfig(reply.body)
            404 -> throw NotSupportedException()
            else -> throw RuntimeException("settings sync failed (HTTP ${reply.status})")
        }
    }

    fun putAccountConfig(baseUrl: String, token: String, baseRevision: Long, yaml: String): PutResult {
        val body = JSONObject().put("base_revision", baseRevision).put("yaml", yaml).toString()
        val reply = http.send("PUT", "$baseUrl/api/account/config", token, body)
        return when (reply.status) {
            200 -> PutResult.Saved(JSONObject(reply.body).getLong("revision"))
            409 -> PutResult.Conflict(parseAccountConfig(reply.body))
            404 -> throw NotSupportedException()
            else -> throw RuntimeException("settings sync failed (HTTP ${reply.status})")
        }
    }

    private fun parseAccountConfig(body: String): AccountConfig {
        val o = JSONObject(body)
        if (!o.has("revision")) throw RuntimeException("settings sync failed: no revision")
        return AccountConfig(o.getLong("revision"), o.optString("yaml", ""))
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
            val a = o.optJSONObject("attachment")
            val attachment = a?.let {
                val sha = it.optString("sha256").lowercase()
                if (Attachments.isSha256(sha)) Attachments.Info(sha, it.optString("mime"), it.optLong("size")) else null
            }
            out.add(
                PulledNote(
                    uuid = o.optString("uuid"),
                    body = o.optString("body"),
                    createdAt = o.optString("created_at"),
                    location = o.optString("location"),
                    tags = tags,
                    updatedAt = o.optString("updated_at", o.optString("created_at")),
                    kind = o.optString("kind", "text").ifBlank { "text" },
                    attachment = attachment,
                    attachmentAvailable = o.optBoolean("attachment_available", false),
                ),
            )
        }
        // Voice and ink notes may have no words; they carry a file instead.
        return out.filter { it.uuid.isNotBlank() && (it.body.isNotBlank() || (it.kind in ATTACHMENT_KINDS && it.attachment != null)) }
    }

    class RealSyncHttp : SyncHttp {
        override fun post(url: String, token: String, body: String): String {
            val reply = send("POST", url, token, body)
            if (reply.status == 400) {
                val uuid = runCatching { JSONObject(reply.body).optString("uuid") }.getOrDefault("")
                if (uuid.isNotBlank()) throw PushRejectedException(uuid)
            }
            if (reply.status !in 200..299) throw RuntimeException("sync failed (HTTP ${reply.status})")
            return reply.body
        }

        override fun get(url: String, token: String): String {
            val reply = send("GET", url, token, null)
            if (reply.status !in 200..299) throw RuntimeException("sync failed (HTTP ${reply.status})")
            return reply.body
        }

        private fun open(url: String, token: String, method: String): HttpURLConnection =
            (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("Authorization", "Bearer $token")
            }

        override fun send(method: String, url: String, token: String, body: String?): HttpReply {
            val conn = open(url, token, method)
            try {
                if (body != null) {
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", "application/json")
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                val status = conn.responseCode
                if (status == 401) throw SyncAuthException()
                val stream = if (status in 200..299) conn.inputStream else conn.errorStream
                return HttpReply(status, stream?.let { readCapped(it) }.orEmpty())
            } finally {
                conn.disconnect()
            }
        }

        override fun putFile(url: String, token: String, file: File, mime: String): Int {
            val conn = open(url, token, "PUT")
            try {
                conn.doOutput = true
                conn.readTimeout = 120_000
                conn.setRequestProperty("Content-Type", mime)
                // Fixed length: streamed from disk, never held in memory.
                conn.setFixedLengthStreamingMode(file.length())
                conn.outputStream.use { out -> file.inputStream().use { it.copyTo(out) } }
                val status = conn.responseCode
                if (status == 401) throw SyncAuthException()
                (if (status in 200..299) conn.inputStream else conn.errorStream)?.let { readCapped(it) }
                return status
            } finally {
                conn.disconnect()
            }
        }

        override fun getToFile(url: String, token: String, dest: File): Int {
            val conn = open(url, token, "GET")
            try {
                conn.readTimeout = 120_000
                val status = conn.responseCode
                if (status == 401) throw SyncAuthException()
                if (status in 200..299) {
                    // Never more than an attachment may be: a bigger reply is cut off and dropped.
                    var total = 0L
                    try {
                        conn.inputStream.use { input ->
                            dest.outputStream().use { out ->
                                val buf = ByteArray(64 * 1024)
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    total += n
                                    if (total > Attachments.MAX_SIZE) throw RuntimeException("download too large")
                                    out.write(buf, 0, n)
                                }
                            }
                        }
                    } catch (e: Exception) {
                        dest.delete()
                        throw e
                    }
                }
                return status
            } finally {
                conn.disconnect()
            }
        }
    }

    companion object {
        /** Largest JSON reply read into memory (2 MB); anything bigger is refused. */
        const val MAX_REPLY_BYTES = 2 * 1024 * 1024

        /** Reads a reply as UTF-8, refusing more than [max] bytes. */
        fun readCapped(input: java.io.InputStream, max: Int = MAX_REPLY_BYTES): String = input.use { stream ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                if (out.size() + n > max) throw RuntimeException("reply too large")
                out.write(buf, 0, n)
            }
            out.toString("UTF-8")
        }

        private val ATTACHMENT_KINDS = setOf("voice", "ink")

        /**
         * The push JSON for one row, or null when the row has nothing valid
         * to share. Voice: body = transcript, ink: body "". A voice row whose
         * file is unusable but which has words goes up as a text note.
         */
        fun pushJson(n: NoteEntity): JSONObject? {
            val o = JSONObject()
                .put("uuid", n.uuid)
                .put("created_at", n.createdAt)
                .put("location", "")
                .put("tags", JSONArray(n.tags.split(",").map { it.trim() }.filter { it.isNotEmpty() }))
            if (n.kind != "voice" && n.kind != "ink") {
                if (n.data.isBlank()) return null
                return o.put("body", n.data)
            }
            val body = if (n.kind == "voice") n.transcript.orEmpty().trim() else ""
            val sha = n.attachmentSha256
            val mime = n.attachmentMime
            val size = n.attachmentSize ?: 0
            val valid = sha != null && Attachments.isSha256(sha) && mime != null &&
                Attachments.validFor(n.kind, mime) && size in 1..Attachments.MAX_SIZE
            if (!valid) {
                return if (body.isNotEmpty()) o.put("body", body) else null
            }
            return o.put("body", body)
                .put("kind", n.kind)
                .put("attachment", JSONObject().put("sha256", sha).put("mime", mime).put("size", size))
        }

        /** Room row for a note pulled from another device. */
        fun pulledEntity(n: PulledNote): NoteEntity {
            val a = n.attachment
            val withFile = n.kind in ATTACHMENT_KINDS && a != null
            return NoteEntity(
                createdAt = n.createdAt,
                // Text: the words. Voice/ink: no local file yet (fetched on demand).
                data = if (withFile) "" else n.body,
                tags = n.tags.joinToString(","),
                targets = "",
                source = "sync",
                processed = true,
                uuid = n.uuid,
                synced = true,
                kind = if (withFile) n.kind else "text",
                // Settled text only: no local worker must pick these rows up.
                transcript = if (withFile && n.kind == "voice" && n.body.isNotBlank()) n.body else null,
                transcribeState = if (withFile && n.kind == "voice" && n.body.isNotBlank()) "done" else "none",
                attachmentSha256 = a?.sha256?.takeIf { withFile },
                attachmentMime = a?.mime?.takeIf { withFile },
                attachmentSize = a?.size?.takeIf { withFile },
                attachmentUploaded = withFile,
                attachmentAvailable = withFile && n.attachmentAvailable,
            )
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
            val text = (if (status in 200..299) conn.inputStream else conn.errorStream)
                ?.let { readCapped(it) }.orEmpty()
            if (status == 401) throw SyncAuthException()
            if (status !in 200..299) throw RuntimeException("sign in failed (HTTP $status)")
            return HttpResult(status, text, headers)
        } finally {
            conn.disconnect()
        }
    }
}

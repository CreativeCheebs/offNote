package com.offnote.app

import android.util.Log
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files

/**
 * Voice-note transcription against an OpenAI-compatible speech-to-text
 * endpoint (POST `<base_url>/audio/transcriptions`, multipart form:
 * `file` + `model`). Works with OpenAI (whisper-1), Groq and self-hosted
 * whisper servers that speak the same API.
 *
 * Security: only https URLs are used (checked here, in Settings and on import), the
 * key goes in the Authorization header, and the key is never logged or put
 * into error messages - failures surface as status/reason text only.
 */
object Transcriber {
    private const val TAG = "OffnoteTranscribe"
    private const val TIMEOUT_MS = 120_000
    private const val TEST_TIMEOUT_MS = 20_000

    /**
     * Returns the transcript text, or throws with a user-safe message.
     * Caller runs this off the main thread.
     */
    fun transcribe(config: TranscriptionConfig, audioFile: File): String {
        val baseUrl = requireNotNull(config.baseUrl) { "transcription is not configured" }
        val apiKey = requireNotNull(config.apiKey) { "transcription is not configured" }
        val model = requireNotNull(config.model) { "transcription is not configured" }
        // Enforced here too, not only in Settings: an imported or older
        // config must never send the key or audio over plain http.
        require(baseUrl.trim().startsWith("https://")) { "The transcription URL must use https://." }

        val (status, body) = try {
            post(baseUrl, apiKey, model, audioFile.name, "audio/mp4", TIMEOUT_MS) { Files.copy(audioFile.toPath(), it) }
        } catch (e: java.io.IOException) {
            throw RuntimeException("Could not reach the transcription service (offline or wrong URL).")
        }

        if (status !in 200..299) {
            // Never echo the body wholesale - it could echo request details.
            Log.w(TAG, "transcription failed with HTTP $status")
            throw RuntimeException(
                when (status) {
                    401 -> "The transcription API rejected the key (check it in Settings)."
                    429 -> "The transcription API rate limit was hit - try again later."
                    in 500..599 -> "The transcription service had a server error - try again later."
                    else -> "The transcription service returned HTTP $status."
                },
            )
        }

        val text = JSONObject(body).optString("text", "").trim()
        if (text.isEmpty()) throw RuntimeException("The transcription returned no text.")
        return text
    }

    /** One-second test clip for the Settings "Test" button; no recording needed. */
    fun testConnection(baseUrl: String, apiKey: String, model: String): String {
        if (!baseUrl.trim().startsWith("https://")) return "The address must start with https://."
        return try {
            val (status, body) = post(baseUrl.trim(), apiKey.trim(), model.trim().ifEmpty { "whisper-1" }, "test.wav", "audio/wav", TEST_TIMEOUT_MS) {
                it.write(silentWav())
            }
            testMessage(status, body)
        } catch (e: java.io.IOException) {
            // Network, DNS, TLS and timeout failures; never the exception text.
            "Could not reach that address."
        }
    }

    /** About one second of 16 kHz mono 16-bit silence as a WAV file. */
    fun silentWav(): ByteArray {
        val rate = 16_000
        val dataLen = rate * 2
        val buf = java.nio.ByteBuffer.allocate(44 + dataLen).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray()).putInt(36 + dataLen).put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        buf.put("data".toByteArray()).putInt(dataLen)
        return buf.array()
    }

    /** Plain-language result for the Test button. Never echoes the body. */
    fun testMessage(status: Int, body: String): String = when {
        status in 200..299 -> "Works. Voice notes will be written down."
        status == 401 || status == 403 -> "The key was not accepted."
        status == 404 || body.contains("model", ignoreCase = true) -> "The model name was not found."
        else -> "The service said: HTTP $status."
    }

    /** Multipart POST of one audio part plus the model; returns status and body text. */
    private fun post(
        baseUrl: String,
        apiKey: String,
        model: String,
        fileName: String,
        contentType: String,
        timeoutMs: Int,
        writeAudio: (java.io.OutputStream) -> Unit,
    ): Pair<Int, String> {
        val url = URL(baseUrl.trimEnd('/') + "/audio/transcriptions")
        val boundary = "----offnote${System.currentTimeMillis()}"
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            doOutput = true
            // The key must not follow a redirect to another address.
            instanceFollowRedirects = false
            if (apiKey.isNotEmpty()) setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }
        try {
            connection.outputStream.use { out ->
                out.writeField(boundary, "model", model)
                out.write("--$boundary\r\n".toByteArray())
                out.write(
                    "Content-Disposition: form-data; name=\"file\"; filename=\"$fileName\"\r\n".toByteArray(),
                )
                out.write("Content-Type: $contentType\r\n\r\n".toByteArray())
                writeAudio(out)
                out.write("\r\n".toByteArray())
                out.write("--$boundary--\r\n".toByteArray())
                out.flush()
            }
            val status = connection.responseCode
            val body = (
                if (status in 200..299) connection.inputStream else connection.errorStream
                )?.bufferedReader()?.use { it.readText() }.orEmpty()
            return status to body
        } finally {
            connection.disconnect()
        }
    }

    private fun java.io.OutputStream.writeField(boundary: String, name: String, value: String) {
        write("--$boundary\r\n".toByteArray())
        write("Content-Disposition: form-data; name=\"$name\"\r\n\r\n".toByteArray())
        write(value.toByteArray(Charsets.UTF_8))
        write("\r\n".toByteArray())
    }
}

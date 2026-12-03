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

        val url = URL(baseUrl.trimEnd('/') + "/audio/transcriptions")
        val boundary = "----offnote${System.currentTimeMillis()}"

        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            doOutput = true
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }

        try {
            connection.outputStream.use { out ->
                // model field
                out.writeField(boundary, "model", model)
                // optional language hint: auto-detect when not set
                val fileField = "file"
                val fileName = audioFile.name
                out.write("--$boundary\r\n".toByteArray())
                out.write(
                    "Content-Disposition: form-data; name=\"$fileField\"; filename=\"$fileName\"\r\n".toByteArray(),
                )
                out.write("Content-Type: audio/mp4\r\n\r\n".toByteArray())
                Files.copy(audioFile.toPath(), out)
                out.write("\r\n".toByteArray())
                out.write("--$boundary--\r\n".toByteArray())
                out.flush()
            }

            val status = connection.responseCode
            val body = (
                if (status in 200..299) connection.inputStream else connection.errorStream
                )?.bufferedReader()?.use { it.readText() }.orEmpty()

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
        } catch (e: java.io.IOException) {
            throw RuntimeException("Could not reach the transcription service (offline or wrong URL).")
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

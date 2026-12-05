package com.offnote.app

import java.io.File
import java.security.MessageDigest

/**
 * Voice recordings and drawings shared with the web hub are named by the
 * SHA-256 of their bytes. Pure JVM helpers so the rules are unit tested;
 * the allowed types match the server's list (audio/3gpp and audio/opus are
 * refused there, so they are never offered).
 */
object Attachments {
    data class Info(val sha256: String, val mime: String, val size: Long)

    /** Server limit for one file. */
    const val MAX_SIZE: Long = 50L * 1024 * 1024

    private val SHA256 = Regex("^[0-9a-f]{64}$")
    private val AUDIO = setOf("audio/mp4", "audio/mpeg", "audio/aac", "audio/ogg", "audio/webm", "audio/wav")

    fun isSha256(value: String): Boolean = SHA256.matches(value)

    /** Lowercase hex SHA-256 of a file, read in small blocks. */
    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Media type from the file name, or null when the server would refuse it. */
    fun mimeFor(file: File): String? = when (file.extension.lowercase()) {
        "m4a", "mp4" -> "audio/mp4"
        "aac" -> "audio/aac"
        "mp3" -> "audio/mpeg"
        "ogg" -> "audio/ogg"
        "webm" -> "audio/webm"
        "wav" -> "audio/wav"
        "png" -> "image/png"
        else -> null
    }

    fun validFor(kind: String, mime: String): Boolean = when (kind) {
        "voice" -> mime in AUDIO
        "ink" -> mime == "image/png"
        else -> false
    }

    /** Hash, type and size of an own file, or null when it cannot be shared. */
    fun describe(file: File, kind: String): Info? {
        if (!file.isFile) return null
        val size = file.length()
        if (size <= 0 || size > MAX_SIZE) return null
        val mime = mimeFor(file) ?: return null
        if (!validFor(kind, mime)) return null
        return Info(sha256Hex(file), mime, size)
    }
}

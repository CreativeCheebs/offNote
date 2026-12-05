package com.offnote.app

import android.content.Context
import com.offnote.shared.settings.ConnectionTypes
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Real delivery to one connection, shared by the background worker and the
 * Settings "Send test note" action so both exercise the same code path.
 *
 * File formats are desktop parity (`qt-offnote/delivery.cpp` and the shared
 * golden vectors in `spec/vectors/format.json`), with relative `path` values
 * resolved under the app's private storage on the phone. Every destination
 * gets the same note text, [formatNote]: `- HH:mm:ss text`, CRLF/CR
 * normalised to LF, continuation lines indented two spaces.
 *
 * - markdown / obsidian: `<path>/yyyy-MM-dd.md`; a new file starts with
 *   `# <English weekday, Month d yyyy>` and a blank line; each note appends
 *   its bullet and a newline.
 * - logseq: `<path>/journals/yyyy_MM_dd.md`; appends the bullet and a newline.
 * - affine: POSTs the bullet to the sidecar (see [AffineSidecarClient]).
 *
 * Writes always use the note's original saved time, including on retries.
 */
object NoteDelivery {
    private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT)
    private val HEADER_DATE = DateTimeFormatter.ofPattern("EEEE, MMMM d yyyy", Locale.US)
    private val TIME = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)
    private val LOGSEQ_DATE = DateTimeFormatter.ofPattern("yyyy_MM_dd", Locale.ROOT)

    /**
     * Canonical note text (Qt `formatNote`): `- HH:mm:ss text`, with CRLF and
     * lone CR normalised to LF and continuation lines indented two spaces so
     * a multi-line note stays one bullet / one Logseq block.
     */
    fun formatNote(text: String, local: LocalDateTime): String {
        val body = text.replace("\r\n", "\n").replace('\r', '\n').replace("\n", "\n  ")
        return "- ${local.format(TIME)} $body"
    }

    /** Markdown/Obsidian daily file name, `yyyy-MM-dd.md`. */
    fun markdownFileName(local: LocalDateTime): String = local.format(DATE) + ".md"

    /** Logseq journal path relative to the graph, `journals/yyyy_MM_dd.md`. */
    fun logseqFileName(local: LocalDateTime): String = "journals/" + local.format(LOGSEQ_DATE) + ".md"

    /** Written once, when a Markdown/Obsidian daily file is created. */
    fun markdownHeader(local: LocalDateTime): String = "# ${local.format(HEADER_DATE)}\n\n"

    private fun localTime(createdAt: String): LocalDateTime =
        Instant.parse(createdAt).atZone(ZoneId.systemDefault()).toLocalDateTime()

    /**
     * A folder connection's folder inside the app's storage. Paths now
     * arrive from the account too, so a `..` part (which could reach
     * outside the app's storage) is refused rather than followed.
     */
    internal fun folderIn(filesDir: File, path: String?): File {
        val rel = path?.takeUnless { it.isBlank() } ?: "notes"
        if (rel.split('/', '\\').any { it == ".." }) {
            throw IllegalArgumentException("This folder path is outside the app's storage.")
        }
        val folder = File(filesDir, rel)
        val base = filesDir.canonicalFile
        val canon = folder.canonicalFile
        if (canon != base && !canon.path.startsWith(base.path + File.separator)) {
            throw IllegalArgumentException("This folder path is outside the app's storage.")
        }
        return folder
    }

    /** Returns null on success, or the failure to record otherwise. */
    fun deliver(context: Context, connection: Connection, data: String, createdAt: String, noteId: Long? = null): Throwable? = try {
        when (connection.type) {
            "markdown" -> appendFileBased(folderIn(context.filesDir, connection.path), logseq = false, data, createdAt)
            "obsidian" -> appendFileBased(folderIn(context.filesDir, connection.path), logseq = false, data, createdAt)
            "logseq" -> appendFileBased(folderIn(context.filesDir, connection.path), logseq = true, data, createdAt)
            "affine" -> {
                // Same canonical bullet as the file destinations; the date
                // is the note's own local day, including on retries.
                val local = localTime(createdAt)
                // Stable across retries so the sidecar can drop a duplicate;
                // the settings test note (no id) gets a unique one.
                val clientId = if (noteId != null) {
                    AffineSidecarClient.clientIdFor(Instant.parse(createdAt).toEpochMilli(), noteId)
                } else {
                    "android-test-" + java.util.UUID.randomUUID()
                }
                AffineSidecarClient.append(connection, formatNote(data, local), local.toLocalDate().toString(), clientId)
            }
            else -> throw IllegalArgumentException("unknown connection type '${connection.type}'")
        }
        null
    } catch (e: Exception) {
        e
    }

    /**
     * Attachment notes (voice recordings, ink pages): copy the file into the
     * destination folder of file-based connections, named
     * `offnote-<yyyy-MM-dd-HHmmss>.<ext>`. AFFiNE connections cannot hold
     * file attachments, so targeting one records an error instead.
     * Returns null on success, or the failure to record otherwise.
     */
    fun deliverAttachment(context: Context, connection: Connection, file: File, createdAt: String): Throwable? =
        deliverAttachment(connection, context.filesDir, file, createdAt)

    internal fun deliverAttachment(connection: Connection, filesDir: File, file: File, createdAt: String): Throwable? = try {
        if (!ConnectionTypes.isFileBased(connection.type)) {
            throw IllegalArgumentException("Voice and ink notes can only go to folder connections, not ${connection.type}.")
        }
        val saved = Instant.parse(createdAt).atZone(ZoneId.systemDefault())
        val stamp = saved.format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss"))
        val ext = file.extension.ifBlank { "bin" }
        val target = folderIn(filesDir, connection.path)
        target.mkdirs()
        file.copyTo(File(target, "offnote-$stamp.$ext"), overwrite = true)
        null
    } catch (e: Exception) {
        e
    }

    /** Pure file logic (no Android types) so JVM unit tests can run it directly. */
    internal fun appendFileBased(root: File, logseq: Boolean, data: String, createdAt: String) =
        appendFileBased(root, logseq, data, localTime(createdAt))

    internal fun appendFileBased(root: File, logseq: Boolean, data: String, local: LocalDateTime) {
        val line = formatNote(data, local) + "\n"
        if (logseq) {
            val file = File(root, logseqFileName(local))
            file.parentFile?.mkdirs()
            file.appendText(line, Charsets.UTF_8)
        } else {
            root.mkdirs()
            val file = File(root, markdownFileName(local))
            // The header is written only when the daily file is created;
            // existing entries are never rewritten.
            val out = if (file.exists()) line else markdownHeader(local) + line
            file.appendText(out, Charsets.UTF_8)
        }
    }
}

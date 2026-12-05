package com.offnote.app

import java.io.File

/**
 * Pure rules for "Export notes": which voice/drawing files go into the
 * export and the one-line result. No Android or SQL here so they are unit
 * tested on the JVM.
 */
object NoteExportPlan {
    /** The columns of a note the export needs; never its text. */
    data class NoteRef(
        val id: Long,
        val kind: String,
        /** Relative path under filesDir for own voice/ink notes, else "". */
        val data: String,
        val sha256: String?,
        val mime: String?,
    )

    data class Entry(val path: String, val noteId: Long, val kind: String, val mime: String, val file: File)

    data class Selection(val entries: List<Entry>, val missing: Int)

    /**
     * Own files (`data` is a path under [filesDir]) that exist are included;
     * those that do not are counted as missing. Notes from another device are
     * included only when already cached under [cacheDir]/attachments/<sha256>.
     */
    fun select(notes: List<NoteRef>, filesDir: File, cacheDir: File, exists: (File) -> Boolean = { it.isFile }): Selection {
        val entries = ArrayList<Entry>()
        val seen = HashSet<String>()
        var missing = 0
        for (n in notes) {
            if (n.kind != "voice" && n.kind != "ink") continue
            if (n.data.isNotBlank()) {
                val rel = n.data.replace('\\', '/')
                val file = File(filesDir, rel)
                if (!isInside(filesDir, file) || !exists(file)) {
                    missing++
                    continue
                }
                if (seen.add(rel)) entries.add(Entry(rel, n.id, n.kind, n.mime ?: Attachments.mimeFor(file) ?: defaultMime(n.kind), file))
            } else {
                val sha = n.sha256?.lowercase() ?: continue
                if (!Attachments.isSha256(sha)) continue
                val file = File(File(cacheDir, "attachments"), sha)
                val path = "attachments/$sha"
                if (exists(file) && seen.add(path)) entries.add(Entry(path, n.id, n.kind, n.mime ?: defaultMime(n.kind), file))
            }
        }
        return Selection(entries, missing)
    }

    private fun defaultMime(kind: String) = if (kind == "ink") "image/png" else "application/octet-stream"

    private fun isInside(base: File, file: File): Boolean {
        val root = base.canonicalFile.path + File.separator
        return file.canonicalFile.path.startsWith(root)
    }

    /** "Exported 123 notes and 8 recordings." plus drawings and missing files when any. */
    fun summary(notes: Int, entries: List<Entry>, missing: Int): String {
        val recordings = entries.count { it.kind == "voice" }
        val drawings = entries.count { it.kind == "ink" }
        val parts = ArrayList<String>()
        parts.add(plural(notes, "note"))
        if (recordings > 0) parts.add(plural(recordings, "recording"))
        if (drawings > 0) parts.add(plural(drawings, "drawing"))
        val list = if (parts.size == 1) parts[0] else parts.dropLast(1).joinToString(", ") + " and " + parts.last()
        val tail = if (missing > 0) " " + (if (missing == 1) "1 file was missing." else "$missing files were missing.") else ""
        return "Exported $list.$tail"
    }

    private fun plural(n: Int, word: String) = if (n == 1) "1 $word" else "$n ${word}s"
}

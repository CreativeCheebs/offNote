package com.offnote.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * "Export notes": one self-contained SQLite file holding a consistent copy
 * of the Room database plus every voice/drawing file as BLOB rows. The live
 * database is never closed or replaced. Never logs note text or file bytes.
 */
object NoteExporter {
    /** Runs on the calling thread - call from Dispatchers.IO. Returns the result line. */
    fun export(context: Context, uri: Uri): String {
        val app = context.applicationContext
        val tmp = File(app.cacheDir, "offnote-export.sqlite")
        try {
            tmp.delete()
            copyDatabase(app, tmp)
            val message = addFiles(app, tmp)
            val out = app.contentResolver.openOutputStream(uri, "wt") ?: error("no output")
            out.use { o -> tmp.inputStream().use { it.copyTo(o) } }
            return message
        } finally {
            tmp.delete()
            File(tmp.path + "-journal").delete()
        }
    }

    /** Consistent snapshot of the live DB: VACUUM INTO (SQLite 3.27+), else checkpoint and copy. */
    private fun copyDatabase(app: Context, dest: File) {
        val db = NoteDatabase.get(app).openHelper.writableDatabase
        try {
            db.execSQL("VACUUM INTO '" + dest.path.replace("'", "''") + "'")
        } catch (e: Exception) {
            dest.delete()
            db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
            app.getDatabasePath("offnote.db").inputStream().use { i -> dest.outputStream().use { i.copyTo(it) } }
        }
    }

    private fun addFiles(app: Context, tmp: File): String {
        val copy = SQLiteDatabase.openDatabase(tmp.path, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            copy.rawQuery("PRAGMA journal_mode=DELETE", null).use { it.moveToFirst() }
            val notes = ArrayList<NoteExportPlan.NoteRef>()
            var noteCount = 0
            copy.rawQuery(
                "SELECT id, kind, data, attachment_sha256, attachment_mime, draft FROM notes ORDER BY id",
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    if (c.getInt(5) != 0) continue
                    noteCount++
                    notes.add(
                        NoteExportPlan.NoteRef(
                            c.getLong(0), c.getString(1) ?: "text", c.getString(2) ?: "",
                            c.getString(3), c.getString(4),
                        ),
                    )
                }
            }
            val sel = NoteExportPlan.select(notes, app.filesDir, app.cacheDir)
            copy.beginTransaction()
            try {
                copy.execSQL(
                    "CREATE TABLE IF NOT EXISTS files (path TEXT PRIMARY KEY, note_id INTEGER, kind TEXT, " +
                        "mime TEXT, size INTEGER, sha256 TEXT, data BLOB)",
                )
                copy.execSQL("CREATE TABLE IF NOT EXISTS export_info (key TEXT PRIMARY KEY, value TEXT)")
                var stored = 0
                var missing = sel.missing
                val kept = ArrayList<NoteExportPlan.Entry>()
                for (e in sel.entries) {
                    val bytes = try { e.file.readBytes() } catch (x: java.io.IOException) { missing++; continue }
                    val cv = ContentValues().apply {
                        put("path", e.path)
                        put("note_id", e.noteId)
                        put("kind", e.kind)
                        put("mime", e.mime)
                        put("size", bytes.size.toLong())
                        put("sha256", Attachments.sha256Hex(e.file))
                        put("data", bytes)
                    }
                    copy.insertWithOnConflict("files", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                    kept.add(e)
                    stored++
                }
                val info = linkedMapOf(
                    "app_version" to appVersion(app),
                    "exported_at" to SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
                        .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date()),
                    "schema_version" to copy.version.toString(),
                    "note_count" to noteCount.toString(),
                    "file_count" to stored.toString(),
                    "missing_count" to missing.toString(),
                )
                for ((k, v) in info) {
                    copy.execSQL("INSERT OR REPLACE INTO export_info (key, value) VALUES (?, ?)", arrayOf<Any>(k, v))
                }
                copy.setTransactionSuccessful()
                return NoteExportPlan.summary(noteCount, kept, missing)
            } finally {
                copy.endTransaction()
            }
        } finally {
            copy.close()
        }
    }

    private fun appVersion(app: Context): String =
        try { app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "" } catch (e: Exception) { "" }
}

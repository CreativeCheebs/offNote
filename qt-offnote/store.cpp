#include "store.h"

#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QUuid>
#include <sqlite3.h>

namespace {

// Version 1. Byte-compatible with the notes table every earlier desktop client created; never edit
// it, add a MigrationStep instead.
const char kSchema[] =
    "CREATE TABLE IF NOT EXISTS notes ("
    "id INTEGER PRIMARY KEY AUTOINCREMENT,"
    "created_at TEXT NOT NULL,"
    "data TEXT NOT NULL,"
    "tags TEXT,"
    "targets TEXT,"
    "processed INTEGER NOT NULL DEFAULT 0,"
    "processed_at TEXT,"
    "error TEXT,"
    "source TEXT);";

QString text(sqlite3_stmt *stmt, int col) {
    const unsigned char *t = sqlite3_column_text(stmt, col);
    return t ? QString::fromUtf8(reinterpret_cast<const char *>(t)) : QString();
}

bool run(sqlite3 *db, const char *sql, const QList<QString> &args) {
    sqlite3_stmt *stmt = nullptr;
    if (sqlite3_prepare_v2(db, sql, -1, &stmt, nullptr) != SQLITE_OK) return false;
    QList<QByteArray> bytes;
    for (const QString &a : args) bytes.append(a.toUtf8());
    for (int i = 0; i < bytes.size(); ++i) sqlite3_bind_text(stmt, i + 1, bytes[i].constData(), bytes[i].size(), SQLITE_TRANSIENT);
    const int rc = sqlite3_step(stmt);
    sqlite3_finalize(stmt);
    return rc == SQLITE_DONE;
}

int userVersion(sqlite3 *db) {
    sqlite3_stmt *stmt = nullptr;
    int version = -1;
    if (sqlite3_prepare_v2(db, "PRAGMA user_version", -1, &stmt, nullptr) == SQLITE_OK && sqlite3_step(stmt) == SQLITE_ROW)
        version = sqlite3_column_int(stmt, 0);
    sqlite3_finalize(stmt);
    return version;
}

bool hasNotesTable(sqlite3 *db) {
    sqlite3_stmt *stmt = nullptr;
    bool found = false;
    if (sqlite3_prepare_v2(db, "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'notes'", -1, &stmt, nullptr) == SQLITE_OK)
        found = sqlite3_step(stmt) == SQLITE_ROW;
    sqlite3_finalize(stmt);
    return found;
}

QString lastError(sqlite3 *db) { return QString::fromUtf8(sqlite3_errmsg(db)); }

// Online copy of the whole database (WAL contents included) to `target`.
bool backupTo(sqlite3 *db, const QString &target, QString *error) {
    QFile::remove(target);
    sqlite3 *copy = nullptr;
    int rc = sqlite3_open(QFile::encodeName(target), &copy);
    if (rc == SQLITE_OK) {
        sqlite3_backup *backup = sqlite3_backup_init(copy, "main", db, "main");
        if (backup) {
            rc = sqlite3_backup_step(backup, -1);
            sqlite3_backup_finish(backup);
            rc = rc == SQLITE_DONE ? SQLITE_OK : rc;
        } else {
            rc = sqlite3_errcode(copy);
        }
    }
    if (rc != SQLITE_OK && error) *error = QStringLiteral("could not back up the note database before upgrading it");
    if (copy) sqlite3_close(copy);
    return rc == SQLITE_OK;
}

// Runs `sql` and stamps `version` in one BEGIN IMMEDIATE transaction. The version is read again
// inside the transaction, so a second Store opening the same file at once does nothing twice.
bool applyStep(sqlite3 *db, int version, const QStringList &sql, QString *error) {
    if (sqlite3_exec(db, "BEGIN IMMEDIATE", nullptr, nullptr, nullptr) != SQLITE_OK) {
        if (error) *error = lastError(db);
        return false;
    }
    bool ok = true;
    if (userVersion(db) < version) {
        for (const QString &statement : sql) {
            ok = sqlite3_exec(db, statement.toUtf8().constData(), nullptr, nullptr, nullptr) == SQLITE_OK;
            if (!ok) break;
        }
        if (ok) ok = sqlite3_exec(db, QStringLiteral("PRAGMA user_version = %1").arg(version).toUtf8().constData(),
                                  nullptr, nullptr, nullptr) == SQLITE_OK;
    }
    if (ok) ok = sqlite3_exec(db, "COMMIT", nullptr, nullptr, nullptr) == SQLITE_OK;
    if (!ok) {
        if (error) *error = lastError(db);
        sqlite3_exec(db, "ROLLBACK", nullptr, nullptr, nullptr);
    }
    return ok;
}

}  // namespace

QList<MigrationStep> storeMigrations() {
    return {{1, {QString::fromLatin1(kSchema)}},
            {2, {"ALTER TABLE notes ADD COLUMN uuid TEXT",
                 "ALTER TABLE notes ADD COLUMN synced INTEGER NOT NULL DEFAULT 0",
                 "CREATE UNIQUE INDEX IF NOT EXISTS index_notes_uuid ON notes(uuid)",
                 "CREATE TABLE IF NOT EXISTS sync_state (key TEXT PRIMARY KEY, value TEXT NOT NULL DEFAULT '')"}},
            // Voice and drawing notes pulled from the account; existing rows become text notes.
            {3, {"ALTER TABLE notes ADD COLUMN kind TEXT NOT NULL DEFAULT 'text'",
                 "ALTER TABLE notes ADD COLUMN attachment_sha256 TEXT",
                 "ALTER TABLE notes ADD COLUMN attachment_mime TEXT",
                 "ALTER TABLE notes ADD COLUMN attachment_size INTEGER",
                 "ALTER TABLE notes ADD COLUMN attachment_available INTEGER NOT NULL DEFAULT 0"}}};
}

// Gives every pre-sync row a random UUID so the whole history uploads once.
bool backfillUuids(sqlite3 *db) {
    sqlite3_stmt *stmt = nullptr;
    if (sqlite3_prepare_v2(db, "SELECT id FROM notes WHERE uuid IS NULL", -1, &stmt, nullptr) != SQLITE_OK)
        return false;
    QList<qint64> ids;
    while (sqlite3_step(stmt) == SQLITE_ROW) ids.append(sqlite3_column_int64(stmt, 0));
    sqlite3_finalize(stmt);
    for (qint64 id : ids) {
        const QString uuid = QUuid::createUuid().toString(QUuid::WithoutBraces);
        if (!run(db, "UPDATE notes SET uuid = ?1 WHERE id = ?2", {uuid, QString::number(id)})) return false;
    }
    return true;
}

Store::~Store() {
    if (db) sqlite3_close(db);
}

bool Store::open(const QString &path, QString *error) { return open(path, storeMigrations(), error); }

bool Store::open(const QString &path, const QList<MigrationStep> &steps, QString *error) {
    QDir().mkpath(QFileInfo(path).absolutePath());
    blocked.clear();
    const int latest = steps.isEmpty() ? 0 : steps.last().version;
    auto fail = [&](const QString &why) {
        if (error) *error = why.isEmpty() ? QStringLiteral("could not open the note database") : why;
        if (db) sqlite3_close(db);
        db = nullptr;
        return false;
    };
    if (sqlite3_open(QFile::encodeName(path), &db) != SQLITE_OK) return fail(db ? lastError(db) : QString());
    sqlite3_busy_timeout(db, 5000);

    // Read the version before touching anything, so a newer database is never written to.
    int current = userVersion(db);
    if (current < 0) return fail(lastError(db));
    if (current > latest) {
        sqlite3_close(db);
        db = nullptr;
        if (sqlite3_open_v2(QFile::encodeName(path), &db, SQLITE_OPEN_READONLY, nullptr) != SQLITE_OK)
            return fail(db ? lastError(db) : QString());
        sqlite3_busy_timeout(db, 5000);
        blocked = QStringLiteral("This database is from a newer Offnote (version %1). Update Offnote; notes cannot be "
                                 "saved or delivered by this version.").arg(current);
        if (error) *error = blocked;
        return true;
    }

    if (sqlite3_exec(db, "PRAGMA journal_mode=WAL;", nullptr, nullptr, nullptr) != SQLITE_OK) return fail(lastError(db));
    {
        // Which columns exist decides which SELECTs are safe below.
        sqlite3_stmt *stmt = nullptr;
        if (sqlite3_prepare_v2(db, "PRAGMA table_info(notes)", -1, &stmt, nullptr) == SQLITE_OK) {
            while (sqlite3_step(stmt) == SQLITE_ROW) {
                const QString name = QString::fromUtf8(reinterpret_cast<const char *>(sqlite3_column_text(stmt, 1)));
                if (name == "uuid") syncCols = true;
                if (name == "kind") attachCols = true;
            }
        }
        sqlite3_finalize(stmt);
    }
    // An existing outbox from before versioning: the notes table is version 1 as it stands.
    if (current == 0 && hasNotesTable(db)) {
        QString why;
        if (!applyStep(db, 1, {}, &why)) return fail(why);
        current = userVersion(db);
    }
    for (const MigrationStep &step : steps) {
        if (step.version <= current) continue;
        QString why;
        // A fresh database has nothing to lose; an existing one is copied first.
        if (current >= 1 && !backupTo(db, path + QStringLiteral(".bak-v%1").arg(current), &why)) return fail(why);
        if (!applyStep(db, step.version, step.sql, &why)) return fail(why);
        current = userVersion(db);
    }
    if (blocked.isEmpty() && current >= 2 && !backfillUuids(db)) return fail(lastError(db));
    // Recompute after migrating: the table may have gained the columns above.
    if (blocked.isEmpty() && current >= 2) syncCols = true;
    if (blocked.isEmpty() && current >= 3) attachCols = true;
    return true;
}

bool Store::write(const char *sql, const QList<QString> &args, QString *error) {
    if (!blocked.isEmpty()) {
        if (error) *error = blocked;
        return false;
    }
    const bool ok = run(db, sql, args);
    if (!ok && error) *error = QString::fromUtf8(sqlite3_errmsg(db));
    return ok;
}

bool Store::insert(const QString &createdAt, const QString &data, const QString &tags, const QString &targets,
                   const QString &source, QString *error) {
    const QString uuid = QUuid::createUuid().toString(QUuid::WithoutBraces);
    return write("INSERT INTO notes (created_at,data,tags,targets,processed,source,uuid,synced) VALUES (?1,?2,?3,?4,0,?5,?6,0)",
                 {createdAt, data, tags, targets, source, uuid}, error);
}

QList<NoteRow> Store::query(const char *sql, int limit) {
    QList<NoteRow> rows;
    sqlite3_stmt *stmt = nullptr;
    if (sqlite3_prepare_v2(db, sql, -1, &stmt, nullptr) != SQLITE_OK) return rows;
    if (limit > 0) sqlite3_bind_int(stmt, 1, limit);
    while (sqlite3_step(stmt) == SQLITE_ROW) {
        NoteRow r;
        r.id = sqlite3_column_int64(stmt, 0);
        r.createdAt = text(stmt, 1);
        r.data = text(stmt, 2);
        r.tags = text(stmt, 3);
        r.targets = text(stmt, 4);
        r.processed = sqlite3_column_int(stmt, 5) != 0;
        r.error = text(stmt, 6);
        r.source = text(stmt, 7);
        if (sqlite3_column_count(stmt) > 9) {
            r.uuid = text(stmt, 8);
            r.synced = sqlite3_column_int(stmt, 9) != 0;
        }
        if (sqlite3_column_count(stmt) > 14) {
            const QString kind = text(stmt, 10);
            r.kind = kind.isEmpty() ? QStringLiteral("text") : kind;
            r.attachmentSha256 = text(stmt, 11);
            r.attachmentMime = text(stmt, 12);
            r.attachmentSize = sqlite3_column_int64(stmt, 13);
            r.attachmentAvailable = sqlite3_column_int(stmt, 14) != 0;
        }
        rows.append(r);
    }
    sqlite3_finalize(stmt);
    return rows;
}

// Older files (and a newer app's database opened read-only) may lack the
// sync or attachment columns, so only the ones that exist are selected.
QByteArray Store::columns() const {
    QByteArray cols = "id,created_at,data,tags,targets,processed,error,source";
    if (syncCols) cols += ",uuid,synced";
    if (syncCols && attachCols) cols += ",kind,attachment_sha256,attachment_mime,attachment_size,attachment_available";
    return cols;
}

QList<NoteRow> Store::pending() {
    const QByteArray sql = "SELECT " + columns() + " FROM notes WHERE processed = 0 ORDER BY id";
    return query(sql.constData(), 0);
}

QList<NoteRow> Store::serverAudio(int limit) {
    if (!attachCols) return {};
    const QByteArray sql = "SELECT " + columns() +
                           " FROM notes WHERE kind = 'voice' AND attachment_available = 1 AND attachment_sha256 IS NOT NULL"
                           " AND attachment_sha256 <> '' ORDER BY id DESC LIMIT ?1";
    return query(sql.constData(), limit > 0 ? limit : 50);
}

QList<NoteRow> Store::recent(int limit) {
    // A limit of 0 or less means all rows; kept explicit so callers never
    // depend on what an unbound LIMIT parameter does.
    const QByteArray ordered = "SELECT " + columns() + " FROM notes ORDER BY id DESC";
    if (limit <= 0)
        return query(ordered.constData(), 0);
    return query((ordered + " LIMIT ?1").constData(), limit);
}

QList<NoteRow> Store::unsynced(int limit) {
    // Finished text rows this device made but the hub hasn't confirmed.
    // Drafts are separate rows only while being typed; anything reaching
    // insert() is a finished note.
    if (limit <= 0) limit = 200;
    const QByteArray sql =
        "SELECT id,created_at,data,tags,targets,processed,error,source,uuid,synced FROM notes WHERE synced = 0 AND uuid IS NOT NULL AND uuid <> '' ORDER BY id LIMIT ?1";
    QList<NoteRow> rows;
    sqlite3_stmt *stmt = nullptr;
    if (sqlite3_prepare_v2(db, sql.constData(), -1, &stmt, nullptr) != SQLITE_OK) return rows;
    sqlite3_bind_int(stmt, 1, limit);
    while (sqlite3_step(stmt) == SQLITE_ROW) {
        NoteRow r;
        r.id = sqlite3_column_int64(stmt, 0);
        r.createdAt = text(stmt, 1);
        r.data = text(stmt, 2);
        r.tags = text(stmt, 3);
        r.targets = text(stmt, 4);
        r.processed = sqlite3_column_int(stmt, 5) != 0;
        r.error = text(stmt, 6);
        r.source = text(stmt, 7);
        r.uuid = text(stmt, 8);
        r.synced = false;
        rows.append(r);
    }
    sqlite3_finalize(stmt);
    return rows;
}

bool Store::markSynced(const QList<qint64> &ids) {
    if (ids.isEmpty()) return true;
    QList<QString> args;
    QString sql = "UPDATE notes SET synced = 1 WHERE id IN (";
    for (int i = 0; i < ids.size(); ++i) {
        sql += (i ? ",?" : "?") + QString::number(i + 1);
        args.append(QString::number(ids[i]));
    }
    sql += ")";
    return write(sql.toUtf8().constData(), args);
}

QString Store::syncWatermark() {
    sqlite3_stmt *stmt = nullptr;
    QString value;
    if (sqlite3_prepare_v2(db, "SELECT value FROM sync_state WHERE key = 'watermark'", -1, &stmt, nullptr) == SQLITE_OK &&
        sqlite3_step(stmt) == SQLITE_ROW)
        value = text(stmt, 0);
    sqlite3_finalize(stmt);
    return value;
}

bool Store::setSyncWatermark(const QString &value) {
    return write("INSERT INTO sync_state (key, value) VALUES ('watermark', ?1) "
                 "ON CONFLICT(key) DO UPDATE SET value = excluded.value",
                 {value});
}

QString Store::syncOwner() {
    sqlite3_stmt *stmt = nullptr;
    QString value;
    if (sqlite3_prepare_v2(db, "SELECT value FROM sync_state WHERE key = 'owner'", -1, &stmt, nullptr) == SQLITE_OK &&
        sqlite3_step(stmt) == SQLITE_ROW) value = text(stmt, 0);
    sqlite3_finalize(stmt);
    return value;
}

bool Store::setSyncOwner(const QString &value) {
    return write("INSERT INTO sync_state (key, value) VALUES ('owner', ?1) ON CONFLICT(key) DO NOTHING", {value});
}

bool Store::replaceSyncOwner(const QString &value) {
    return write("INSERT INTO sync_state (key, value) VALUES ('owner', ?1) ON CONFLICT(key) DO UPDATE SET value = excluded.value", {value});
}

int Store::totalCount() {
    sqlite3_stmt *stmt = nullptr;
    int count = 0;
    if (sqlite3_prepare_v2(db, "SELECT COUNT(*) FROM notes", -1, &stmt, nullptr) == SQLITE_OK &&
        sqlite3_step(stmt) == SQLITE_ROW)
        count = sqlite3_column_int(stmt, 0);
    sqlite3_finalize(stmt);
    return count;
}

int Store::pendingCount() {
    sqlite3_stmt *stmt = nullptr;
    int count = 0;
    if (sqlite3_prepare_v2(db, "SELECT COUNT(*) FROM notes WHERE processed = 0", -1, &stmt, nullptr) == SQLITE_OK &&
        sqlite3_step(stmt) == SQLITE_ROW)
        count = sqlite3_column_int(stmt, 0);
    sqlite3_finalize(stmt);
    return count;
}

int Store::failedCount() {
    sqlite3_stmt *stmt = nullptr;
    int count = 0;
    if (sqlite3_prepare_v2(db, "SELECT COUNT(*) FROM notes WHERE processed = 0 AND error IS NOT NULL AND error != ''", -1, &stmt, nullptr) == SQLITE_OK &&
        sqlite3_step(stmt) == SQLITE_ROW)
        count = sqlite3_column_int(stmt, 0);
    sqlite3_finalize(stmt);
    return count;
}

bool Store::markProcessed(qint64 id, const QString &processedAt) {
    return write("UPDATE notes SET processed = 1, processed_at = ?1, error = NULL WHERE id = ?2",
                 {processedAt, QString::number(id)});
}

bool Store::markError(qint64 id, const QString &error) {
    return write("UPDATE notes SET error = ?1 WHERE id = ?2", {error, QString::number(id)});
}

bool Store::updateTargets(qint64 id, const QString &targets) {
    return write("UPDATE notes SET targets = ?1 WHERE id = ?2", {targets, QString::number(id)});
}

bool Store::insertPulled(const QString &createdAt, const QString &data, const QString &tags, const QString &uuid, QString *error) {
    NoteRow note;
    note.createdAt = createdAt;
    note.data = data;
    note.tags = tags;
    note.uuid = uuid;
    note.processed = true;
    return insertPulled(note, error);
}

bool Store::insertPulled(const NoteRow &note, QString *error) {
    const QString kind = note.kind.isEmpty() ? QStringLiteral("text") : note.kind;
    const bool hasFile = !note.attachmentSha256.isEmpty();
    return write("INSERT INTO notes (created_at,data,tags,targets,processed,source,uuid,synced,"
                 "kind,attachment_sha256,attachment_mime,attachment_size,attachment_available) "
                 "VALUES (?1,?2,?3,?4,?5,'sync',?6,1,?7,NULLIF(?8,''),NULLIF(?9,''),NULLIF(?10,''),?11) "
                 "ON CONFLICT(uuid) DO UPDATE SET attachment_available = excluded.attachment_available "
                 "WHERE notes.source = 'sync'",
                 {note.createdAt, note.data, note.tags, note.processed ? QString() : note.targets,
                  note.processed ? QStringLiteral("1") : QStringLiteral("0"), note.uuid, kind, note.attachmentSha256,
                  hasFile ? note.attachmentMime : QString(), hasFile ? QString::number(note.attachmentSize) : QString(),
                  hasFile && note.attachmentAvailable ? QStringLiteral("1") : QStringLiteral("0")},
                 error);
}

QString Store::syncState(const QString &key) {
    sqlite3_stmt *stmt = nullptr;
    QString value;
    const QByteArray k = key.toUtf8();
    if (sqlite3_prepare_v2(db, "SELECT value FROM sync_state WHERE key = ?1", -1, &stmt, nullptr) == SQLITE_OK) {
        sqlite3_bind_text(stmt, 1, k.constData(), k.size(), SQLITE_TRANSIENT);
        if (sqlite3_step(stmt) == SQLITE_ROW) value = text(stmt, 0);
    }
    sqlite3_finalize(stmt);
    return value;
}

bool Store::setSyncState(const QString &key, const QString &value) {
    return write("INSERT INTO sync_state (key, value) VALUES (?1, ?2) ON CONFLICT(key) DO UPDATE SET value = excluded.value",
                 {key, value});
}

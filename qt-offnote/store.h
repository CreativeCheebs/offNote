#pragma once
#include <QList>
#include <QString>
#include <QStringList>

struct sqlite3;

struct NoteRow {
    qint64 id = 0;
    QString createdAt;
    QString data;
    QString tags;
    QString targets;  // comma-separated connection names still to deliver
    QString error;
    QString source;
    bool processed = false;
    QString uuid;     // client-stable sync identity, empty on pre-sync rows until backfilled
    bool synced = false;  // confirmed by the web hub; pulled rows land true
    // Notes with audio or drawings (docs/ACCOUNT-SYNC-V2.md section 3). Rows from
    // before schema version 3 read as plain text notes.
    QString kind = QStringLiteral("text");  // text | voice | ink
    QString attachmentSha256;
    QString attachmentMime;
    qint64 attachmentSize = 0;
    bool attachmentAvailable = false;  // the file is on the server
};

// One forward step of the quicknote.db schema. PRAGMA user_version records the last step
// applied; version 1 is the original notes table.
struct MigrationStep {
    int version;
    QStringList sql;
};
// Every step this client knows, oldest first. The last one is the highest version it can write.
QList<MigrationStep> storeMigrations();

// The durable note outbox in %APPDATA%\QuickNote\quicknote.db: the notes table, WAL mode and
// a busy timeout, kept compatible with databases written by earlier desktop clients.
// One Store per thread; a Store is not thread-safe.
class Store {
public:
    Store() = default;
    ~Store();
    Store(const Store &) = delete;
    Store &operator=(const Store &) = delete;

    // Opens the database and brings it up to the newest known version. user_version 0 with a
    // notes table is an existing database and only gets stamped as version 1. Before a step
    // changes an existing database, a copy is written to <path>.bak-v<old version>, and every
    // step runs in its own BEGIN IMMEDIATE transaction. A database from a newer Offnote is
    // opened read-only: open() succeeds, readOnlyReason() says why, and every write fails.
    bool open(const QString &path, QString *error);
    bool open(const QString &path, const QList<MigrationStep> &steps, QString *error);
    // Empty when writes are allowed.
    QString readOnlyReason() const { return blocked; }
    bool insert(const QString &createdAt, const QString &data, const QString &tags, const QString &targets,
                const QString &source, QString *error);
    QList<NoteRow> pending();               // processed = 0
    QList<NoteRow> recent(int limit);       // newest first; limit <= 0 returns every row
    int totalCount();
    int pendingCount();
    int failedCount();
    bool markProcessed(qint64 id, const QString &processedAt);
    bool markError(qint64 id, const QString &error);
    bool updateTargets(qint64 id, const QString &targets);
    // Sync: finished text rows this device made but the hub hasn't confirmed.
    QList<NoteRow> unsynced(int limit);
    bool markSynced(const QList<qint64> &ids);
    // Sync watermark (newest server timestamp seen), kept in the database so
    // it travels with the outbox it describes.
    QString syncWatermark();
    bool setSyncWatermark(const QString &value);
    QString syncOwner();
    bool setSyncOwner(const QString &value);
    // Only for the same account at a new address (proved by the caller).
    bool replaceSyncOwner(const QString &value);
    // Files one pulled server row: processed with no targets, so delivery
    // never re-posts it. OR IGNORE dedupes re-pulled pages by uuid.
    bool insertPulled(const QString &createdAt, const QString &data, const QString &tags, const QString &uuid, QString *error = nullptr);
    // Files one pulled row as given: `processed`, `targets`, kind and attachment
    // fields are taken from `note`. A row already present (same uuid) only gets
    // its attachment_available refreshed when it came from sync.
    bool insertPulled(const NoteRow &note, QString *error = nullptr);
    // Small key/value sync state (config revision, link time, ...), kept in the
    // sync_state table next to the watermark.
    QString syncState(const QString &key);
    bool setSyncState(const QString &key, const QString &value);
    // Pulled voice notes whose audio is on the server, newest first.
    QList<NoteRow> serverAudio(int limit);

private:
    QList<NoteRow> query(const char *sql, int limit);
    bool write(const char *sql, const QList<QString> &args, QString *error = nullptr);
    sqlite3 *db = nullptr;
    QString blocked;
    // True when the notes table already carries the v2 sync columns. Reads
    // stay compatible with older files (including a newer app's database
    // opened read-only) by selecting only the columns that exist.
    bool syncCols = false;
    bool attachCols = false;  // the version 3 kind/attachment columns exist
    QByteArray columns() const;
};

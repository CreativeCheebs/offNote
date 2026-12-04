// Plain-assert tests for the routing, config and delivery core. App data is
// isolated under a scratch test root, while Windows DPAPI uses the real profile.
// When OFFNOTE_TEST_SIDECAR is set, tests also run against a local
// stub of the AFFiNE sidecar (see sidecar_stub.py).
#include "../config.h"
#include "../delivery.h"
#include "../draft.h"
#include "../qrlogin.h"
#include "../router.h"
#include "../secstore.h"
#include "../shortcut.h"
#include "../store.h"
#include "../sync.h"
#include "../qr/qrcodegen.hpp"

#include <QCoreApplication>
#include <QDir>
#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QSet>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QTimeZone>
#include <cstdio>
#include <sqlite3.h>

static int failures = 0;
#define CHECK(cond)                                                                \
    do {                                                                           \
        if (!(cond)) { ++failures; std::printf("FAIL %s:%d  %s\n", __FILE__, __LINE__, #cond); } \
    } while (0)

static QByteArray slurp(const QString &path) {
    QFile f(path);
    return f.open(QIODevice::ReadOnly) ? f.readAll() : QByteArray("<missing>");
}

static void testTags() {
    CHECK(extractTags("#work note") == QStringList{"work"});
    CHECK(extractTags("a #work b") == QStringList{"work"});
    CHECK(extractTags("# heading text").isEmpty());
    CHECK(extractTags("email a#b.com").isEmpty());
    CHECK(extractTags("#work and #work.") == QStringList{"work"});
    CHECK(extractTags("#idea, then #work!") == (QStringList{"idea", "work"}));
    CHECK(extractTags("#nested/tag ok") == QStringList{"nested/tag"});
    CHECK(extractTags("line one\n#todo later") == QStringList{"todo"});
    const QString unicode = QString::fromUtf8("\xf0\x9f\x98\x80 #\xf0\x90\x90\x80!");
    const auto spans = tagSpans(unicode);
    CHECK(spans.size() == 1 && spans[0].start == 3 && spans[0].length == 3);
    CHECK(extractTags(unicode) == QStringList{QString::fromUtf8("\xf0\x90\x90\x80")});
}

static void testRouting() {
    AppConfig c;
    c.tagRoutes = {{"work", "w"}, {"idea", "i"}, {"todo", "w"}};
    c.defaultConnection = "personal";
    CHECK(resolveTargets(c, {}) == QStringList{"personal"});
    CHECK(resolveTargets(c, {"random"}) == QStringList{"personal"});
    CHECK(resolveTargets(c, {"work", "idea", "todo"}) == (QStringList{"w", "i"}));
}

static void testShortcuts() {
    Shortcut s = parseShortcut("Alt+Space");
    CHECK(s.valid() && s.mods == kModAlt && s.vk == 0x20);
    s = parseShortcut("Ctrl+Shift+N");
    CHECK(s.valid() && s.mods == (kModControl | kModShift) && s.vk == 'N');
    CHECK(parseShortcut("Alt+Enter").vk == 0x0D);
    CHECK(parseShortcut("Alt+F5").vk == 0x74);
    CHECK(!parseShortcut("Bogus+Space").valid());
    CHECK(!parseShortcut("Alt+").valid());
    CHECK(shortcutToString(kModAlt | kModControl, 'K') == "Ctrl+Alt+K");
}

static const char kUserShapedConfig[] =
    "# comment\n"
    "shortcuts:\n"
    "  toggle_note: \"Alt+Space\"\n"
    "  save_note: \"Alt+Enter\"\n"
    "connections:\n"
    "  - name: personal\n"
    "    type: markdown\n"
    "    path: \"notes\"\n"
    "  - name: cloud\n"
    "    type: affine\n"
    "    sidecar_url: http://host.example.ts.net:8787\n"
    "    sidecar_token: s3cret\n"
    "    sidecar_connector: cloud\n"
    "routing:\n"
    "  tags: {} # personalnote: personal\n"
    "  default: cloud\n";

static void testConfig() {
    AppConfig c;
    QString err;
    CHECK(parseConfig(kUserShapedConfig, c, &err));
    CHECK(c.connections.size() == 2 && c.connections[1].sidecarUrl == "http://host.example.ts.net:8787");
    CHECK(c.defaultConnection == "cloud" && c.tagRoutes.isEmpty());
    CHECK(validateConfig(c).isEmpty());

    c.tagRoutes = {{"work", "personal"}, {"123", "cloud"}};
    const QByteArray yaml = serializeConfig(c);
    AppConfig again;
    CHECK(parseConfig(yaml, again, &err));
    CHECK(again.tagRoutes.size() == 2 && again.tagRoutes[1].tag == "123" && again.connections[1].sidecarToken == "s3cret");
    CHECK(yaml.contains("tags:"));

    AppConfig empty = c;
    empty.tagRoutes.clear();
    CHECK(serializeConfig(empty).contains("tags: {}"));  // a map, never null: serde needs it

    AppConfig bad = c;
    bad.connections[0].name = "cloud";  // duplicate
    CHECK(!validateConfig(bad).isEmpty());
    bad = c;
    bad.defaultConnection = "missing";
    CHECK(!validateConfig(bad).isEmpty());
    bad = c;
    bad.toggleNote = "Space";  // no modifier would hijack typing
    CHECK(!validateConfig(bad).isEmpty());

    // Partial configs the Tauri client accepts (serde defaults) must load here too.
    for (const char *partial : {"routing:\n  default: personal\n", "shortcuts:\n  toggle_note: \"Alt+Space\"\n  save_note: \"Alt+Enter\"\nrouting:\n  tags:\n  default: x\n", "", "connections: []\n"}) {
        AppConfig p;
        CHECK(parseConfig(partial, p, &err));
    }
    AppConfig bad2 = c;
    bad2.connections[1].sidecarToken = "abc\r\nX-Evil: 1";
    CHECK(!validateConfig(bad2).isEmpty());
    bad2 = c;
    bad2.connections[1].sidecarUrl = "ftp://host";
    CHECK(!validateConfig(bad2).isEmpty());
    bad2 = c;
    bad2.saveNote = "Space";
    CHECK(!validateConfig(bad2).isEmpty());

    AppConfig broken;
    CHECK(!parseConfig("connections: [ unterminated", broken, &err));
}

static void testWriters() {
    QTemporaryDir dir;
    const QDateTime now(QDate(2026, 9, 13), QTime(14, 5, 9));
    QString err;
    CHECK(writeMarkdown(dir.filePath("md"), "hello", now, &err));
    CHECK(writeMarkdown(dir.filePath("md"), "again", now, &err));
    CHECK(slurp(dir.filePath("md/2026-09-13.md")) ==
          "# Sunday, September 13 2026\n\n- 14:05:09 hello\n- 14:05:09 again\n");
    CHECK(writeMarkdown(dir.filePath("md"), "#idea first\r\nsecond\n\nlast", now, &err));
    CHECK(slurp(dir.filePath("md/2026-09-13.md")).endsWith("- 14:05:09 #idea first\n  second\n  \n  last\n"));
    {
        const QString id = noteClientId("2026-09-13T14:05:09Z", 42);
        CHECK(id == QStringLiteral("qt-%1-42").arg(QDateTime(QDate(2026, 9, 13), QTime(14, 5, 9), QTimeZone::UTC).toMSecsSinceEpoch()));
        CHECK(id == noteClientId("2026-09-13T14:05:09Z", 42));  // stable across retries
        const QJsonObject p = QJsonDocument::fromJson(buildAffinePayload("c", "- x", now.date(), id)).object();
        CHECK(p.value("client_id").toString() == id);
        CHECK(p.value("connector").toString() == "c" && p.value("date").toString() == "2026-09-13");
        CHECK(p.value("texts").toArray().size() == 1);
    }
    CHECK(writeLogseq(dir.filePath("lg"), "one\ntwo", now, &err));
    CHECK(slurp(dir.filePath("lg/journals/2026_09_13.md")) == "- 14:05:09 one\n  two\n");
}

static void testRetry(const QString &sidecar) {
    QTemporaryDir dir;
    qputenv("OFFNOTE_TEST_DATA_DIR", dir.path().toLocal8Bit());
    QFile blocker(dir.filePath("QuickNote/blocker"));
    QDir().mkpath(dir.filePath("QuickNote"));
    CHECK(blocker.open(QIODevice::WriteOnly));
    blocker.close();

    AppConfig c;
    c.defaultConnection = "personal";
    c.connections = {{"personal", "markdown", "notes", {}, {}, {}},
                     {"ideas", "logseq", "graph", {}, {}, {}},
                     {"broken", "markdown", "blocker/sub", {}, {}, {}}};
    c.tagRoutes = {{"idea", "ideas"}};
    if (!sidecar.isEmpty()) c.connections.append({"cloud", "affine", {}, sidecar, "test-token", "c1"});
    QString err;
    CHECK(saveConfig(c, &err));

    {
        Store s;
        CHECK(s.open(dbPath(), &err));
        CHECK(s.insert("2026-09-13T00:00:00Z", "plain note", "", "personal", "qt", &err));
        CHECK(s.insert("2026-09-13T00:00:01Z", "#idea queued before routing existed", "", "", "qt", &err));
        CHECK(s.insert("2026-09-13T00:00:02Z", "to two places", "", "personal,broken", "qt", &err));
        if (!sidecar.isEmpty()) CHECK(s.insert("2026-09-13T00:00:03Z", "to the sidecar", "", "cloud", "qt", &err));
    }
    const RetryResult r = retryPending();
    CHECK(r.error.isEmpty());
    CHECK(r.delivered == (sidecar.isEmpty() ? 2 : 3));
    CHECK(r.failed == 1 && r.pending == 1);

    Store s;
    CHECK(s.open(dbPath(), &err));
    CHECK(s.failedCount() == 1);
    const QList<NoteRow> left = s.pending();
    CHECK(left.size() == 1);
    if (left.size() == 1) {
        CHECK(left[0].targets == "broken");  // "personal" already succeeded: never re-sent
        CHECK(!left[0].error.isEmpty());
        CHECK(!left[0].error.contains("test-token"));
    }
    // The routed-late note went to logseq, not silently marked done.
    CHECK(QDir(dir.filePath("QuickNote/graph/journals")).exists());
    CHECK(QDir(dir.filePath("QuickNote/notes")).exists());

    const RetryResult second = retryPending();  // "broken" is still broken; nothing re-sent
    CHECK(second.delivered == 0 && second.failed == 1);
    const QByteArray daily = slurp(QDir(dir.filePath("QuickNote/notes")).entryInfoList(QDir::Files).value(0).filePath());
    CHECK(daily.count("to two places") == 1 && daily.count("plain note") == 1);
    const QDateTime saved = QDateTime::fromString("2026-09-13T00:00:00Z", Qt::ISODate).toLocalTime();
    const QString savedFile = dir.filePath("QuickNote/notes/" + saved.toString("yyyy-MM-dd") + ".md");
    CHECK(slurp(savedFile).contains(("- " + saved.toString("HH:mm:ss") + " plain note").toUtf8()));
}

static void testQrLogin() {
    AppConfig c;
    c.toggleNote = "Alt+Space";
    c.saveNote = "Alt+Enter";
    c.defaultConnection = "cloud";
    c.connections = {{"personal", "markdown", "notes", {}, {}, {}},
                     {"cloud", "affine", {}, "https://sidecar.example.ts.net:8787", "s3cret", "c1"}};
    c.tagRoutes = {{"work", "cloud"}};
    CHECK(validateConfig(c).isEmpty());

    const QString payload = qrlogin::buildPayload(c);
    CHECK(payload.startsWith("OFFNOTE1:"));
    CHECK(payload.size() <= qrlogin::kMaxPayloadChars);
    CHECK(payload.toLatin1().size() == payload.size());  // base64: plain ASCII only

    QByteArray yaml;
    QString err;
    CHECK(qrlogin::splitPayload(payload, &yaml, &err));
    AppConfig back;
    CHECK(parseConfig(yaml, back, &err));
    CHECK(back.defaultConnection == "cloud");
    CHECK(back.connections.size() == 2 && back.connections[1].sidecarToken == "s3cret");
    CHECK(back.tagRoutes.size() == 1 && back.tagRoutes[0].tag == "work");

    CHECK(!qrlogin::splitPayload("OFFNOTE2:abcd", nullptr, &err));  // wrong prefix
    CHECK(!qrlogin::splitPayload("hello world", nullptr, &err));  // not a login code
    CHECK(!qrlogin::splitPayload("OFFNOTE1:%%%", nullptr, &err));  // bad base64

    // The payload must really encode as a QR matrix (finder corner is dark).
    const qrcodegen::QrCode qr =
        qrcodegen::QrCode::encodeText(payload.toUtf8().constData(), qrcodegen::QrCode::Ecc::MEDIUM);
    CHECK(qr.getSize() >= 21 && qr.getModule(0, 0));
}

static const char kAndroidShapedConfig[] =
    "version: 1\n"
    "shortcuts:\n"
    "  toggle_note: \"Alt+Space\"\n"
    "  save_note: \"Alt+Enter\"\n"
    "  future_shortcut: \"Ctrl+K\"\n"
    "connections:\n"
    "  - name: personal\n"
    "    type: markdown\n"
    "    path: notes\n"
    "    color: \"blue\"\n"
    "  - name: dropme\n"
    "    type: markdown\n"
    "    path: other\n"
    "    marker: \"dropped-with-connection\"\n"
    "  - name: cloud\n"
    "    type: affine\n"
    "    sidecar_url: https://sidecar.example.ts.net:8787\n"
    "    sidecar_token: s3cret\n"
    "    sidecar_connector: c1\n"
    "    retries: 30\n"
    "    enabled: true\n"
    "    labels: [a, \"b\"]\n"
    "routing:\n"
    "  tags:\n"
    "    work: cloud\n"
    "  default: personal\n"
    "  future_rule: keep\n"
    "transcription:\n"
    "  base_url: \"https://stt.example.com/v1\"\n"
    "  api_key: \"0123\"\n"
    "  model: whisper-1\n"
    "future_section:\n"
    "  nested:\n"
    "    flag: yes\n"
    "    empty:\n";

static void testConfigRoundTrip() {
    AppConfig c;
    QString err;
    CHECK(parseConfig(kAndroidShapedConfig, c, &err));
    CHECK(c.versionMajor == 1 && configSaveBlocker(c).isEmpty());
    CHECK(c.connections.size() == 3);
    // What the Settings window does: rename one connection, remove another.
    c.connections[2].name = "cloud2";
    c.tagRoutes[0].connection = "cloud2";
    c.connections.removeAt(1);
    const QByteArray yaml = serializeConfig(c);
    CHECK(yaml.contains("version: 1\n"));
    CHECK(yaml.contains("api_key: \"0123\""));  // stays a string, never octal 83
    CHECK(yaml.contains("retries: 30\n") && yaml.contains("enabled: true\n"));  // plain stays plain
    CHECK(yaml.contains("flag: yes\n"));
    CHECK(yaml.contains("future_shortcut: \"Ctrl+K\"") && yaml.contains("future_rule: keep"));
    CHECK(!yaml.contains("dropped-with-connection"));

    AppConfig back;
    CHECK(parseConfig(yaml, back, &err));
    CHECK(back.connections.size() == 2);
    if (back.connections.size() == 2) {
        CHECK(back.connections[0].extra.contains("color") && !back.connections[0].extra.contains("retries"));
        CHECK(back.connections[1].name == "cloud2" && back.connections[1].extra.contains("retries") &&
              back.connections[1].extra.contains("labels"));
    }
    CHECK(back.extra.contains("transcription") && back.extra.contains("future_section"));
    // A second round trip is stable byte for byte.
    CHECK(serializeConfig(back) == yaml);

    // Unknown keys survive saveConfig on disk too; the backup is refreshed on every save.
    CHECK(saveConfig(c, &err));
    const QByteArray first = slurp(configPath());
    CHECK(first.contains("transcription:") && first.contains("api_key: \"0123\""));
    AppConfig loaded;
    CHECK(loadConfig(loaded, &err));
    loaded.toggleNote = "Ctrl+Alt+N";
    CHECK(saveConfig(loaded, &err));
    CHECK(slurp(configPath() + ".bak-qt") == first);
    CHECK(slurp(configPath() + ".bak-qt-orig") == first);
    CHECK(slurp(configPath()).contains("Ctrl+Alt+N") && slurp(configPath()).contains("api_key: \"0123\""));
    loaded.toggleNote = "Ctrl+Alt+M";
    CHECK(saveConfig(loaded, &err));
    CHECK(slurp(configPath() + ".bak-qt-orig") == first);  // one-time original is never refreshed
    CHECK(slurp(configPath() + ".bak-qt") != first);

    // A config from a newer Offnote loads, but is never saved over.
    AppConfig newer;
    CHECK(parseConfig("version: 2\nrouting:\n  default: personal\nconnections:\n  - name: personal\n    type: markdown\n    path: notes\n",
                      newer, &err));
    CHECK(newer.versionMajor == 2 && newer.defaultConnection == "personal" && newer.connections.size() == 1);
    CHECK(configSaveBlocker(newer).contains("newer Offnote"));
    const QByteArray before = slurp(configPath());
    QString why;
    CHECK(!saveConfig(newer, &why) && why.contains("newer Offnote"));
    CHECK(slurp(configPath()) == before);
    AppConfig odd;
    CHECK(parseConfig("version: banana\n", odd, &err) && !configSaveBlocker(odd).isEmpty());
    AppConfig minor;
    CHECK(parseConfig("version: 1.4\n", minor, &err) && configSaveBlocker(minor).isEmpty());
    AppConfig none;
    CHECK(parseConfig("routing:\n  default: x\n", none, &err) && none.versionMajor == 1);
}

static void testInsecureUrl() {
    CHECK(!isInsecureRemoteUrl("https://sidecar.example.com"));
    CHECK(!isInsecureRemoteUrl("http://localhost:8787"));
    CHECK(!isInsecureRemoteUrl("http://127.0.0.1:8787"));
    CHECK(!isInsecureRemoteUrl("http://[::1]:8787"));
    CHECK(!isInsecureRemoteUrl("http://10.1.2.3"));
    CHECK(!isInsecureRemoteUrl("http://172.16.0.1") && !isInsecureRemoteUrl("http://172.31.255.255"));
    CHECK(isInsecureRemoteUrl("http://172.15.0.1") && isInsecureRemoteUrl("http://172.32.0.1"));
    CHECK(!isInsecureRemoteUrl("http://192.168.1.10:8787"));
    CHECK(!isInsecureRemoteUrl("http://100.64.0.1") && !isInsecureRemoteUrl("http://100.127.255.254"));
    CHECK(isInsecureRemoteUrl("http://100.63.255.255") && isInsecureRemoteUrl("http://100.128.0.1"));
    CHECK(!isInsecureRemoteUrl("http://box.tail1234.ts.net:8787") && !isInsecureRemoteUrl("http://BOX.Tail1234.TS.NET"));
    CHECK(!isInsecureRemoteUrl("http://[fd7a:115c:a1e0::1]:8787"));
    CHECK(isInsecureRemoteUrl("http://sidecar.example.com"));
    CHECK(isInsecureRemoteUrl("http://10.0.0.1.example.com"));
    CHECK(isInsecureRemoteUrl("http://8.8.8.8"));
    CHECK(isInsecureRemoteUrl("http://ts.net.example.com"));
}

// Every column of every row, NULL kept distinct from '', plus the table's DDL.
static QByteArray dumpDb(const QString &path) {
    sqlite3 *db = nullptr;
    QByteArray out;
    if (sqlite3_open_v2(QFile::encodeName(path), &db, SQLITE_OPEN_READONLY, nullptr) != SQLITE_OK) {
        sqlite3_close(db);
        return "<cannot open>";
    }
    sqlite3_stmt *stmt = nullptr;
    sqlite3_prepare_v2(db, "SELECT sql FROM sqlite_master WHERE name = 'notes'", -1, &stmt, nullptr);
    if (sqlite3_step(stmt) == SQLITE_ROW) out += reinterpret_cast<const char *>(sqlite3_column_text(stmt, 0));
    sqlite3_finalize(stmt);
    sqlite3_prepare_v2(db, "SELECT id,created_at,data,tags,targets,processed,processed_at,error,source FROM notes ORDER BY id", -1, &stmt, nullptr);
    while (sqlite3_step(stmt) == SQLITE_ROW) {
        out += "\n";
        for (int i = 0; i < 9; ++i) {
            if (sqlite3_column_type(stmt, i) == SQLITE_NULL) { out += "|NULL"; continue; }
            const char *bytes = static_cast<const char *>(sqlite3_column_blob(stmt, i));
            out += "|" + QByteArray(bytes, sqlite3_column_bytes(stmt, i));
        }
    }
    sqlite3_finalize(stmt);
    sqlite3_close(db);
    return out;
}

// The row part of a dumpDb() result: SQLite rewrites sqlite_master.sql when
// columns are added, so the DDL line legitimately changes across migrations
// while the rows must stay byte-identical.
static QByteArray dumpRowsOnly(const QByteArray &dump) {
    const int i = dump.indexOf('\n');
    return i < 0 ? QByteArray() : dump.mid(i + 1);
}

static int dbUserVersion(const QString &path) {
    sqlite3 *db = nullptr;
    int v = -1;
    if (sqlite3_open_v2(QFile::encodeName(path), &db, SQLITE_OPEN_READONLY, nullptr) == SQLITE_OK) {
        sqlite3_stmt *stmt = nullptr;
        if (sqlite3_prepare_v2(db, "PRAGMA user_version", -1, &stmt, nullptr) == SQLITE_OK && sqlite3_step(stmt) == SQLITE_ROW)
            v = sqlite3_column_int(stmt, 0);
        sqlite3_finalize(stmt);
    }
    sqlite3_close(db);
    return v;
}

// A quicknote.db as earlier clients left it: the notes table, WAL mode, no user_version.
static void makeFixtureDb(const QString &path, int userVersion) {
    sqlite3 *db = nullptr;
    CHECK(sqlite3_open(QFile::encodeName(path), &db) == SQLITE_OK);
    const QByteArray sql =
        "PRAGMA journal_mode=WAL;"
        "CREATE TABLE IF NOT EXISTS notes (id INTEGER PRIMARY KEY AUTOINCREMENT,created_at TEXT NOT NULL,data TEXT NOT NULL,"
        "tags TEXT,targets TEXT,processed INTEGER NOT NULL DEFAULT 0,processed_at TEXT,error TEXT,source TEXT);"
        "INSERT INTO notes (created_at,data,tags,targets,processed,source) VALUES ('2026-01-01T00:00:00Z','queued #work','work','w',0,'qt');"
        "INSERT INTO notes (created_at,data,tags,targets,processed,error,source) VALUES ('2026-01-01T00:00:01Z','failed\nline two','','personal',0,'personal: timed out','tauri');"
        "INSERT INTO notes (created_at,data,tags,targets,processed,processed_at,source) VALUES ('2026-01-01T00:00:02Z','done','','',1,'2026-01-01T00:01:00Z',NULL);"
        "INSERT INTO notes (created_at,data,tags,targets,processed,error,source) VALUES ('2026-01-01T00:00:03Z','empty strings','',NULL,0,'','');"
        "PRAGMA user_version = " + QByteArray::number(userVersion) + ";";
    CHECK(sqlite3_exec(db, sql.constData(), nullptr, nullptr, nullptr) == SQLITE_OK);
    sqlite3_close(db);
}

static void testStoreMigrations() {
    QTemporaryDir dir;
    QString err;

    // A pre-versioning database migrates to the newest version. Rows and
    // delivery state stay identical; the DDL line gains the new columns
    // (SQLite rewrites it on ALTER) and the v1 file itself is kept in a
    // backup copy.
    const QString legacy = dir.filePath("legacy.db");
    makeFixtureDb(legacy, 0);
    const QByteArray before = dumpDb(legacy);
    CHECK(before.count('\n') == 5);  // four rows, one of them with a line break in its text
    {
        Store s;
        CHECK(s.open(legacy, &err));
        CHECK(s.readOnlyReason().isEmpty());
        CHECK(s.pendingCount() == 3 && s.failedCount() == 1);
    }
    CHECK(dumpRowsOnly(dumpDb(legacy)) == dumpRowsOnly(before));
    CHECK(dumpDb(legacy).contains("uuid TEXT"));
    CHECK(dbUserVersion(legacy) == 2);
    CHECK(!QFile::exists(legacy + ".bak-v0"));  // baseline itself needs no copy
    CHECK(dbUserVersion(legacy + ".bak-v1") == 1 && dumpDb(legacy + ".bak-v1") == before);
    {
        Store s;  // opening again is a no-op
        CHECK(s.open(legacy, &err));
    }
    CHECK(dumpRowsOnly(dumpDb(legacy)) == dumpRowsOnly(before) && dbUserVersion(legacy) == 2);

    // A new database is created with the original DDL, then migrated.
    const QString fresh = dir.filePath("fresh.db");
    {
        Store s;
        CHECK(s.open(fresh, &err));
        CHECK(s.insert("2026-01-01T00:00:00Z", "hello", "", "personal", "qt", &err));
    }
    CHECK(dbUserVersion(fresh) == 2);
    CHECK(dumpDb(fresh).startsWith("CREATE TABLE notes (id INTEGER PRIMARY KEY AUTOINCREMENT,"));
    CHECK(dumpDb(fresh).contains("uuid TEXT"));

    // A later step backs the database up first, then runs in its own transaction.
    QList<MigrationStep> steps = storeMigrations();
    steps.append({3, {"ALTER TABLE notes ADD COLUMN test_only TEXT"}});
    {
        Store s;
        CHECK(s.open(legacy, steps, &err));
    }
    CHECK(dbUserVersion(legacy) == 3);
    CHECK(QFile::exists(legacy + ".bak-v2"));
    CHECK(dbUserVersion(legacy + ".bak-v2") == 2);
    // A failing step changes nothing and reports an error.
    const QString failing = dir.filePath("failing.db");
    makeFixtureDb(failing, 0);
    steps = storeMigrations();
    steps.append({3, {"ALTER TABLE notes ADD COLUMN x TEXT", "THIS IS NOT SQL"}});
    {
        Store s;
        CHECK(!s.open(failing, steps, &err) && !err.isEmpty());
    }
    CHECK(dbUserVersion(failing) == 2 && dumpRowsOnly(dumpDb(failing)) == dumpRowsOnly(before));

    // A database from a newer Offnote: opened read-only, every write refused, file untouched.
    const QString newer = dir.filePath("newer.db");
    makeFixtureDb(newer, 99);
    const QByteArray newerBefore = dumpDb(newer);
    {
        Store s;
        err.clear();
        CHECK(s.open(newer, &err));
        CHECK(err.contains("newer Offnote") && s.readOnlyReason().contains("newer Offnote"));
        CHECK(s.pendingCount() == 3 && s.recent(10).size() == 4);
        QString why;
        CHECK(!s.insert("2026-01-01T00:00:09Z", "must not land", "", "personal", "qt", &why) && why.contains("newer Offnote"));
        CHECK(!s.markProcessed(1, "2026-01-01T00:00:00Z"));
        CHECK(!s.markError(1, "x") && !s.updateTargets(1, "x"));
    }
    CHECK(dbUserVersion(newer) == 99 && dumpDb(newer) == newerBefore);
}

static void testRetryRefusesNewerDb() {
    QTemporaryDir dir;
    const QByteArray saved = qgetenv("OFFNOTE_TEST_DATA_DIR");
    qputenv("OFFNOTE_TEST_DATA_DIR", dir.path().toLocal8Bit());
    AppConfig c;
    c.defaultConnection = "personal";
    c.connections = {{"personal", "markdown", "notes", {}, {}, {}}};
    QString err;
    CHECK(saveConfig(c, &err));
    makeFixtureDb(dbPath(), 99);
    const QByteArray before = dumpDb(dbPath());
    const RetryResult r = retryPending();
    CHECK(r.error.contains("newer Offnote") && r.delivered == 0);
    CHECK(!QDir(dir.filePath("QuickNote/notes")).exists());  // nothing was sent
    CHECK(dumpDb(dbPath()) == before);
    qputenv("OFFNOTE_TEST_DATA_DIR", saved);
}

static void testDraft() {
    QTemporaryDir dir;
    const QString path = dir.filePath("sub/draft.txt");
    const QDateTime when(QDate(2026, 11, 29), QTime(8, 15, 0), QTimeZone::UTC);
    QString err;
    Draft d;
    CHECK(!loadDraft(path, &d));  // nothing yet
    CHECK(saveDraft(path, "half a thought\nline two #idea", when, &err));
    CHECK(loadDraft(path, &d) && d.text == "half a thought\nline two #idea" && d.savedAt == when);
    CHECK(saveDraft(path, QString::fromUtf8("caf\xc3\xa9 \xf0\x9f\x98\x80"), when, &err));
    CHECK(loadDraft(path, &d) && d.text == QString::fromUtf8("caf\xc3\xa9 \xf0\x9f\x98\x80"));
    {
        const QString big(5 * 1024 * 1024, QChar('a'));
        CHECK(saveDraft(path, "keep me", when, &err));
        CHECK(!saveDraft(path, big, when, &err));  // refused, not silently unrestorable
        CHECK(loadDraft(path, &d) && d.text == "keep me");
    }
    CHECK(saveDraft(path, "  \n ", when, &err));  // emptied box clears the draft
    CHECK(!QFile::exists(path) && !loadDraft(path, &d));
    CHECK(saveDraft(path, "again", when, &err));
    clearDraft(path);
    CHECK(!QFile::exists(path));

    CHECK(encodeDraft("x", when) == "offnote-draft 1 2026-11-29T08:15:00Z\nx");
    CHECK(!decodeDraft("not a draft", &d));
    CHECK(!decodeDraft("offnote-draft 1 garbage\ntext", &d));
    CHECK(!decodeDraft("offnote-draft 1 2026-11-29T08:15:00Z\n   ", &d));
    CHECK(decodeDraft("offnote-draft 1 2026-11-29T08:15:00Z\n line\n", &d) && d.text == " line\n");
    CHECK(draftPath().endsWith("/QuickNote/draft.txt"));
}

// spec/vectors/format.json: the note format shared with the Android client.
static void testGoldenVectors() {
    const QString path = QStringLiteral(OFFNOTE_SPEC_DIR) + "/vectors/format.json";
    QFile file(path);
    const bool opened = file.open(QIODevice::ReadOnly);
    if (!opened) std::printf("FAIL golden vectors: cannot read %s\n", qPrintable(path));
    CHECK(opened);
    QJsonParseError parseError{};
    const QJsonDocument doc = QJsonDocument::fromJson(file.readAll(), &parseError);
    CHECK(parseError.error == QJsonParseError::NoError && doc.isObject());
    const QJsonArray cases = doc.object().value("cases").toArray();
    CHECK(cases.size() > 0);
    for (const QJsonValue &v : cases) {
        const QJsonObject tc = v.toObject();
        const QString name = tc.value("name").toString();
        const QString text = tc.value("text").toString();
        const QDateTime when = QDateTime::fromString(tc.value("local_time").toString(), Qt::ISODate);
        const QString bullet = tc.value("bullet").toString();
        CHECK(when.isValid() && when.timeSpec() == Qt::LocalTime);
        const bool formatted = formatNote(text, when) == bullet;
        if (!formatted) std::printf("FAIL golden vector '%s': formatNote\n", qPrintable(name));
        CHECK(formatted);

        QTemporaryDir out;
        QString err;
        CHECK(writeMarkdown(out.filePath("md"), text, when, &err));
        const QString mdFile = out.filePath("md/" + tc.value("markdown_file").toString());
        const bool markdown = QFile::exists(mdFile) &&
                              slurp(mdFile) == (tc.value("markdown_header").toString() + bullet + "\n").toUtf8();
        if (!markdown) std::printf("FAIL golden vector '%s': markdown file\n", qPrintable(name));
        CHECK(markdown);
        CHECK(writeLogseq(out.filePath("lg"), text, when, &err));
        const QString lgFile = out.filePath("lg/" + tc.value("logseq_file").toString());
        const bool logseq = QFile::exists(lgFile) && slurp(lgFile) == (bullet + "\n").toUtf8();
        if (!logseq) std::printf("FAIL golden vector '%s': logseq file\n", qPrintable(name));
        CHECK(logseq);
    }
}

static void testQrPayloadPaths() {
    AppConfig c;
    QString err;
    CHECK(parseConfig(kAndroidShapedConfig, c, &err));
    c.connections.append({"vault", "obsidian", "C:/Users/me/Vault", {}, {}, {}});
    c.connections.append({"unc", "logseq", "\\\\server\\share\\graph", {}, {}, {}});
    QByteArray yaml;
    CHECK(qrlogin::splitPayload(qrlogin::buildPayload(c), &yaml, &err));
    CHECK(!yaml.contains("Users/me") && !yaml.contains("server"));
    AppConfig back;
    CHECK(parseConfig(yaml, back, &err));
    CHECK(back.connections.size() == 5);
    if (back.connections.size() == 5) {
        CHECK(back.connections[0].path == "notes");  // relative paths mean the phone's own folder
        CHECK(back.connections[3].path.isEmpty() && back.connections[4].path.isEmpty());
    }
    CHECK(yaml.contains("transcription:") && yaml.contains("https://stt.example.com/v1"));
    CHECK(!yaml.contains("0123"));  // the billable key never rides in a photographed QR
    CHECK(c.connections[3].path == "C:/Users/me/Vault");  // the desktop config itself is unchanged
}

static void testOutboxPaging() {
    QTemporaryDir dir;
    QString err;
    const QString path = dir.filePath("paging.db");
    Store s;
    CHECK(s.open(path, &err));
    CHECK(s.totalCount() == 0 && s.recent(20).isEmpty());
    for (int i = 0; i < 45; ++i)
        CHECK(s.insert(QStringLiteral("2026-11-%1T10:00:00Z").arg((i % 28) + 1, 2, 10, QChar('0')),
                       QStringLiteral("note %1").arg(i), "", "personal", "qt", &err));
    CHECK(s.totalCount() == 45);
    const QList<NoteRow> first = s.recent(20);
    CHECK(first.size() == 20 && first.front().data == "note 44" && first.back().data == "note 25");
    const QList<NoteRow> more = s.recent(40);
    CHECK(more.size() == 40 && more.front().data == "note 44" && more.back().data == "note 5");
    // Past the end returns what exists; zero or negative means everything.
    const QList<NoteRow> clamped = s.recent(100);
    CHECK(clamped.size() == 45 && clamped.back().data == "note 0");
    const QList<NoteRow> all = s.recent(0);
    CHECK(all.size() == 45);
    const QList<NoteRow> allNeg = s.recent(-1);
    CHECK(allNeg.size() == 45 && allNeg.front().data == "note 44");
}

static void testSyncStore() {
    QTemporaryDir dir;
    QString err;
    // A v1 database gets the uuid + synced columns, a unique index, and a
    // UUID backfill for every pre-existing row; delivery state is untouched.
    const QString legacy = dir.filePath("sync-legacy.db");
    makeFixtureDb(legacy, 0);
    {
        Store s;
        CHECK(s.open(legacy, &err));
        CHECK(dbUserVersion(legacy) == 2);
        const QList<NoteRow> rows = s.recent(0);
        CHECK(rows.size() == 4);
        QSet<QString> uuids;
        for (const NoteRow &r : rows) {
            CHECK(!r.uuid.isEmpty() && !r.synced);
            CHECK(!uuids.contains(r.uuid));
            uuids.insert(r.uuid);
        }
        // unsynced() sees every row once; marking clears them.
        QList<NoteRow> pending = s.unsynced(100);
        CHECK(pending.size() == 4);
        QList<qint64> ids;
        for (const NoteRow &r : pending) ids.append(r.id);
        CHECK(s.markSynced(ids));
        CHECK(s.syncOwner().isEmpty());
        CHECK(s.setSyncOwner("account-a"));
        CHECK(s.setSyncOwner("account-b"));
        CHECK(s.syncOwner() == "account-a");
        CHECK(s.unsynced(100).isEmpty());
        CHECK(!s.syncWatermark().isEmpty() == false);  // empty until the first pull
        CHECK(s.setSyncWatermark("2026-12-02T00:00:01Z"));
        CHECK(s.syncWatermark() == "2026-12-02T00:00:01Z");
        // New inserts mint their own UUID and start unsynced.
        CHECK(s.insert("2026-12-02T00:00:00Z", "fresh", "", "personal", "qt", &err));
        const QList<NoteRow> fresh = s.unsynced(100);
        CHECK(fresh.size() == 1 && !fresh.front().uuid.isEmpty());
    }
}

static void testPulledRowsLandDelivered() {
    QTemporaryDir dir;
    QString err;
    const QString path = dir.filePath("pulled.db");
    Store s;
    CHECK(s.open(path, &err));
    // Pulled rows are filed processed with no targets and count as synced,
    // so the delivery sweep never re-posts them.
    CHECK(s.insertPulled("2026-01-01T00:00:00Z", "from phone #x", "x", "uuid-1", &err));
    CHECK(s.pendingCount() == 0);
    CHECK(s.unsynced(100).isEmpty());
    const QList<NoteRow> rows = s.recent(0);
    CHECK(rows.size() == 1 && rows.front().synced && !rows.front().uuid.isEmpty());
    // Re-pulling the same row is a no-op thanks to the unique index.
    CHECK(s.insertPulled("2026-01-01T00:00:00Z", "from phone #x", "x", "uuid-1", &err));
    CHECK(s.totalCount() == 1);
    CHECK(s.syncWatermark().isEmpty());
    CHECK(s.setSyncWatermark("2026-01-01T00:00:01Z"));
    CHECK(s.syncWatermark() == "2026-01-01T00:00:01Z");
}

static void testSyncPayloads() {
    // Push body: one object per row, tags split, location empty for now.
    QList<NoteRow> rows;
    NoteRow r;
    r.uuid = "u-1";
    r.data = "buy milk";
    r.createdAt = "2026-12-02T00:00:00Z";
    r.tags = "groceries, home";
    rows.append(r);
    const QByteArray body = buildPushBody(rows);
    CHECK(body.contains("\"uuid\":\"u-1\"") && body.contains("\"body\":\"buy milk\""));
    CHECK(body.contains("\"tags\":[\"groceries\",\"home\"]"));
    CHECK(body.contains("\"created_at\":\"2026-12-02T00:00:00Z\""));
    // Confirmation needs both counters; anything else means retry, not mark.
    QString problem;
    CHECK(pushConfirmed("{\"inserted\":1,\"duplicates\":0}", &problem));
    CHECK(pushConfirmed("{\"inserted\":0,\"duplicates\":3}", &problem));
    CHECK(!pushConfirmed("{\"inserted\":1}", &problem) && !problem.isEmpty());
    CHECK(!pushConfirmed("not json", &problem) && !problem.isEmpty());
    // Pull parsing: skips rows without uuid/body, tracks the watermark.
    const QByteArray pull =
        "{\"notes\":["
        "{\"uuid\":\"a\",\"body\":\"one\",\"created_at\":\"2026-01-01T00:00:00Z\",\"tags\":[\"x\"],\"updated_at\":\"2026-01-02T00:00:00Z\"},"
        "{\"uuid\":\"\",\"body\":\"broken\"},"
        "{\"uuid\":\"b\",\"body\":\"\",\"created_at\":\"2026-01-01T00:00:00Z\"}]}";
    QString watermark;
    const QList<NoteRow> parsed = parsePullNotes(pull, &watermark);
    CHECK(parsed.size() == 1 && parsed.front().uuid == "a");
    CHECK(parsed.front().processed && parsed.front().synced && parsed.front().targets.isEmpty());
    CHECK(parsed.front().tags == "x");
    CHECK(watermark == "2026-01-02T00:00:00Z");
}

static void testQrV2() {
    // v2 envelope carries url + single-use code + yaml.
    const QByteArray yaml = "connections: []\nrouting:\n  tags: {}\n  default: \"\"\n";
    AppConfig cfg;
    QString err;
    CHECK(parseConfig(yaml, cfg, &err));
    const QString payload = qrlogin::buildPayloadV2("http://192.168.0.8:8091", "abcdef123456", cfg);
    CHECK(payload.startsWith("OFFNOTE2:"));
    const QByteArray decoded = QByteArray::fromBase64(payload.mid(9).toLatin1());
    const QJsonDocument doc = QJsonDocument::fromJson(decoded);
    CHECK(doc.isObject());
    CHECK(doc.object().value("url").toString() == "http://192.168.0.8:8091");
    CHECK(doc.object().value("code").toString() == "abcdef123456");
    CHECK(doc.object().value("yaml").toString().contains("connections:"));
    CHECK(payload.size() <= qrlogin::kMaxPayloadChars);
    // The transcription key never rides in a QR payload; endpoint and model do.
    AppConfig withKey;
    CHECK(parseConfig("transcription:\n  base_url: \"https://stt.example.com\"\n  api_key: \"K-SECRET\"\n  model: \"whisper-1\"\n",
                      withKey, &err));
    const QString v1 = qrlogin::buildPayload(withKey);
    const QByteArray y1 = QByteArray::fromBase64(v1.mid(9).toLatin1());
    CHECK(!y1.contains("K-SECRET") && y1.contains("https://stt.example.com") && y1.contains("whisper-1"));
    const QString v2 = qrlogin::buildPayloadV2("http://h", "c", withKey);
    const QByteArray y2 = QJsonDocument::fromJson(QByteArray::fromBase64(v2.mid(9).toLatin1())).object().value("yaml").toString().toUtf8();
    CHECK(!y2.contains("K-SECRET"));
}

static void testSyncTokenStore() {
    // DPAPI keeps the per-device bearer and its web-service binding out of config.yaml.
    QString err;
    const SyncCredential saved{"tok-abc-123", "http://notes.example.test:8091/offnote", "demo"};
    CHECK(sameSyncServerBase("http://notes.example.test:8091/offnote/", saved.serverUrl));
    CHECK(sameSyncServerBase("http://notes.example.test/offnote", "http://notes.example.test:80/offnote"));
    CHECK(!sameSyncServerBase("http://notes.example.test:8091/other", saved.serverUrl));
    CHECK(!sameSyncServerBase("https://notes.example.test:8091/offnote", saved.serverUrl));
    CHECK(!sameSyncServerBase("http://evil.example.test:8091/offnote", saved.serverUrl));
    CHECK(!sameSyncServerBase("http://notes.example.test:8091/offnote?next=/other", saved.serverUrl));

    Store ownerStore;
    CHECK(ownerStore.open(dbPath(), &err));
    QJsonObject owner;
    owner["server"] = saved.serverUrl;
    owner["username"] = saved.username;
    CHECK(ownerStore.setSyncOwner(QString::fromUtf8(QJsonDocument(owner).toJson(QJsonDocument::Compact))));
    const bool savedOk = saveSyncCredential(saved, &err);
    CHECK(savedOk);
    if (!savedOk) return;
    CHECK(loadSyncToken() == "tok-abc-123");
    const SyncCredential loaded = loadSyncCredential();
    CHECK(loaded.token == saved.token && loaded.serverUrl == saved.serverUrl && loaded.username == saved.username);
    SyncCredential resolved;
    CHECK(resolveSyncCredential("http://notes.example.test:8091/offnote/", &resolved, &err));
    CHECK(resolved.token == saved.token);
    CHECK(!resolveSyncCredential("http://notes.example.test:8091/other", nullptr, &err));
    clearSyncToken();
    CHECK(loadSyncToken().isEmpty());
}

int main(int argc, char **argv) {
    QCoreApplication app(argc, argv);
    // Separate app data from the real profile while leaving APPDATA intact so
    // Windows DPAPI can use the current user's normal key store.
    QTemporaryDir scratch;
    QStandardPaths::setTestModeEnabled(true);
    qputenv("OFFNOTE_TEST_DATA_DIR", scratch.path().toLocal8Bit());
    testTags();
    testRouting();
    testShortcuts();
    testConfig();
    testConfigRoundTrip();
    testInsecureUrl();
    testQrLogin();
    testQrPayloadPaths();
    testWriters();
    testGoldenVectors();
    testDraft();
    testStoreMigrations();
    testOutboxPaging();
    testSyncStore();
    testPulledRowsLandDelivered();
    testSyncPayloads();
    testQrV2();
    testSyncTokenStore();
    testRetryRefusesNewerDb();
    testRetry(qEnvironmentVariable("OFFNOTE_TEST_SIDECAR"));
    std::printf(failures ? "%d check(s) FAILED\n" : "all checks passed\n", failures);
    return failures ? 1 : 0;
}

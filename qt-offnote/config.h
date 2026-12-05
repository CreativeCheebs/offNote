#pragma once
#include <QByteArray>
#include <QList>
#include <QString>
#include <QStringList>

// Same shape and field names as %APPDATA%\QuickNote\config.yaml, which the Android
// client also reads. Keep them compatible: keys this client does not know are kept in
// the `extra` fields (as a YAML mapping) and written back on save.
struct Connection {
    QString name;
    QString type = "markdown";  // markdown | obsidian | logseq | affine
    QString path;               // file-based kinds
    QString sidecarUrl;         // affine only; credentials stay in the sidecar itself
    QString sidecarToken;
    QString sidecarConnector;
    QByteArray extra;           // unknown keys of this connection, re-emitted on save
};

struct TagRoute {
    QString tag;
    QString connection;
};

struct AppConfig {
    QString toggleNote = "Alt+Space";
    QString saveNote = "Alt+Enter";
    QList<Connection> connections;
    QList<TagRoute> tagRoutes;  // tag -> connection name, in file order
    QString defaultConnection;
    // Sync hub (e.g. http://192.168.0.8:8091). The per-device token lives in
    // the OS credential store, never here; config.yaml stays shareable.
    QString serverUrl;
    // sync.download_audio (device-local, default off): fetch voice recordings of
    // synced notes into %APPDATA%\QuickNote\attachments.
    bool downloadAudio = false;
    // Optional top-level `version` (missing means 1). -1 when it is not a number.
    int versionMajor = 1;
    QString versionText;
    QByteArray extra;           // unknown top-level keys (e.g. Android's transcription:)
    QByteArray shortcutsExtra;  // unknown keys inside shortcuts:
    QByteArray routingExtra;    // unknown keys inside routing:
    QByteArray syncExtra;       // unknown keys inside sync:

    const Connection *find(const QString &name) const;
};

QStringList connectionTypes();

// Highest config.yaml `version` this client writes.
constexpr int kConfigVersion = 1;
// Empty when this client may write the config, otherwise why not (written by a newer Offnote).
QString configSaveBlocker(const AppConfig &config);

// %APPDATA%\QuickNote (read from the environment on every call).
QString dataDir();
QString configPath();
QString dbPath();
// Absolute paths are used as-is; relative ones live under dataDir().
QString resolveDir(const QString &path);

bool parseConfig(const QByteArray &yaml, AppConfig &out, QString *error);
QByteArray serializeConfig(const AppConfig &config);
// Loads config.yaml, seeding a default one on first run (never overwrites an existing file).
bool loadConfig(AppConfig &out, QString *error);
// Atomic write (temp file + rename). After each successful write the previous file is kept
// as config.yaml.bak-qt. Refuses (returns false) when configSaveBlocker() is not empty.
bool saveConfig(const AppConfig &config, QString *error);

// Account settings (docs/ACCOUNT-SYNC-V2.md section 1). Only `connections`, `routing`
// and `transcription` are shared through the account; every other key stays on this PC.
// The shared sections of `config` as YAML text (what PUT /api/account/config sends).
QByteArray sharedSectionsYaml(const AppConfig &config);
// `local` with its shared sections replaced by those in `serverYaml` (a mapping whose
// keys are a subset of the shared ones; a missing one is removed). Device-local keys
// are kept untouched. False (with a reason) when serverYaml is not such a mapping.
// True when this PC has nothing to share: no connections, no routing and no
// transcription. Such a PC never seeds an empty account (it would wipe the next device).
bool sharedSectionsEmpty(const AppConfig &config);
bool adoptSharedSections(const AppConfig &local, const QByteArray &serverYaml, AppConfig *out, QString *error);

// %APPDATA%\QuickNote\attachments, where downloaded voice recordings are kept.
QString attachmentsDir();
// <sha256>.<ext from mime>; empty when sha256 is not 64 hex characters.
QString attachmentFileName(const QString &sha256, const QString &mime);

// Empty string when valid, otherwise a short reason.
QString validateConnection(const Connection &c);
QStringList validateConfig(const AppConfig &config);

// True for an http:// URL whose host is not loopback, a private (RFC 1918) address or a
// Tailscale tailnet (100.64.0.0/10, fd7a:115c:a1e0::/48, *.ts.net): the token would cross
// an untrusted network unencrypted. Used for a non-blocking warning only.
bool isInsecureRemoteUrl(const QString &url);
